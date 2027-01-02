use crate::*;
use std::fs;
use std::path::Path;
use std::time::{Duration, Instant};

fn cfg(dir: &Path, url: &str, key: &str, code: &str) -> Config {
    Config {
        db_path: dir.join("idx.db").to_string_lossy().into(),
        lan_url: String::new(),
        remote_url: url.into(),
        api_key: key.into(),
        login_code: code.into(),
        remote_root: "Photos and Videos".into(),
        storage_root: dir.join("phone").to_string_lossy().into(),
    }
}

fn put(root: &Path, rel: &str, bytes: &[u8], mtime_s: u64) {
    let p = root.join(rel);
    fs::create_dir_all(p.parent().unwrap()).unwrap();
    fs::write(&p, bytes).unwrap();
    let f = fs::OpenOptions::new().write(true).open(&p).unwrap();
    f.set_modified(std::time::UNIX_EPOCH + Duration::from_secs(mtime_s)).unwrap();
}

#[test]
fn scan_timeline_and_incremental() {
    let d = tempfile::tempdir().unwrap();
    let c = cfg(d.path(), "", "", "");
    let phone = Path::new(&c.storage_root).to_path_buf();
    let e = Engine::new(c.clone()).unwrap();
    e.set_timezone(330);
    put(&phone, "DCIM/Camera/IMG_20240301_123456.jpg", b"a", 1);
    put(&phone, "DCIM/Camera/IMG_20240301_090000.jpg", b"bb", 1);
    put(&phone, "DCIM/Camera/VID_20240302_101010.mp4", b"ccc", 1);
    put(&phone, "DCIM/.thumbnails/IMG_20240303_000000.jpg", b"x", 1);
    put(&phone, "DCIM/Camera/.trashed-123-IMG_1.jpg", b"x", 1);
    put(&phone, "DCIM/notes.txt", b"x", 1);
    let roots = vec![phone.join("DCIM").to_string_lossy().into()];

    let r = e.scan(roots.clone()).unwrap();
    assert_eq!((r.added, r.changed, r.removed), (3, 0, 0));
    assert_eq!(e.item_count().unwrap(), 3);

    // now = 2026-12-30 12:00 IST
    let now = (dates::days_from_civil(2026, 12, 30) * 86400 + 12 * 3600) * 1000 - 330 * 60_000;
    let secs = e.sections(now).unwrap();
    assert_eq!(secs.len(), 2);
    assert_eq!(secs[0].label, "Sat, 2 Mar 2024");
    assert_eq!((secs[0].count, secs[0].start), (1, 0));
    assert_eq!((secs[1].count, secs[1].start), (2, 1));
    let items = e.page(0, 10).unwrap();
    assert!(items[0].is_video && items[0].state == SyncState::Pending);
    assert!(items[1].taken_ms > items[2].taken_ms, "newest first inside a day");
    assert_eq!(e.page(1, 1).unwrap().len(), 1);

    // incremental: nothing changed
    let r = e.scan(roots.clone()).unwrap();
    assert_eq!((r.added, r.changed, r.removed), (0, 0, 0));
    // new + edited + deleted
    put(&phone, "DCIM/Camera/IMG_20240305_000001.jpg", b"n", 1);
    put(&phone, "DCIM/Camera/IMG_20240301_090000.jpg", b"edited!", 5);
    fs::remove_file(phone.join("DCIM/Camera/VID_20240302_101010.mp4")).unwrap();
    let r = e.scan(roots.clone()).unwrap();
    assert_eq!((r.added, r.changed, r.removed), (1, 1, 1));
    assert_eq!(e.item_count().unwrap(), 3);

    // exclusion
    e.set_excluded_folders(vec![phone.join("DCIM/Camera").to_string_lossy().into()]);
    e.scan(roots.clone()).unwrap();
    let st = e.status();
    assert_eq!((st.pending, st.excluded), (0, 3));
    e.set_excluded_folders(vec![]);
    e.scan(roots.clone()).unwrap();
    assert_eq!(e.status().pending, 3);

    // failed walk must never wipe the index
    fs::remove_dir_all(phone.join("DCIM")).unwrap();
    assert!(e.scan(roots).is_err());
    assert_eq!(e.item_count().unwrap(), 3);
}

