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
- Playback progress reports back to Jellyfin, so your server knows what you played.

## Requirements

- **Wear OS 4 or newer** (developed and tested on a Pixel Watch 4, Wear OS 6)
- **Jellyfin 10.10.x** (tested against 10.10.7)
- **Bluetooth headphones** — see [Things worth knowing](#things-worth-knowing)

## Installing

There are no prebuilt releases yet, so build the APK first — see
[Building from source](#building-from-source).

Then enable debugging on the watch: **Settings → System → About → Versions**, tap **Build
number** seven times, then in **Settings → Developer options** turn on **ADB debugging**
and **Debug over Wi-Fi**. The latter shows an IP address and port.

```bash
adb connect <watch-ip>:<port>
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## First run

Open the app and enter your server address. A bare hostname like `media.example.net` is
enough — HTTPS is tried first, then plain HTTP, then Jellyfin's default port 8096, so you
rarely need to type a scheme or port on a watch keyboard. The address is probed before you
continue, so a typo is caught immediately.

Then sign in with your Jellyfin username and password. Typing on a watch is unpleasant but
you only do it once: only a revocable access token is kept, and your password is never
written to disk.

## Things worth knowing

**Playback requires Bluetooth headphones.** The watch has a speaker, but tapping play with
nothing connected opens Bluetooth settings instead of playing through it. Music through a
watch speaker sounds bad and broadcasts what you are listening to, so this is a deliberate
choice rather than a missing feature.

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
- The APK is around 53 MB, dominated by dex. Code shrinking is not enabled yet.
- Jellyfin 12.0 and newer are not supported; the client SDK is pinned for 10.10.x.

## Building from source

You need **JDK 21** and the **Android SDK** with `compileSdk 37` and build-tools 37.

```bash
./gradlew :app:assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/app-debug.apk`.

Building on NixOS needs one extra flag — see [NOTES.md](NOTES.md#nixos).

## Development

[NOTES.md](NOTES.md) covers the architecture, the test setup, and the Jellyfin server
behaviour the implementation depends on — including several counter-intuitive findings
(measured, not documented) that explain why the code looks the way it does.

## License

Copyright (C) 2026 fimbulent

Released under the [GNU General Public License v3.0](LICENSE) or later.

This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
