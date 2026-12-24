# NVR View

Live view of your security cameras on an Android TV. It connects straight to the NVR (or to the cameras) on the home network over RTSP. There's no cloud and no account, and it doesn't do playback or recording.

The launcher label is **Cameras**. It works with Reolink, Provision-ISR, Hikvision/Dahua-style recorders and anything that speaks ONVIF, and with as many recorders as you like. Phones and tablets work too (touch is supported).

- Opens straight to the cameras. There's nothing to configure: every camera is on screen, and the layout scales to however many there are. 4 cameras show as 2×2, 7 as rows of 3, 2 and 2, and 30 fill the screen in 5 rows of 6. The only button is **Settings**.
- Click a camera to open it full screen. In full screen, Left/Right switch cameras and Back returns to the overview. OK shows a small bar with Zoom +, Zoom −, Sound and Snapshot (when zoomed in, the arrows move the picture).
- The overview plays each camera's sub stream; full screen plays the main stream.
- **Lots of cameras:** a TV can only decode a limited number of live streams at once (Settings → Picture and tour → *Most cameras playing at once*, default 9). With more cameras than that, tiles show each camera's latest still picture. The live slots then work through them a few cameras at a time, refreshing each still. The camera you've selected is always live. With the default limit, 64 cameras each refresh about every 40 seconds. Up to 256 cameras fit on one screen; beyond that, Channel ± changes page.
- Other remote keys: 1 to 9 open that camera, Channel ± changes page, Play/Pause starts the tour, Menu opens Settings.
- **Night dimming** (off by default): Settings → Picture and tour → *Dim the screen at night* darkens the pictures between two hours you choose.
- Reconnects on its own with back-off. A tile that drops shows "Reconnecting…" or "Offline" with the last time it was seen.
- **Adding a recorder takes three fields**: IP (or pick it from the recorders found on the network), username, password. The app works out the brand, stream format, number of cameras and, on Reolink, the camera names.
- **Set up from my phone**: Settings shows a QR code. Scan it with a phone on the same Wi-Fi and a setup page opens on the phone, where you can add recorders, type passwords, rename and arrange cameras, take backups and read the logs.
- Updates itself from GitHub Releases. Remote `config.json`. Automatic config snapshots with one-click restore. Support and diagnostics screens.

## Contents