#[test]
fn reconcile_reinstall_and_cloud_only() {
    let d = tempfile::tempdir().unwrap();
    let c = cfg(d.path(), "", "", "");
    let phone = Path::new(&c.storage_root).to_path_buf();
    let e = Engine::new(c.clone()).unwrap();
    put(&phone, "DCIM/Camera/IMG_20240301_123456.jpg", b"aaaa", 1);
    put(&phone, "DCIM/Camera/IMG_20240302_123456.jpg", b"bb", 1);
    e.scan(vec![phone.join("DCIM").to_string_lossy().into()]).unwrap();
    let remote = vec![
        scan::RemoteFile { path: "Photos and Videos/DCIM/Camera/IMG_20240301_123456.jpg".into(), size: 4, mtime_ms: 1 },
        // same name, different size: stays pending
        scan::RemoteFile { path: "Photos and Videos/DCIM/Camera/IMG_20240302_123456.jpg".into(), size: 99, mtime_ms: 1 },
        // server-only photo -> cloud-only item
        scan::RemoteFile { path: "Photos and Videos/DCIM/Camera/IMG_20230105_080000.jpg".into(), size: 7, mtime_ms: 1 },
        scan::RemoteFile { path: "Photos and Videos/notes.txt".into(), size: 7, mtime_ms: 1 },
    ];
    let marked = scan::reconcile(&e.sh.db, &remote, &c.storage_root, &c.remote_root, 330).unwrap();
    assert_eq!(marked, 1);
    let st = e.status();
    assert_eq!((st.pending, st.synced), (1, 1));
    assert_eq!(e.item_count().unwrap(), 3, "cloud-only photo added, txt ignored");
    let items = e.page(0, 10).unwrap();
    let cloud: Vec<_> = items.iter().filter(|i| !i.on_device).collect();
    assert_eq!(cloud.len(), 1);
    assert_eq!(cloud[0].state, SyncState::Synced);
    // a synced photo deleted from the phone becomes cloud-only, not lost
    fs::remove_file(phone.join("DCIM/Camera/IMG_20240301_123456.jpg")).unwrap();
    e.scan(vec![phone.join("DCIM").to_string_lossy().into()]).unwrap();
    assert_eq!(e.page(0, 10).unwrap().iter().filter(|i| !i.on_device).count(), 2);
}

fn wait_for(what: &str, secs: u64, mut f: impl FnMut() -> bool) {
    let t = Instant::now();
    while t.elapsed() < Duration::from_secs(secs) {
        if f() {
            return;
        }
        std::thread::sleep(Duration::from_millis(100));
    }
    panic!("timeout waiting for {what}");
}

