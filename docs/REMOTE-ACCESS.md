# Reaching your server from the internet (no paid domain)

The app has two address fields: a **LAN address** and an **internet address**. It tries the LAN first and falls back to the internet one. The internet address can be any URL that reaches port 8000 on your PC. A domain is optional.

| Option | Cost | Needs a domain | Needs router changes | Stable address | Best for |
| --- | --- | --- | --- | --- | --- |
| **Tailscale** (recommended) | Free personal plan | No | No | Yes | Private use, safest |
| Cloudflare quick tunnel | Free, no account | No | No | No (changes on restart) | Quick tests |
| Cloudflare named tunnel | Free tunnel; domain needed | Yes (you have `infdev.me`) | No | Yes | Public HTTPS URL |
| DuckDNS + port forward | Free | No (free subdomain) | Yes | Yes | Only if your ISP gives a public IP |

## 1. Tailscale (recommended)

A private network between your devices. Nothing is exposed to the public internet, and it works behind CGNAT.

1. Install Tailscale on the PC from tailscale.com/download and sign in.
2. Install the Tailscale app on your phone and sign in with the **same account**.
3. On the PC, find its Tailscale address:
   ```powershell
   tailscale ip -4
   ```
   It looks like `100.x.y.z`. The machine name (MagicDNS, e.g. `desktop-t35l9b0`) also works if enabled.
4. In the localStorage app, set the **internet address** to `http://100.x.y.z:8000`.
5. Keep Tailscale connected on the phone when you are away from home.

The traffic is encrypted by Tailscale (WireGuard) even though the URL says `http`. The app allows plain HTTP already.

Trade-off: the Tailscale app must be running on the phone. Plans and limits change, so check tailscale.com/pricing.

## 2. Cloudflare quick tunnel (no account)

```powershell
cloudflared tunnel --url http://localhost:8000
```

It prints a random `https://<words>.trycloudflare.com` address. Put that in the app. The address **changes every time** you restart the command, and Cloudflare offers it for testing only, so do not rely on it for backups.

## 3. Cloudflare named tunnel

This is the stable HTTPS setup you already use. It needs a domain on Cloudflare. If your free student domain expires, renew it or use Tailscale.

## 4. DuckDNS + port forwarding

1. Create a free subdomain at duckdns.org (for example `myhome.duckdns.org`).
2. Forward TCP port 8000 on your router to your PC's LAN IP (`192.168.1.35`).
3. Run the DuckDNS updater so the name follows your public IP.
4. Use `http://myhome.duckdns.org:8000` in the app.

Caveats: many home ISPs use CGNAT, which makes this impossible. It exposes your server to the whole internet over plain HTTP, so keep the PIN strong. Prefer Tailscale unless you have a reason not to.

## Checking it works

From the phone (on mobile data), open `<internet address>/health`. You should see `{"status":"ok","paired":true}`.
