# Development notes

Implementation detail, measurements, and platform workarounds. For what the app is and
how to install it, see the [README](README.md).

## Architecture

```
data/
  jellyfin/   JellyfinClient    auth + server probing (wraps the Jellyfin SDK)
              JellyfinBrowse    browse endpoints → Room entities
              JellyfinUrls      stream/download/image URLs (pure Kotlin, unit-tested)
              PlaybackReporter  /Sessions/Playing* progress reporting
  db/         Room: artists, albums, tracks (+ download state on tracks)
  download/   DownloadRepository, DownloadWorker, StorageStats
  settings/   SettingsRepository (DataStore)
playback/     PlaybackService (MediaLibraryService), PlaybackConnection, QueueBuilder,
              AudioOutput, WearMediaNotificationProvider
ui/           setup/, browse/, player/, settings/, components/
```

The dependency graph is assembled by hand in `AppContainer`; there is no DI framework.

**The UI always reads Room; the network only ever refills it.** That is what makes the
same screens work offline, and why Downloads is the same artist → album → track hierarchy
under a `downloadState = COMPLETE` filter rather than a parallel set of screens.

`PlaybackService` is a `MediaLibraryService` rather than a bare `MediaSessionService` so
the system media UI, the watch-face media chip, and Bluetooth transport controls all work.

### Why the headphone check wraps the player

The "require headphones" rule is enforced by `HeadphoneGatePlayer`, a
`ForwardingSimpleBasePlayer` the `MediaLibrarySession` is built over, rather than by a
check on a button.

It lived in the UI first — a single `onClick` on the album screen — and did not work. Play
a track from a track row, from Now Playing, from the media notification, from the
watch-face chip or from Bluetooth controls, and none of it went near that check, so the
watch speaker played anyway. Those routes talk straight to the `MediaSession`; the app's
own screens are only one of them. Gating the player is what makes the rule hold for all of
them at once, because the session has no other player to reach.

The UI check still exists, for a different reason: the gate refuses silently, since a
background service cannot legally start an Activity. `MainActivity.startPlayback` catches
the same condition while an Activity is in the foreground and opens the Bluetooth picker,
turning "nothing happened" into something actionable. Only *starting* is gated — pause,
seek and skip pass through untouched.

## Server behaviour this depends on

Measured against a real Jellyfin 10.10.7 instance, not read from docs. Several of these
are counter-intuitive and are the reason the code looks the way it does. The 10.11
release notes document no changes to the audio endpoints, so these behaviours are
expected to hold on 10.11.x, but they have not been re-measured — re-run
`scripts/devicetest.sh` against an upgraded server to confirm.

**10.11 can disable the legacy auth mechanisms.** The hand-built URLs authenticate with
the `ApiKey` query parameter, not the legacy `api_key` spelling: 10.11 adds an
`EnableLegacyAuthorization=false` server option that rejects the old names, and their
removal is scheduled. `ApiKey` is accepted from 10.8 onwards. The SDK's own calls use
the `Authorization: MediaBrowser` header, which is the non-deprecated mechanism.

**10.11 answers 503 during startup, restart and shutdown** (with a `Retry-After`
header). `JellyfinClient` maps this to "Server is starting, try again" in probe and
login rather than misreporting it as "not a Jellyfin server".

**`static=true` ignores `container`.** `/Audio/{id}/stream?static=true&container=mp3`
returns the original FLAC bytes with the `Content-Type` header relabelled to `audio/mpeg`.
It plays, so the bug hides. Only use `static=true` when you actually want the original.

**`/universal` negotiates from the containers you claim to support.** Claim `flac` and you
get direct play (with `Content-Length` and `Range`). Claim only `ogg` and the server
transcodes. This is the lever the quality setting pulls; no `DeviceProfile` is needed.

**Transcoded responses have no `Content-Length` and ignore `Range`.** A `Range` request
returns **200, not 206**, restarting from byte 0. Any resume logic that trusts `Range`
would append a second copy onto a partial file and silently corrupt it. Downloads are
therefore one-shot: `.part` file, validate, rename, and restart from scratch on failure.

**Transcoded streaming uses HLS.** Because seeking within a progressive transcode is
impossible (see above), streaming uses `/Audio/{id}/main.m3u8`, which is a VOD playlist
with the full segment list up front and seeks natively.

**HLS must request `segmentContainer=mp4`.** Jellyfin defaults HLS to MPEG-TS
(`-hls_segment_type mpegts`) and will cheerfully mux Opus into it, but MPEG-TS has no
registered stream type for Opus, so ExoPlayer's `TsExtractor` exposes *no audio track at
all*. This does not raise an error. The player reports `STATE_READY` and `isPlaying`, the
position advances off the standalone media clock, and the entire track is reported as
buffered within a second — because the chunk source races through every segment extracting
zero samples. No decoder is ever created. The result is a UI that looks like it is playing
perfectly, in silence. Requesting fMP4 segments gives Opus, AAC and MP3 alike a container
ExoPlayer can demux; all three were verified to decode from `hls1/main/-1.mp4` +
`hls1/main/0.mp4`.

The diagnostic that separates this from an audio-routing problem: `adb logcat | grep
CCodec` during playback. A healthy stream allocates `c2.android.opus.decoder`; the broken
one allocates nothing.