/// Needs a live backend:  E2E_URL=http://127.0.0.1:8124 E2E_KEY=.. E2E_CODE=.. E2E_ROOT=<server storage dir>
#[test]
fn end_to_end_against_real_backend() {
    let (Ok(url), Ok(key), Ok(code), Ok(sroot)) =
        (std::env::var("E2E_URL"), std::env::var("E2E_KEY"), std::env::var("E2E_CODE"), std::env::var("E2E_ROOT"))
    else {
        eprintln!("E2E env not set; skipping");
        return;
    };
    let d = tempfile::tempdir().unwrap();
    let c = cfg(d.path(), &url, &key, &code);
    let phone = Path::new(&c.storage_root).to_path_buf();
    let big: Vec<u8> = (0..9_500_000u32).map(|i| (i % 251) as u8).collect(); // 3 chunks of 4 MiB
    put(&phone, "DCIM/Camera/IMG_20240301_123456.jpg", b"small-photo", 1_700_000_000);
    put(&phone, "DCIM/Camera/VID_20240302_101010.mp4", &big, 1_700_000_100);
    let roots: Vec<String> = vec![phone.join("DCIM").to_string_lossy().into()];

    let e = Engine::new(c.clone()).unwrap();
    e.set_timezone(330);
    e.scan(roots.clone()).unwrap();
    assert_eq!(e.status().pending, 2);

    // Policy: paused -> nothing uploads
    e.set_conditions(Conditions { paused: true, ..Default::default() });
    e.start_sync();
    std::thread::sleep(Duration::from_millis(1500));
    assert_eq!(e.status().pending, 2);
    assert_eq!(e.status().phase, Phase::Waiting);
    assert!(!Path::new(&sroot).join("Photos and Videos/DCIM/Camera/IMG_20240301_123456.jpg").exists());

    // Wi-Fi only but on cellular -> still blocked
    e.set_conditions(Conditions { on_wifi: false, allow_cellular: false, ..Default::default() });
    std::thread::sleep(Duration::from_millis(800));
    assert_eq!(e.status().waiting_reason, "Waiting for Wi-Fi");

    // Allowed -> everything uploads
    e.set_conditions(Conditions::default());
    wait_for("upload", 60, || e.status().pending == 0);
    let st = e.status();
    assert_eq!((st.synced, st.failed), (2, 0), "{st:?}");
    assert_eq!(st.route, Route::Internet);
    let srv = Path::new(&sroot).join("Photos and Videos/DCIM/Camera/VID_20240302_101010.mp4");
    assert_eq!(fs::read(&srv).unwrap(), big);
    let m = fs::metadata(&srv).unwrap().modified().unwrap().duration_since(std::time::UNIX_EPOCH).unwrap().as_secs();
    assert!((m as i64 - 1_700_000_100).abs() <= 1, "server mtime keeps capture time");
    e.stop_sync();

    // ---- reinstall: brand-new DB, same phone files -> nothing re-uploaded ----
    let d2 = tempfile::tempdir().unwrap();
    let mut c2 = c.clone();
    c2.db_path = d2.path().join("idx.db").to_string_lossy().into();
    let e2 = Engine::new(c2).unwrap();
    e2.set_timezone(330);
    e2.scan(roots.clone()).unwrap();
    assert_eq!(e2.status().pending, 2);
    let before = fs::metadata(&srv).unwrap().modified().unwrap();
    assert_eq!(e2.reconcile_now().unwrap(), 2);
    assert_eq!(e2.status().pending, 0);
    assert_eq!(fs::metadata(&srv).unwrap().modified().unwrap(), before);

    // ---- cloud-only + restore ----
    fs::remove_file(phone.join("DCIM/Camera/IMG_20240301_123456.jpg")).unwrap();
    e2.scan(roots.clone()).unwrap();
    let cloud = e2.page(0, 10).unwrap().into_iter().find(|i| !i.on_device).expect("cloud-only item");
    let auth = e2.remote_auth().unwrap();
    assert!(auth.bearer.starts_with("Bearer "));
    let p = e2.restore_item(cloud.id).unwrap();
    assert_eq!(fs::read(&p).unwrap(), b"small-photo");
    assert!(e2.page(0, 10).unwrap().iter().all(|i| i.on_device));

    // ---- resume: interrupted upload continues from the server's offset ----
    let big2: Vec<u8> = (0..9_000_000u32).map(|i| (i % 241) as u8).collect();
    put(&phone, "DCIM/Camera/VID_20240303_101010.mp4", &big2, 1_700_000_200);
    e2.scan(roots).unwrap();
    let mut seen_pause = false;
    let e2c = e2.clone();
    e2.set_conditions(Conditions::default());
    e2.start_sync();
    // pause as soon as the first chunk is on its way
    wait_for("syncing", 30, || e2c.status().phase == Phase::Syncing || e2c.status().pending == 0);
    e2.set_conditions(Conditions { paused: true, ..Default::default() });
    std::thread::sleep(Duration::from_millis(1500));
    if e2.status().pending == 1 {
        seen_pause = true;
        e2.set_conditions(Conditions::default());
    }
    wait_for("resume", 60, || e2.status().pending == 0);
    e2.stop_sync();
    assert_eq!(fs::read(Path::new(&sroot).join("Photos and Videos/DCIM/Camera/VID_20240303_101010.mp4")).unwrap(), big2);
    eprintln!("paused mid-upload and resumed: {seen_pause}");

    // wrong credentials -> Auth wait state, no crash
    let mut bad = c.clone();
    bad.db_path = d2.path().join("bad.db").to_string_lossy().into();
    bad.login_code = "000000".into();
    let e3 = Engine::new(bad).unwrap();
    assert!(matches!(e3.remote_auth(), Err(EngineError::Auth)));
}

#[test]
fn held_items_are_never_uploaded_again() {
    let d = tempfile::tempdir().unwrap();
    let root = d.path().join("sd");
    put(&root, "DCIM/Camera/IMG_20250101_120000.jpg", b"abc", 1_735_720_000);
    let e = Engine::new(cfg(d.path(), "", "k", "111111")).unwrap();
    let roots = vec![root.join("DCIM").to_string_lossy().to_string()];
    e.scan(roots.clone()).unwrap();
    let path = e.page(0, 10).unwrap()[0].local_path.clone();
    e.hold_off_cloud(vec![path.clone()]).unwrap();
    e.scan(roots.clone()).unwrap();
    assert_eq!(e.status().pending, 0);
    assert_eq!(e.page(0, 10).unwrap()[0].state, SyncState::Excluded);
    e.allow_upload(vec![path]).unwrap();
    assert_eq!(e.status().pending, 1);
}
