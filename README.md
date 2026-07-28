<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_foreground.png" width="120" alt="App icon: a music note inside a rounded triangle over a waveform">

# Jellyfin for Wear OS

**A standalone music player for your Jellyfin server, on your watch.**

Browse your library, stream over Wi-Fi or LTE, and download albums for offline
listening on a run. No phone required.

</div>

<div align="center">

<img src="docs/screenshot-home-screen.png" width="200" alt="Home screen listing Album artists, Albums, Search and Downloads">
<img src="docs/screenshot-artists.png" width="200" alt="Browsing album artists, each row with cover art">
<img src="docs/screenshot-now-playing.png" width="200" alt="Now playing, with cover art, elapsed time and a progress ring around the bezel">

<sub>Home · browsing album artists · now playing</sub>

</div>

## Features

- **Browse by album artist, artist, or album**, plus search — the same hierarchy you
  already know from the Jellyfin web UI, with cover art.
- **Stream or download.** Downloaded music lives on the watch and plays with no server
  and no phone in range.
- **Downloads use the same browse hierarchy**, filtered to what you actually have, rather
  than a separate flat list.
- **Rotating-crown scrubbing** in Now Playing, against a progress ring around the bezel,
  with resume for long tracks.
- **Choose your quality.** Opus, AAC, MP3, or the original file, at 96–256 kbps, set
  independently for streaming and for downloads.
- **Download when it suits you** — charging and on Wi-Fi, Wi-Fi only, or anytime.
- **Never blares from the watch speaker.** Playback waits for headphones unless you
  explicitly allow the speaker in Settings.
- Playback progress reports back to Jellyfin, so your server knows what you played.

## Requirements

- **Wear OS 4 or newer** (developed and tested on a Pixel Watch 4, Wear OS 6)
- **Jellyfin 10.10.x** (tested against 10.10.7)
- **Bluetooth headphones** — see [Things worth knowing](#things-worth-knowing)

## Installing

There are no prebuilt releases yet, so you install over ADB from a machine that can build
the app. You need **JDK 21** and the **Android SDK** (`compileSdk 37`, build-tools 37).

**1. Put the watch into wireless debugging.** On the watch, open **Settings → System →
About → Versions** and tap **Build number** seven times. Then in **Settings → Developer
options**, turn on **ADB debugging** and **Debug over Wi-Fi**. The latter shows an IP
address and port once it connects.

**2. Connect, build, install.** Use a release build — a debug build is noticeably slower
on watch hardware and about 15 MB larger.

```bash
adb connect <watch-ip>:<port>
./gradlew :app:assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

Accept the pairing prompt on the watch the first time. Release builds are signed with the
standard debug key so they install without any keystore setup, and upgrades stay in place —
you keep your session, library and downloads. That also means these builds are for
sideloading only; a real key would be needed to distribute them.

Building on NixOS needs one extra flag — see [NOTES.md](NOTES.md#nixos).

## First run

Open the app and enter your server address. A bare hostname like `media.example.net` is
enough — HTTPS is tried first, then plain HTTP, then Jellyfin's default port 8096, so you
rarely need to type a scheme or port on a watch keyboard. The address is probed before you
continue, so a typo is caught immediately.

Then sign in with your Jellyfin username and password. Typing on a watch is unpleasant but
you only do it once: only a revocable access token is kept, and your password is never
written to disk.

## Things worth knowing

**Playback requires headphones, by default.** The watch has a speaker, but music through it
sounds bad and broadcasts what you are listening to. So with nothing connected, pressing
play opens the Bluetooth picker instead of starting. This holds for the media notification
and Bluetooth controls too, not just the app's own buttons. If you do want the speaker, turn
off **Settings → Playback → Require headphones**.

**A completed download always wins over streaming**, whatever the current quality setting
says — you asked for it to be on the watch, so it plays from the watch. If the file has
gone missing it falls back to the network rather than failing.

**Downloads run one at a time.** The bottleneck is the server transcoding, so downloading
in parallel would only make every track slower and heat the watch for nothing.

**Watch storage fills up fast.** Settings → Storage shows what your downloads currently
occupy and how much space is left. For scale, a 4000-track library transcoded to Opus runs
to roughly 15 GB at 96 kbps and 30 GB at 192 kbps — more than most watches have, so expect
to download selectively.

## Limitations

- The access token is stored unencrypted in app-private storage. `androidx.security-crypto`
  is deprecated with no successor. It is app-private on a lock-protected watch and is a
  revocable token rather than your password, but it is worth knowing.
- The APK is large for a watch — about 39 MB for a release build, dominated by dex. Code
  shrinking is not enabled yet.
- Jellyfin 12.0 and newer are not supported; the client SDK is pinned for 10.10.x.

## Development

[NOTES.md](NOTES.md) covers the architecture, the test setup, and the Jellyfin server
behaviour the implementation depends on — including several counter-intuitive findings
(measured, not documented) that explain why the code looks the way it does.

## LLM Disclosure

This project was written with heavy LLM assistance. Much of the code, tests and
documentation was generated that way, then reviewed and exercised on a real watch
against a real server.

## License

Copyright (C) 2026 fimbulent

Released under the [GNU General Public License v3.0](LICENSE) or later.

This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
