# Fermata Plex

A personal fork of [Fermata Xtream](https://github.com/malebuffy/Fermata-Xtream) (itself a fork of [Fermata Media Player](https://github.com/AndreyPavlenko/Fermata)). It adds a built-in **Plex** client and a **full-screen Android Auto app** that works well on cars with only a rotary knob.

> **Not affiliated with Plex Inc., Google, or the Fermata / Fermata Xtream developers.** Earlier builds were called "Fermata Xtream" and "FS Fermata Play"; it's the same app (same package), so updates install over them. This is a hobby build for personal use. It isn't on Google Play. If anyone charged you for it, you were scammed.

---

## What it does

### Plex
- **Sign in either way:**
  - Through the Plex website with a PIN, which works even with the phone mounted in the car.
  - By pasting a Plex token in Settings.
- **Browse your servers:** offline servers are skipped, and the fastest connection is picked automatically (local, then remote, then relay).
- **Libraries,** with **Continue Watching** and **Recently Added** for each one.
- **Direct play** of video and music: no server-side transcoding.

### Android Auto
A full-screen car app built on Android Auto's own screens, so the **knob, press and Back button work natively** and the selected item is always highlighted.

- **Home:** a grid of tiles in the same order as the phone's main menu: Continue, Plex, TV, Radio, Video Player, plus Folders, Favorites and Playlists when they have content.
- **Browsing:** Android Auto lists. Back goes up one level. Long lists are paged.
- **Playback:**
  - Video fills the screen, with play/pause, rewind, fast-forward, stop and a picture-fit button (16:9 / fill / fit).
  - Back stops playback and returns to the list.
  - Video continues to the next item in the folder.
- **Status screens** between items: *Loading…*, *Can't play this*, and the station or track name for radio and music.
- **Keeps the car on this app's audio** after you stop, instead of letting the car jump back to its own radio.
- **Honors the "video in motion" setting** from the phone app.

### Kept from Fermata Xtream
- **IPTV / M3U TV and radio:** includes the built-in free lists and a **Restore Free-TV channels** button for when an imported backup loses them.
- **Local files:** **Video Player** (all videos on the phone, by folder) and **Folders** (folders and network shares you add).

### Phone UI
- **Selected-tile highlight color** for the main menu: a color wheel with presets, solid fill or outline.

---

## Installing

1. Download the latest `fermata-plex-arm64-*.apk` from [Releases](../../releases). Builds are for **arm64** phones.
2. Install it with **[UnknownAuto](https://github.com/GitMag/UnknownAuto)**, not a normal tap-to-install. Android Auto only lists sideloaded car apps that it believes came from Google Play, and UnknownAuto takes care of that.
3. **Updates:** install each new APK through UnknownAuto again. Updates install over the old version and keep your settings and Plex sign-in.

In Android Auto, open **Fermata Plex**. (**Fermata Plex Mirror** is the screen-mirroring entry inherited from Fermata Xtream.)

### Signing in to Plex
On the phone, open the **Plex** tile, then either:
- **Sign in with Plex:** tap **+** and approve the PIN in the browser, or
- **Paste a token:** use **Settings → Plex**.

---

## Using it in the car

| Control | Action |
|---|---|
| Turn or nudge the knob | Move between tiles, rows or buttons |
| Press the knob | Open or play the selected item, or activate the selected button |
| Back | Go up one level. During playback, stop and return to the list |

Video is blocked while driving unless you allow it under **Settings → Video settings → Video in motion** in the phone app.

---

## Known issues
- **Dead IPTV channels** can show *Loading…* for a while before *Can't play this*. The app retries and tries a second player first.
- **The classic Fermata projection entry** (the phone UI shown inside Android Auto) doesn't appear when installed this way. Use **Fermata Plex**.

---

## Building

Builds run on **GitHub Actions** (`.github/workflows/build-plex.yml`) on every push to the `plex` branch. Each run publishes a prerelease with the APK.

**Manual runs** can set:
- `app_id_sfx`: the package-name suffix (default `.plex`; empty means the original package name).
- `app_id`: a different base package name, for test builds.

**To build locally,** you need JDK 21, Android SDK, NDK `29.0.14206865` and CMake `4.1.2`:

```sh
NO_GS=true ./gradlew :fermata:packageAutoReleaseUniversalApk \
  -PABI=arm64-v8a -PAPP_ID_SFX=.plex -Pfree=true
```

**Left out of the build:** on-device subtitle generation (Whisper), subtitle translation (Opus-MT, ML Kit), and the web browser / YouTube and ChatGPT add-ons. Dropping the subtitle features cuts about 65 MB from the APK; the others are tiny. Their settings and menu entries are hidden too. Pass `-PEXCLUDE_MODULES=` (empty) to build them back in, or name your own comma-separated list of modules to skip.

**Where the code lives:**
- Plex add-on: `modules/plex/`
- Android Auto screens: `fermata/src/auto/.../auto/PlayFsService.java` and `SurfaceCard.java`

---

## Credits and license
- **[Fermata Media Player](https://github.com/AndreyPavlenko/Fermata)** by Andrey Pavlenko: the media player this is built on.
- **[Fermata Xtream](https://github.com/malebuffy/Fermata-Xtream)** by malebuffy: the Xtream / IPTV, mirroring and full-screen Android Auto work this fork starts from.

Licensed under the **GNU GPL v3**, like the projects it's based on. See [LICENSE](LICENSE).

*Plex is a trademark of Plex, Inc. Android Auto is a trademark of Google LLC.*