**Downloads are validated before being committed.** Size is checked against
`duration × bitrate / 8` and the file must actually decode with a plausible duration.
Silent truncation is the documented failure mode of trusting a chunked, length-less
response (Finamp's issue #874 has been open for exactly this since 2024).

## Why Opus is the default

Measured on one 4:55 FLAC (true duration 295.5 s):

| Container / codec | TTFB | Total | Size | Reported duration |
|---|---|---|---|---|
| m4a / aac | **16.51 s** | 17.66 s | 7.29 MB | 295.52 s |
| aac (ADTS) | 1.39 s | 16.26 s | 7.28 MB | **302.74 s — wrong** |
| **ogg / opus** | **1.05 s** | **10.61 s** | 7.31 MB | 295.50 s |
| mp3 | 1.14 s | 13.16 s | 7.09 MB | 295.53 s |

m4a's time-to-first-byte is the *entire transcode* — Jellyfin muxes it with `empty_moov`/
`delay_moov` but no `frag_keyframe`, so nothing flushes until the trailer. It is therefore
not offered at all. Raw ADTS `.aac` has no container header, so duration is inferred from
bitrate and comes out wrong; it is offered but not default.

Library size at each Opus bitrate, for a 4027-track library:
96k ≈ 14.9 GB · 128k ≈ 19.8 GB · 160k ≈ 24.7 GB · 192k ≈ 29.4 GB.

## Toolchain

`android.builtInKotlin=true` in `gradle.properties` is deliberate. AGP 9's built-in Kotlin
is used because the standalone `kotlin("android")` plugin is incompatible with AGP 9's new
DSL at *any* version, and KSP only works with built-in Kotlin from **2.3.x** onwards (the
older `2.2.20-2.0.4` fails configuration outright). This is why Kotlin 2.4.10 / KSP 2.3.10
are pinned; an older Kotlin is only viable on a project with no KSP at all.

The Jellyfin SDK must stay on **1.8.12**, the last of the 1.8.x line, which targets
server 10.11.x (recommended: 10.11.11). 1.9.x requires a Jellyfin server ≥ 12.0.

The SDK's `kotlin-logging` Android artifact ships slf4j-backed classes but declares no
slf4j dependency, so `slf4j-api` plus a logcat binding are added explicitly. Without them
the first API call dies with `NoClassDefFoundError: org/slf4j/LoggerFactory`.

R8 is off for release builds. The bulk of the release speed-up comes from `debuggable
false` and the Compose compiler's release mode, not from shrinking; turning minification on
would put kotlinx.serialization's generated serializers (the Jellyfin SDK's whole model
layer), Room's generated DAOs and Media3's reflective extractor lookup at risk of being
stripped, and none of those failures show up at build time. Enable it only alongside a real
on-device pass over browse, playback and downloads.

Release builds are signed with the debug key on purpose: the app is sideloaded, and sharing
the key makes release an in-place upgrade that keeps the session, library database and
downloaded files. A distinct release key would force an uninstall and wipe all three.

## Testing

JVM unit tests cover the pure logic — URL construction, size estimation, formatting:

```bash
./gradlew :app:testDebugUnitTest
```

Instrumented tests need a real server and a real watch. They skip themselves when the
arguments are absent:

```bash
JELLYFIN_TEST_SERVER=jellyfin.example.net \
JELLYFIN_TEST_KEY=<api key> \
JELLYFIN_TEST_USER=<user GUID> \
scripts/devicetest.sh
```

`JELLYFIN_TEST_USER` is the user's **id**, not the username — the GUID in the page URL
under Dashboard → Users. The tests seed the app's real session from these arguments, and
`LibraryFlowTest` puts the previous session back when it finishes; but the server binds
`userId` as a Guid, so a username here is rejected with 400 on every user-scoped request.
Passing the username once left a watch where original-quality downloads worked and every
transcoded one failed with "HTTP 400", because only the transcode URLs carry the user id.
The script now refuses a non-GUID value, `ServerSession` refuses to be constructed with
one, and the app treats a malformed stored id as "not signed in".

`scripts/devicetest.sh` exists because `./gradlew :app:connectedDebugAndroidTest` insists
on the Android SDK's bundled `adb`. Where that binary will not run (see NixOS below), the
task fails with "Could not create ADB Bridge". The script builds the APKs with Gradle and
drives `am instrument` using the system `adb` instead.

`JELLYFIN_TEST_TALKS_ARTIST` optionally supplies a `MusicArtist` id whose audio lives in a
library Jellyfin does not classify as music (collection type `books`), enabling the
regression test for artists with no `MusicAlbum`.

## Capturing screenshots

```bash
adb exec-out screencap -p > screenshot.png
```

## NixOS

Two binaries shipped by the Android toolchain are dynamically linked against a generic
loader and will not run:

- **`aapt2`**, which AGP downloads from Maven. The build fails with `AAPT2 … Daemon startup
  failed`. Point Gradle at the nixpkgs-patched binary. AGP reads this only from a real
  Gradle property, so pass it per-invocation:

  ```bash
  ./gradlew :app:assembleDebug \
    -Pandroid.aapt2FromMavenOverride=$(nix build --no-link --print-out-paths nixpkgs#aapt)/bin/aapt2
  ```

  or set it once in `~/.gradle/gradle.properties`:

  ```properties
  android.aapt2FromMavenOverride=/nix/store/…-aapt-…/bin/aapt2
  ```

  It is kept out of the committed `gradle.properties` because the store path differs on
  every machine.

- **`adb`** from the SDK, which is why `scripts/devicetest.sh` exists. The script picks up
  `aapt2.path` and `java.home` from `local.properties` (gitignored) if set, so it needs no
  arguments once those are in place.
