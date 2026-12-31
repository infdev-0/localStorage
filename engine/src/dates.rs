//! Calendar maths + Google-Photos-style day labels. No chrono: tiny, allocation-light.

pub const DAY_MS: i64 = 86_400_000;

/// Days since 1970-01-01 -> (year, month 1-12, day 1-31). Howard Hinnant's civil_from_days.
pub fn civil_from_days(z: i64) -> (i64, u32, u32) {
    let z = z + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z.rem_euclid(146_097);
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let y = yoe + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = (doy - (153 * mp + 2) / 5 + 1) as u32;
    let m = if mp < 10 { mp + 3 } else { mp - 9 } as u32;
    (if m <= 2 { y + 1 } else { y }, m, d)
}

pub fn days_from_civil(y: i64, m: u32, d: u32) -> i64 {
    let y = if m <= 2 { y - 1 } else { y };
    let era = y.div_euclid(400);
    let yoe = y.rem_euclid(400);
    let mp = if m > 2 { m - 3 } else { m + 9 } as i64;
    let doy = (153 * mp + 2) / 5 + d as i64 - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146_097 + doe - 719_468
}

const MONTHS: [&str; 12] = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
const WEEKDAYS: [&str; 7] = ["Thu", "Fri", "Sat", "Sun", "Mon", "Tue", "Wed"]; // day 0 (1970-01-01) was a Thursday

/// `day` = local day number (days since epoch in the user's timezone); `today` likewise.
/// "Today", "Yesterday", "Mon, 23 Mar", and with the year for earlier years ("Mon, 23 Mar 2025").
pub fn day_label(day: i64, today: i64) -> String {
    if day == today {
        return "Today".into();
    }
    if day == today - 1 {
        return "Yesterday".into();
    }
    let (y, m, d) = civil_from_days(day);
    let (ty, _, _) = civil_from_days(today);
    let wd = WEEKDAYS[day.rem_euclid(7) as usize];
    if y == ty {
        format!("{wd}, {d} {}", MONTHS[(m - 1) as usize])
    } else {
        format!("{wd}, {d} {} {y}", MONTHS[(m - 1) as usize])
    }
}

/// Parses capture time from common Android camera file names:
/// IMG_20240301_123456.jpg, PXL_20240301_123456789.jpg, VID_20240301_123456.mp4,
/// 20240301_123456.jpg, Screenshot_2024-03-01-12-34-56.png. Returns UTC ms assuming
/// the name is in `tz_offset_min` local time.
pub fn parse_name_date(name: &str, tz_offset_min: i32) -> Option<i64> {
    let b = name.as_bytes();
    let digits = |s: usize, n: usize| -> Option<i64> {
        let sl = b.get(s..s + n)?;
        if sl.iter().all(|c| c.is_ascii_digit()) {
            std::str::from_utf8(sl).ok()?.parse().ok()
        } else {
            None
        }
    };
    for i in 0..b.len().saturating_sub(14) {
        // compact form: YYYYMMDD[_-]HHMMSS
        if let (Some(y), Some(mo), Some(d)) = (digits(i, 4), digits(i + 4, 2), digits(i + 6, 2)) {
            if (1990..=2100).contains(&y) && (1..=12).contains(&mo) && (1..=31).contains(&d) {
                if matches!(b.get(i + 8), Some(b'_') | Some(b'-') | Some(b' ')) {
                    if let (Some(h), Some(mi), Some(s)) = (digits(i + 9, 2), digits(i + 11, 2), digits(i + 13, 2)) {
                        if h < 24 && mi < 60 && s < 60 {
                            return Some(to_ms(y, mo as u32, d as u32, h, mi, s, tz_offset_min));
                        }
                    }
                }
            }
        }
        // dashed form: YYYY-MM-DD-HH-MM-SS
        if let (Some(y), Some(mo), Some(d)) = (digits(i, 4), digits(i + 5, 2), digits(i + 8, 2)) {
            if b.get(i + 4) == Some(&b'-') && b.get(i + 7) == Some(&b'-') && (1990..=2100).contains(&y)
                && (1..=12).contains(&mo) && (1..=31).contains(&d)
            {
                if let (Some(h), Some(mi), Some(s)) = (digits(i + 11, 2), digits(i + 14, 2), digits(i + 17, 2)) {
                    if h < 24 && mi < 60 && s < 60 {
                        return Some(to_ms(y, mo as u32, d as u32, h, mi, s, tz_offset_min));
                    }
                }
            }
        }
    }
    None
}

fn to_ms(y: i64, mo: u32, d: u32, h: i64, mi: i64, s: i64, tz: i32) -> i64 {
    (days_from_civil(y, mo, d) * 86_400 + h * 3600 + mi * 60 + s) * 1000 - tz as i64 * 60_000
}

/// EXIF DateTimeOriginal ("2024:03:01 12:34:56") from a JPEG/HEIC-ish file, UTC ms.
pub fn exif_taken(path: &std::path::Path, tz_offset_min: i32) -> Option<i64> {
    let f = std::fs::File::open(path).ok()?;
    let mut br = std::io::BufReader::new(f);
    let ex = exif::Reader::new().read_from_container(&mut br).ok()?;
    let fld = ex
        .get_field(exif::Tag::DateTimeOriginal, exif::In::PRIMARY)
        .or_else(|| ex.get_field(exif::Tag::DateTime, exif::In::PRIMARY))?;
    let s = fld.display_value().to_string(); // "2024-03-01 12:34:56"
    let n: Vec<i64> = s.split(|c: char| !c.is_ascii_digit()).filter(|p| !p.is_empty()).filter_map(|p| p.parse().ok()).collect();
    if n.len() >= 6 && (1990..=2100).contains(&n[0]) && (1..=12).contains(&n[1]) && (1..=31).contains(&n[2]) {
        Some(to_ms(n[0], n[1] as u32, n[2] as u32, n[3], n[4], n[5], tz_offset_min))
    } else {
        None
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn civil_roundtrip() {
        for d in [-1000, 0, 1, 365, 19_000, 20_817, 30_000] {
            let (y, m, dd) = civil_from_days(d);
            assert_eq!(days_from_civil(y, m, dd), d);
        }
        assert_eq!(civil_from_days(0), (1970, 1, 1));
    }
    #[test]
    fn labels() {
        let today = days_from_civil(2026, 12, 30);
        assert_eq!(day_label(today, today), "Today");
        assert_eq!(day_label(today - 1, today), "Yesterday");
        // 23 Mar 2026 was a Monday
        assert_eq!(day_label(days_from_civil(2026, 3, 23), today), "Mon, 23 Mar");
        assert_eq!(day_label(days_from_civil(2025, 3, 23), today), "Sun, 23 Mar 2025");
    }
    #[test]
    fn names() {
        let ist = 330;
        let t = parse_name_date("IMG_20240301_123456.jpg", ist).unwrap();
        assert_eq!(t, (days_from_civil(2024, 3, 1) * 86400 + 12 * 3600 + 34 * 60 + 56) * 1000 - 330 * 60_000);
        assert!(parse_name_date("PXL_20240301_123456789.jpg", ist).is_some());
        assert!(parse_name_date("Screenshot_2024-03-01-12-34-56.png", ist).is_some());
        assert!(parse_name_date("holiday.jpg", ist).is_none());
        assert!(parse_name_date("IMG_20241399_123456.jpg", ist).is_none());
    }
}