1. [Building](#building)
2. [Signing key](#signing-key)
3. [Installing on the TV](#installing-on-the-tv)
4. [Adding a recorder](#adding-a-recorder)
5. [Stream URL presets and sources](#stream-url-presets-and-sources)
6. [Remote config.json](#remote-configjson)
7. [Releasing an update](#releasing-an-update)
8. [Remote support](#remote-support)
9. [Backups](#backups)
10. [Development and testing](#development-and-testing)

## Building

Needs JDK 21 and the Android SDK (platform 37.2, build-tools 37). The Gradle wrapper is included.

```sh
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk  (id …nvrview.debug, installs next to release)
./gradlew assembleRelease      # app/build/outputs/apk/release/nvrview-release.apk  (signed, see below)
./gradlew testDebugUnitTest    # unit tests
```

minSdk 26 (Android 8), targetSdk 37.

## Signing key

Every APK the TV gets (adb installs and GitHub releases) must be signed with the **same key**. Android refuses to update an app signed with a different key, and the in-app updater also checks the signer itself before installing. If the key is lost, the app has to be uninstalled and set up again from scratch.

Create the key once:

```sh
mkdir -p ~/.android-keys/nvrview && cd ~/.android-keys/nvrview
keytool -genkeypair -v -storetype PKCS12 -keystore nvrview-release.jks \
  -alias nvrview -keyalg RSA -keysize 4096 -validity 36500 \
  -dname "CN=NVR View"
cat > signing.properties <<EOF
storeFile=$HOME/.android-keys/nvrview/nvrview-release.jks
storePassword=…
keyAlias=nvrview
keyPassword=…
EOF
chmod 600 signing.properties nvrview-release.jks
```

Point the build at it in `local.properties` (not committed):

```
nvrview.signing=/Users/you/.android-keys/nvrview/signing.properties
```

Alternatively, set the environment variables `NVRVIEW_STORE_FILE`, `NVRVIEW_STORE_PASSWORD`, `NVRVIEW_KEY_ALIAS` and `NVRVIEW_KEY_PASSWORD` (CI uses these). If no signing configuration is found, `assembleRelease` produces an unsigned APK.

**Storing it safely:** `*.jks` and `signing.properties` are git-ignored. Keep a copy somewhere that isn't this repo, such as a private repo, a password manager, or an encrypted USB stick. Losing the passwords is as bad as losing the file.

Check which key an APK was signed with:

```sh
apksigner verify --print-certs app/build/outputs/apk/release/nvrview-release.apk
```

## Installing on the TV

First, on the TV, enable **Developer options** (Settings → Device Preferences → About → click *Build* 7 times).

### Option A: adb over the network (from your computer)

1. On the TV, go to Developer options → **Network debugging** / **USB debugging** → on. Note the TV's IP (Settings → Network).
2. On the computer:
   ```sh
   adb connect 192.168.1.40:5555     # the TV's IP; accept the prompt on the TV the first time
   adb install -r nvrview-release.apk
   ```
   On Android 11+ TVs that offer **Wireless debugging** with a pairing code, run `adb pair <ip>:<pair-port>` first, then `adb connect <ip>:<port>`.

### Option B: Downloader app (on the TV only)

1. Install **Downloader** (by AFTVnews) from the Play Store on the TV.
2. Settings → Apps → Security & restrictions → **Install unknown apps** → Downloader → allow.
3. In Downloader, enter the release link:
   `https://github.com/codemastervy/nvr-view/releases/latest/download/nvrview-release.apk`
4. Install, then delete the APK when Downloader offers.

### Allowing self-updates

The first time the app installs an update it asks for permission to **install unknown apps**. Allow it for Cameras (Settings → Apps → Security & restrictions → Install unknown apps → Cameras). After that, updates take two clicks: Update, then Install.

On Android 17 the app also asks for **"access local network devices"**. Allow it, or it can't reach the recorder. If it was refused, the app shows a button that opens the right settings page.

## Adding a recorder

**Settings → Recorders → + Add a recorder** (or *Set up with the remote* on the welcome screen). The TV lists the recorders it finds on the network. Pick one (or type its IP), type the password, press **Add**. The phone page has the same three-field form at the top.

The app then works the rest out by itself:

1. Checks which ports answer, so "wrong IP" and "streaming switched off" give different messages.
2. **Reolink:** logs in to the recorder's own API (the password is sent in the request body, never in a URL), reads the model, the channel count and the camera names, and hides empty channels.
3. **ONVIF** on the usual ports (8000, 80, 8080, 8899, 2020): channel count and exact stream addresses, for any brand. Addresses are only used if they actually play.
4. Otherwise it tries every known stream address format (Reolink, all the Provision variants, Hikvision, Dahua) until one plays, then counts the channels.

A rejected password stops it straight away (one try), so it never locks the recorder's login. The same goes for everyday use: one camera proves the login before the others use it, and a refused login isn't tried again for 5 minutes or until you change something. When it can't finish it says what to change, for example where to switch RTSP on for that brand.

For a recorder that's already added, **Find cameras automatically** on its page runs the same thing again (for example after cameras are added to the recorder). A camera that happens to be unplugged at the time is kept. **Advanced setup** still lets you pick the brand, preset and URL templates yourself:

| Field | Notes |
|---|---|
| Brand / preset | Picks the URL templates. See below. |
| Host | The recorder's IP on your network. Give it a fixed (reserved) address in your router. |
| RTSP port | 554 on almost everything. |
| ONVIF port | Reolink: 8000. Provision: usually 80 (sometimes 8000 or 8080, shown in the recorder's network settings). |
| Username / password | A recorder user. It's better to make a separate **view-only** user for the TV than to use admin. |
| Channels | How many camera inputs. One camera per channel is created automatically. |

Each camera row has a **Test** button. It connects, shows a picture, and if it fails it shows the exact error in plain English (wrong password, not found, unreachable, codec not supported…). Settings → Help → Diagnostics shows the exact URL tried (password masked), codec, resolution and transport, plus the **stream description (SDP) exactly as the recorder sent it** (credentials masked) — so an unfamiliar recorder's format can be read straight from the phone setup page without any tools.

**ONVIF discovery** (part of *Find cameras automatically*) logs in over ONVIF (WS-Security digest, with HTTP digest as fallback). It lists the recorder's video sources and fills in each camera's main and sub stream address. When the preset URLs don't work, use this.

### Finding the settings on the recorder

- **Reolink NVR:** in the web UI or the Reolink app go to Settings → Network → Advanced → **Server Settings** (or Port Settings). Turn **RTSP** on (port 554), and turn **ONVIF** on (port 8000) if you want discovery. Recent firmware ships with RTSP off.
- **Provision-ISR NVR:** go to Main menu → Network → **Port** (or Network → Network Settings): *RTSP port* (default 554) and *HTTP port* (default 80, which is also the ONVIF port on most models). Some firmware needs **ONVIF** turned on under Network → ONVIF / Platform access. Default login on older units is `admin` / `123456`, and newer ones ask you to set a password on first start.
- **Cameras straight from the NVR's PoE ports** usually aren't reachable directly from the LAN. Use the NVR URLs. The *camera direct* presets are for cameras plugged into the network switch.

## Stream quirks the app repairs

The video library (Media3 1.11) refuses streams whose description (SDP) bends the rules, and many recorders do. Before the player sees it, the app rewrites the description (`player/SdpFixer.kt`); the video itself is never touched. Each rule is for a failure seen on real devices:

| Problem | Seen on | What the app does |
|---|---|---|
| Lines ending in `\n\r` or stray newlines | Reolink RLN36 (tested), BambuLab ([media#2357](https://github.com/androidx/media/issues/2357)) | Normalises line endings |
| H.264/H.265 without `sprop-parameter-sets` / `sprop-vps/sps/pps`, or no `fmtp` line at all | Reolink B800 behind an NVR ([PiPup#86](https://github.com/mhoogenbosch/PiPup/issues/86)); common on TVT/Hisilicon recorders | Reads the codec setup data from the start of the video once (`SpropProbe`) and adds it |
| `profile-level-id` missing | Various | Worked out from the SPS |
| Audio that breaks the stream (AAC without `config`, AAC that buffers forever) | [media#893](https://github.com/androidx/media/issues/893), [media#1401](https://github.com/androidx/media/issues/1401) | Audio is left out when the camera's sound is off (the default); broken AAC is always left out |
| `a=range:clock=…` | Hikvision ([media#2322](https://github.com/androidx/media/issues/2322)) | Replaced with `npt=now-` |
| ONVIF metadata / application tracks | ONVIF devices | Left out |

Each fix is logged ("Fixed the stream description: …") and shows up in Settings → Help → Diagnostics and in "Send logs".

## Stream URL presets and sources

Placeholders in templates: `{user}` `{pass}` (URL-encoded automatically), `{ip}`, `{port}`, `{ch}` (1, 2, …), `{ch2}` (01, 02, …), `{ch0}` (0, 1, …), `{stream}` (`main`/`sub`), `{streamnum}` (1/2), `{stream0}` (0/1). Every template can be edited per recorder. Each camera can override quality (main/sub/auto) and transport (TCP/UDP). The default is RTP over TCP, which is the most reliable on Wi-Fi.

### Reolink (tested on a real Reolink NVR)

| Preset | Main | Sub |
|---|---|---|
| **Reolink NVR (official)** | `rtsp://{user}:{pass}@{ip}:{port}/Preview_{ch2}_main` | `…/Preview_{ch2}_sub` |
| Reolink older | `…/h264Preview_{ch2}_main` | `…/h264Preview_{ch2}_sub` |
| Reolink 4K | `…/h265Preview_{ch2}_main` | `…/h264Preview_{ch2}_sub` |

Sources: [Reolink: Introduction to RTSP](https://support.reolink.com/hc/en-us/articles/900000630706-Introduction-to-RTSP/), [Reolink: Live view via RTSP](https://support.reolink.com/hc/en-us/articles/360007010473-How-to-Live-View-Reolink-Cameras-via-RTSP/), [RTSP on the RLN8-410](https://reolink.com/topic/access-rtsp-streams-on-rln8-410/). Reolink's ONVIF port is 8000. Main streams on 4K models may be H.265, and the app reports it if the TV can't decode that.

### Provision-ISR (not tested on hardware: try them in this order)

Provision-ISR NVRs run TVT-based firmware. Channels are 1-based. Main = full resolution (often H.265), sub = small H.264, which is ideal for grids.

| # | Preset | Main | Sub |
|---|---|---|---|
| 1 | **chID (recommended)** | `rtsp://{user}:{pass}@{ip}:{port}/chID={ch}&streamType=main&linkType=tcp` | `…/chID={ch}&streamType=sub&linkType=tcp` |
| 2 | chID, no linkType | `…/chID={ch}&streamType=main` | `…/chID={ch}&streamType=sub` |
| 3 | ?chID query form | `rtsp://{user}:{pass}@{ip}:{port}?chID={ch}&streamType=main` | `…?chID={ch}&streamType=sub` |
| 4 | chID 2-digit | `…/chID={ch2}&streamType=main&linkType=tcp` | `…sub…` |
| 5 | /Streaming/channels | `…/Streaming/channels/{ch}01` | `…/Streaming/channels/{ch}02` |
| 6 | Camera direct | `rtsp://{user}:{pass}@{camera-ip}:554/profile1` | `…/profile2` |
| 7 | Camera direct | `…/profile1` | `…/profile3` |
| 8 | Camera direct | `…/11` | `…/12` |
| 9 | Older camera | `rtsp://…:10554/tcp/av0_0` | `…/tcp/av0_1` |

If none of these work, use **ONVIF discovery**: it asks the recorder for the real addresses.

Sources:
- [Home Assistant community: Provision-ISR + Frigate](https://community.home-assistant.io/t/provision-isr-frigate/584699) (chID / streamType URLs on Provision NVRs)
- [Home Assistant community: Provision-ISR DI-340IPE video stream](https://community.home-assistant.io/t/provision-isr-camera-di-340ipe-video-stream/585232)
- [Camlytics: Provision RTSP URLs by model](https://camlytics.com/camera/provision) (/profile1, /11, /tcp/av0_0 on port 10554)
- Provision-ISR camera manuals: [DI-340IP536](https://provision-isr.nl/files/products/199/handleiding-provision-isr-di-340ip536.pdf), [DMA-390IP528](https://provision-isr.nl/files/products/214/handleiding-provision-isr-dma-390ip528.pdf), [I3-390IP04](https://provision-isr.nl/files/products/21/handleiding-provision-isr-i3-390ip04.pdf) (RTSP port 554, ONVIF support, admin / 123456 default)
- Provision-ISR NVR manuals: [NVR5-4100X](https://www.notice-facile.com/en/manual/792154/provision-isr+nvr5-4100x), [NVR8-8200FA](https://www.notice-facile.com/en/manual/881375/provision-isr+nvr8-8200fa) (port settings, ONVIF / platform access)
- [VideoExpertsGroup: Provision-ISR default login](https://www.videoexpertsgroup.com/glossary/provision-isr-login). This lists port 37777, but that's the client-software port, not RTSP.

### Generic

Custom (type your own), Hikvision-style `/Streaming/Channels/{ch}01|02`, Dahua-style `/cam/realmonitor?channel={ch}&subtype={stream0}`, and ONVIF-only (no template, discovery fills every camera).

### Codecs

The grid uses sub streams, which are almost always H.264. Full screen uses the main stream, which can be H.265 on 4K/5MP+ cameras. Most TVs from 2017 on decode H.265 in hardware. If a TV can't, set that camera's quality to *sub* in its settings. If the hardware decoder keeps failing, the app switches to Android's software decoder automatically.

## Remote config.json

The app can pull layout, cameras and settings from a JSON file, so you can rearrange things without touching the TV. It checks on start-up and once a day, and applies the file only when it changes. A snapshot is taken before every change.

- **Passwords are never in this file.** They stay encrypted on the TV (Android Keystore). Recorders are matched by `id`, or by host + username, so the password stays attached when names change.
- **A password can't be redirected.** If the file moves a recorder (or one of its stream addresses) to somewhere outside your home network, the saved password is dropped and has to be typed again on the TV.
- The address must be `https://`. Plain `http://` works only for a server on your own network. The GitHub token is only ever sent to GitHub.
- Ids may use letters, numbers, `_`, `.`, `:` and `-`.
- Only the sections present in the file are touched. A file with only `"settings": {"tourEnabled": true}` changes just that setting.
- **This repo is public**, so don't put your home layout in it. Use a **secret Gist** and paste its *raw* URL into Settings → Help → Remote management → *Remote setup file URL* (or set it on the phone page's Settings tab). The default URL is `https://raw.githubusercontent.com/{owner}/{repo}/main/config.json`.

See [`config.example.json`](config.example.json) for the full format. The main keys:

```json
{
  "version": 2,
  "motd": "Shown at the top of the screen; empty to hide",
  "nvrs":   [ { "id", "name", "brand", "host", "rtspPort", "onvifPort", "username", "channels", "presetId", "mainTemplate", "subTemplate" } ],
  "cameras":[ { "id", "nvrId", "channel", "name", "hidden", "order", "groupId", "favourite", "quality", "transport" } ],
  "groups": [ { "id", "name", "order" } ],
  "layouts":[ { "id", "name", "cameraIds", "groupId" } ],
  "settings": { "homeLayout", "tourEnabled", "tourSeconds", "decoderCap", "showClock", "autoUpdate", "...": "…" }
}
```

The easiest way to get a starting file is the phone page: **Settings tab → Export setup**. It downloads exactly this format with the passwords removed.

## Releasing an update

The app checks `https://api.github.com/repos/{owner}/{repo}/releases/latest` on launch, once a day, and from Settings → Help → Updates → *Check now*. It needs a release asset named **`nvrview-release.apk`**. Auto-update is on by default: the app downloads the APK and checks that it's the same package, signed with the same key and has a higher `versionCode`. Then it shows "Update ready → Install". It handles no network, GitHub rate limits and releases with no APK, and shows the reason on the Updates screen.

The GitHub Actions workflow (`.github/workflows/release.yml`) does the build:

1. **One-time: add the repository secrets** (Settings → Secrets and variables → Actions):

   | Secret | Value |
   |---|---|
   | `NVRVIEW_KEYSTORE_BASE64` | `base64 -i ~/.android-keys/nvrview/nvrview-release.jks \| pbcopy` |
   | `NVRVIEW_STORE_PASSWORD` | keystore password |
   | `NVRVIEW_KEY_ALIAS` | `nvrview` |
   | `NVRVIEW_KEY_PASSWORD` | key password |

2. **Each release:**
   - Bump `versionCode` (+1) and `versionName` in `app/build.gradle.kts`, then commit.
   - Run `git tag v0.2.0 && git push origin main v0.2.0`. The tag must equal `v` + versionName, or the workflow stops.
   - The workflow runs the tests, builds and signs, verifies the signature, and creates the release with `nvrview-release.apk` attached. A tag containing `-` (e.g. `v0.2.0-beta.1`) becomes a pre-release, which TVs only pick up with *Include pre-releases* on.

**Private repo?** The API then needs a token. Create a fine-grained token with *Contents: read* on this repo only and enter it at Settings → Help → Remote management → *GitHub token* on the TV (or on the phone page). It's stored encrypted and never exported.

Settings → Help → Updates also has the repository owner / name, for pointing at a fork.

## Remote support

Everything is in plain sight under Settings. There's no PIN and nothing hidden.

- **Status bar:** a slim red line at the bottom of the home screen, shown only when something is wrong, e.g. "3 cameras offline · Front door since 14:02". It's easy to read out over the phone.
- **Support screen:** app version, each recorder's reachability, last update check, last error per camera, the TV's IP, and a recent-errors list that survives restarts.
- **Dropouts:** Settings → Help → *Dropouts* (and the phone page's Logs tab) lists when each camera was off for a minute or more, how long for and why, for "it keeps going off at night". It only knows about the time the app was open.
- **Send logs:** uploads the logs plus the config with passwords masked. It goes to a *secret* Gist if a GitHub token with `gist` scope is set, otherwise to a webhook URL if one is set, otherwise to an email app if the TV has one. The phone page's **Logs** tab can always copy them without any setup.
- **Heartbeat** (optional, off by default): posts a short status (version, cameras online, last error) to a Gist or webhook at an interval you set (minimum 15 minutes).
- **Message of the day:** `motd` in config.json shows a line at the top, e.g. "Cameras back on Friday".
- **Self-healing:**
  - Each stream reconnects with exponential back-off (1 s → 30 s).
  - A watchdog reloads a stream that stops delivering frames.
  - Off-screen cameras are probed every minute.
  - Wake-on-LAN can be sent to a recorder that stops answering.
  - After a crash the app reopens itself (at most 3 times in 10 minutes, and only if it was on screen).
- **Reset to known-good:** Settings → Help → Status and support → *Reset to known-good setup* downloads your remote config.json again and restarts the cameras (a backup is taken first). Without a remote file, restore a snapshot under Settings → Help → Backups.

## Backups

Snapshots of the whole setup are taken automatically and silently:

- every 15th time the app is opened
- before an app update
- before a remote config change
- before a restore

The last 10 automatic snapshots are kept; manual ones are kept separately. Under **Settings → Help → Backups** you can restore any of them (the current setup is saved first, so a restore can be undone), save one now, and export or import a JSON file. Passwords in snapshots stay encrypted with the TV's own key. If the saved setup is ever damaged (a power cut at the wrong moment), the app goes back to the newest backup by itself.

A downloaded backup only holds passwords in that encrypted form, which no other device can read, so after importing on another TV you re-type them once.

## Development and testing

- `dev-stream.properties` (see the `.example`) puts a test stream URL in debug builds.
- The emulator can't reach your LAN cameras directly. Run any RTSP server on the Mac and use host `10.0.2.2`. The emulator's own gRPC server takes `127.0.0.1:8554`, so use another port.
- Unit tests cover URL templates and credential encoding, the ONVIF digest (with the spec test vector) and discovery against a mock server, camera sync, the remote-config merge (passwords kept), version comparison, backup pruning, restore and recovery, and the login guard. `SafetyTest` holds the checks for hostile input: setup files, recorder answers, ids and addresses.

## Privacy and security notes

- NVR passwords are encrypted with an Android Keystore key (AES-GCM) and can't be exported. Every log line passes through a masker (URL credentials, `password=` values, auth headers and known secrets become `****`).
- The phone setup server only runs while the QR screen is open. It answers only devices on the local network, and only with the one-time token from the QR code. Its Cameras tab shows each camera's latest picture, so you can tell which one you are renaming.
- Cleartext HTTP is allowed because recorders on the LAN don't use HTTPS. GitHub traffic is HTTPS.
