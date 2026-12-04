![GitHub language](https://img.shields.io/github/languages/top/TangoMan75/freeremote)
![GitHub license](https://img.shields.io/github/license/TangoMan75/freeremote)
[![GitHub release](https://img.shields.io/github/v/release/TangoMan75/freeremote?sort=semver)](https://github.com/TangoMan75/freeremote/releases/)
[![GitHub release date](https://img.shields.io/github/release-date/TangoMan75/freeremote)](https://github.com/TangoMan75/freeremote/releases/)
![GitHub commit activity](https://img.shields.io/github/commit-activity/m/TangoMan75/freeremote)
![GitHub stars](https://img.shields.io/github/stars/TangoMan75/freeremote)
![Visitors](https://api.visitorbadge.io/api/visitors?path=https%3A%2F%2Fgithub.com%2FTangoMan75%2Ffreeremote&labelColor=%23697689&countColor=%2337d67a&style=flat)

FreeRemote
===

An Ad-Free Android Remote for Android TV, Freebox and Freebox Player
-----------------

**FreeRemote** turns an Android phone into a remote for Android TV, legacy
Freebox V5/Crystal and Freebox Player V6/Mini set-top boxes. It speaks the
native protocol of each target, discovers devices on the local network, and
adds a TV guide, app shortcuts, touchpad input and encrypted credential storage.

🌐 Project
-------------

- GitHub repository: [github.com/TangoMan75/freeremote](https://github.com/TangoMan75/freeremote)
- Releases: [github.com/TangoMan75/freeremote/releases](https://github.com/TangoMan75/freeremote/releases)
- github page: [tangoman75.github.io/freeremote](https://tangoman75.github.io/freeremote)

🚀 Features
-----------

### ⚡ Device discovery

1. **mDNS discovery:** finds `_androidtvremote2._tcp.`, `_androidtvremote._tcp.` and `_hid._udp.` services.
2. **Subnet fallback:** probes UDP port 24322 and TCP port 6466 across the local Wi-Fi subnet for the enabled device types, so devices are found even when mDNS is filtered or `NsdManager` fails.
3. **Remembered devices:** the last detected device addresses and ports are stored and checked first on the next launch. If at least one is online it is used directly and no discovery runs; otherwise a full scan starts automatically. Items show **Online**, **Connected** or **Unreachable**. Tap a saved device to force a connection to it; unreachable entries retry their saved address directly without a new scan, and any entry can be removed with the **✕** button.
4. **Device type selector:** enable **Freebox Player** (24322) and/or **Android TV** (6466). Both are enabled by default, and at least one stays enabled.
5. **Live scanner:** shows a spinner, the phone address, mDNS events, HTTP probes and every scanned IP in a timestamped log.
6. **Fast hand-off:** the first device found opens in the Remote tab immediately while discovery continues in the background. The Devices tab remains available for choosing another device.
7. **Reliable mDNS:** holds a Wi-Fi multicast lock during discovery and serializes mDNS resolution to avoid the `NsdManager` single-resolve limit.
8. **Project info:** the Devices tab shows the license, author, contact, website and GitHub repository, with the links opening in the browser or mail app.

### ⚡ Android TV control

1. **Remote v2 pairing:** connect with the 6-character code shown on the TV.
2. **Mutual TLS:** every install uses its own client certificate.
3. **Certificate pinning:** the TV certificate is pinned after pairing.
4. **Full remote layout:** power, back, home, D-pad, OK, volume, channel, mute, media, numbers, menu, info, search, settings and coloured keys.
5. **App launcher:** open common Android TV app links or any custom deep link from the Apps tab.
6. **Text entry:** type into the focused field through the Remote v2 input-method bridge.
7. **Touchpad fallback:** the touch panel and arrow buttons map to D-pad navigation because the Remote v2 protocol exposes no pointer API.

### ⚡ Freebox Player HID control

1. **Native RUDP transport:** a Java implementation of the Freebox Player HID protocol over UDP 24322.
2. **Complete key set:** power, AV, Free, menu, info, search, stop, media, track, zoom, browser and app-launch keys, checked against the Freebox SDK.
3. **Pointer support:** a relative HID mouse report lets you drag to move the pointer and tap to click.
4. **Unicode text entry:** send any text to the player through the Unicode HID report.
5. **Remote layout:** numeric keypad, navigation cluster, and a volume/channel/playback cluster with mute, record and transport keys, based on `remotefreebox-gui`.
6. **Resilient connection:** keep-alive pings, retransmission with backoff, peer timeout detection and orderly virtual-device removal.
7. **Early registration:** the HID device registration completes as soon as the remote is announced, so the player can open or grab it later without failing the connection.

### ⚡ Legacy Freebox control

1. **Local HTTP remote API:** discover Freebox V5/Crystal through `hd1.freebox.fr` or `hd2.freebox.fr`.
2. **Remote-code authentication:** connect with the remote code configured on the box.
3. **Full remote layout:** power, back, Free, D-pad, volume, channel, mute, media, numbers, menu, info, search, settings and coloured keys.
4. **Channel list and tuning:** browse the available channels and switch directly from the TV guide.
5. **Touchpad fallback:** the touch panel maps to D-pad navigation because the legacy API exposes no pointer commands.

### ⚡ TV guide and favourites

1. **Freebox OS EPG:** load the current programme per channel from `/api/v6/tv/epg` and change channel in one tap.
2. **Rich programme details:** channel logos, programme pictures, title, subtitle, description, genre, year, duration, start/end time and a live progress bar.
3. **Search and sort:** filter by show name, then sort by show name, channel name or channel number. Tap the active sort button again to reverse the order.
4. **Show detail view:** tap a channel for every available field, plus a large **Tune** button that keeps the detail view open.
5. **Favourites:** use **Add to favorite** / **Remove from favorite** on a show, then filter the guide with **Favorite**. Favourites are stored per device and combine with search and sorting.
6. **Pull to refresh:** pull the guide list down to reload channels and programmes.
7. **Graceful fallbacks:** legacy Freebox shows a channel-only guide, while plain Android TV shows a channel-only/empty state because Remote v2 has no EPG endpoint.

### ⚡ Apps and touchpad

1. **Six tabs:** **Devices**, **Remote**, **TV guide**, **Apps**, **Touchpad** and **Options**.
2. **Language and theme:** the Options tab switches the whole app between English, French and Spanish, and between device, light and dark themes.
3. **App shortcuts:** launch the Freebox Player app keys (TV, Replay, Videoclub, Netflix, YouTube and others) or enter a custom Android TV app link.
4. **Touch panel:** drag to move the Freebox Player pointer and tap to click; arrows nudge the pointer.
5. **Keyboard and zoom:** send text through the keyboard button and use the **+** / **−** buttons for zoom (the legacy Freebox has no zoom key).
6. **Sticky status bar:** the Remote, TV guide, Apps, Touchpad and show-detail views show the device name and a single action button that reads **Connect** when the connection is down and **Connected** when it is up.
7. **Comfortable controls:** remote buttons use the full available width so touch targets stay large on any phone.
8. **Material 3 interface:** AndroidX Material Components shape the app bar, tabs, buttons, cards, text fields and dialogs. The theme follows the system light or dark setting unless device, light or dark is chosen in Options.

### ⚡ Privacy and security

1. **No ads or tracking:** no AdMob, Firebase, analytics, crash reporting, billing or Wear OS.
2. **Minimal permissions:** no location, storage, contacts, camera, microphone, SMS or phone-state access.
3. **Encrypted credentials:** the Freebox remote code and Freebox OS app token are encrypted with AES/GCM using an AndroidKeyStore-backed key. The Freebox OS session token stays in memory only.
4. **No backups:** `allowBackup=false` and extraction rules exclude all app data.
5. **Scoped cleartext:** HTTP is permitted only for `freebox.fr`, matching the local Freebox API design.
6. **Lean dependencies:** AndroidX AppCompat and Material Components provide the interface; all protocol and DER/X.509 code lives in `app/src/main/java/fr/tangoman/freeremote`.

📡 Protocols
------------

1. **Android TV Remote v2:** pairing with a per-install client certificate, server certificate pinning after `SECRET_ACK`, key events, app-link launch and input-method text entry.
2. **Freebox Player HID over RUDP:** UDP 24322, HID descriptor exchange, keyboard/consumer-control/desktop/Unicode/relative-mouse reports, keep-alive and retransmission.
3. **Legacy Freebox HTTP remote:** channel discovery and key commands over the local HTTP API exposed by V5/Crystal boxes.
4. **Freebox OS TV API:** undocumented `/api/v6/tv/epg` endpoints, used in the same way as the Kodi `pvr.freebox` add-on.

📦 Installation
---------------

**FreeRemote** requires JDK 17 or newer and Android SDK platform 36 with build-tools 36.0.0.

1. **Install the prerequisites:** install a JDK 17+ and the Android SDK components for API 36.
2. **Clone the repository:**

   ```bash
   git clone git@github.com:TangoMan75/freeremote.git
   cd freeremote
   ```

3. **Point Gradle at the SDK:** set `ANDROID_HOME`, or create `local.properties` with:

   ```properties
   sdk.dir=/path/to/android-sdk
   ```

   `make local-properties` creates the file from `ANDROID_HOME` or
   `ANDROID_SDK_ROOT`, and the build, release, lint, test and install targets
   create it automatically when it is missing.

4. **Build the APK:**

   ```bash
   make build           # debug APK, copied to build/
   make release         # signed release APK, copied to build/ and verified
   ```

The same tasks are available through the Gradle wrapper:

```bash
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
./gradlew :app:lint
./gradlew :app:test
```

### 📦 Build outputs

- Release APK: `build/com.tangoman75.freeremote-release.apk`
- Debug APK: `build/com.tangoman75.freeremote.apk`
- Gradle release output: `app/build/outputs/apk/release/com.tangoman75.freeremote.apk`
- Package: `fr.tangoman.freeremote`
- Version: derived from the exact git tag (`v1.2.3` gives versionName `1.2.3` and versionCode `10203`); untagged local builds use `1.0.0` (versionCode `10000`)
- Min SDK: 24
- Target SDK: 36

The release APK is signed with the project-local development key
`freeremote-release.jks`; its credentials live in `keystore.properties`.
Replace that key before distributing a build.

🛠️ Usage
--------

1. **Prepare the network:** connect the phone and the TV/Freebox to the same Wi-Fi or LAN.
2. **Find devices:** keep the phone connected to Wi-Fi and launch the app. It opens on the **Devices** tab and checks remembered devices first. If at least one is online, no network discovery runs; otherwise the full scan for Freebox Player (24322) and Android TV (6466) starts automatically. When no Wi-Fi network is connected, the scan is skipped and a warning is shown; the check runs automatically as soon as Wi-Fi becomes available again.
3. **Connect an Android TV:** keep **Android TV** enabled, select the TV and enter the 6-character code shown on screen.
4. **Connect a Freebox Player:** keep **Freebox Player** enabled and select the **Freebox Player** entry; no code is needed.
5. **Connect a legacy Freebox:** select the Freebox entry and enter the remote code configured on the box.
6. **Authorize the TV guide:** the first Freebox OS guide load asks for access. Select **OK** on the Freebox front panel. The app token is kept, so the prompt does not return unless access is revoked.
7. **Use the guide:** tap a channel for its full detail view, use **Tune** to change channel without leaving the view, and press system back to return to the same row. Use **Favorite** to filter marked channels for the selected device.
8. **Launch apps and use the touchpad:** open the **Apps** tab for quick launches or a custom app link, and the **Touchpad** tab for pointer/D-pad input, text entry and zoom.

🖇️ Dependencies / Requirements
------------------------------

**FreeRemote** requires the following dependencies:

1. **JDK 17 or newer** for compilation and signing.
2. **Android SDK platform 36** and **build-tools 36.0.0**.
3. **Gradle 8.14.3** through the included wrapper, with Android Gradle Plugin 8.13.0.
4. **GNU Make** for the convenience targets, and **adb** for installing builds.
5. **JUnit 4.13.2** for unit tests, plus **AndroidX AppCompat 1.7.1** and **Material Components 1.12.0** at runtime.

🐞 Troubleshoot
---------------

1. **No device found:** confirm the phone and target share the same network and that the matching device type is enabled. Remembered devices are checked first; network discovery runs only when none are online.
2. **Freebox Player hidden by mDNS filtering:** the subnet probe should find it on UDP 24322. If not, check that the router does not isolate wireless clients.
3. **Android TV pairing fails after a certificate change:** the pinned certificate no longer matches. Use **Re-pair** to run the pairing flow again.
4. **Freebox OS guide asks for authorization repeatedly:** select **OK** on the box front panel, and check in Freebox OS that the app token was not revoked.
5. **Gradle cannot find the SDK:** set `ANDROID_HOME` or add `sdk.dir` to `local.properties`.
6. **Release build fails signature verification:** run `make check-keystore` to validate `freeremote-release.jks` and `keystore.properties`, then run `make release` again.

🧪 Testing Strategy
-------------------

1. **Unit tests:** run `make test` to exercise protocol encoding, status text and favourite-channel logic with JUnit.
2. **Static analysis:** run `make lint` for Android Lint.
3. **Build verification:** run `make build` for the debug APK and `make release` for the signed release APK. `make verify` checks the packaged release signature.
4. **Package inspection:** `aapt2 dump badging` confirms the package name, SDK levels and permissions.
5. **HID integration:** the client has been exercised against a local mock RUDP player (connection, registration, key reports, keep-alive and device removal) and against a physical Freebox Player V6 for registration and the `info` key.
6. **Discovery check:** the subnet probe scanned all 254 hosts on a `/24` network in 2.8 seconds, and a normal HID connection succeeded immediately afterward.

### 🧪 Validation status

- `make build`, `make lint`, `make test` and `make release` complete successfully; `apksigner verify` reports a valid v2 signature.
- The HID key table and report layout were checked against the Freebox SDK player key-code table and the `remotefreebox` HID/RUDP reference implementation.
- The mouse report follows Free's `foils_hid` example and has not been tested on physical Freebox hardware.
- Android TV pairing, text entry and the legacy Freebox HTTP remote have not been tested on physical hardware in the development environment.
- The Freebox OS authorization flow and EPG parsing were validated by compilation and code review, not against a live Freebox. The TV endpoints are undocumented but match the payloads used by the Kodi `pvr.freebox` add-on.
- The app was installed and launched on a physical Android phone, but the Devices, Touchpad and other screens were not navigated end-to-end against hardware in that environment.

🐛 Limitations
--------------

1. ⚠️ **No Android TV app list:** Remote v2 exposes app-link launch but not installed apps, so the Apps tab offers common shortcuts and a custom link field.
2. ⚠️ **No Android TV pointer input:** Remote v2 has no pointer or mouse API, so the touch panel maps to D-pad navigation.
3. ⚠️ **No Android TV EPG:** Remote v2 has no programme endpoint, so a plain Android TV shows a channel-only/empty guide.
4. ⚠️ **No legacy Freebox EPG:** the V5/Crystal HTTP remote API exposes channels but no programme guide, so the tab falls back to the channel list.
5. ⚠️ **No voice input.**
6. ⚠️ **No colour keys on Freebox Player:** the official HID key table does not define them.
7. ⚠️ **No Wear OS companion.**
8. ⚠️ **No automatic certificate renewal:** if the TV certificate changes, use **Re-pair**.

📝 Notes
--------

- The app has no ads, analytics, billing, Firebase, AdMob or Wear OS components, and requests no dangerous permissions.
- The Freebox remote code and Freebox OS app token are encrypted at rest; the local HTTP traffic to the Freebox is cleartext by design and the network security config permits cleartext only for `freebox.fr`.
- The HID client was written from the open-source `remotefreebox` / `remotefreebox-gui` clients, the Freebox SDK HID key-code table, and a captured conversation with a Freebox Player.
- Button icons are vector conversions of the `remotefreebox-gui` SVGs (BSD-2-Clause). The relative mouse report follows Free's `foils_hid`. See `THIRD_PARTY_NOTICES.md` for the full notices.
- French and Spanish translations live in `app/src/main/xliff/*.xliff`; a Gradle task generates the Android string resources at build time. Scanner log messages stay in English.
- The original design's AdMob/billing flow, Firebase stack, Play Services Ads/Billing/Wearable libraries, BouncyCastle provider, `libtelec_fbx.so` dependency, global cleartext HTTP, app-data backup and extra permissions have been removed.

🔄 Continuous Integration
-------------------------

GitHub Actions runs the build on every push and pull request:

1. **CI** (`.github/workflows/ci.yml`): runs `make lint` and `make test`, then builds the debug APK and uploads it as a workflow artifact.
2. **Release** (`.github/workflows/release.yml`): builds, signs and verifies the release APK. Pushing a `v*` tag also publishes it as a GitHub release.

The release workflow needs these repository secrets:

1. `ANDROID_KEYSTORE_BASE64`: the base64-encoded `freeremote-release.jks`.
2. `ANDROID_KEYSTORE_PASSWORD`: the keystore password.
3. `ANDROID_KEY_ALIAS`: the key alias (`freeremote`).
4. `ANDROID_KEY_PASSWORD`: the key password.

Generate the keystore value with `base64 -w0 freeremote-release.jks`, then publish a release with:

```bash
git tag v1.0.0
git push origin v1.0.0
```

The tag must be `vMAJOR.MINOR.PATCH` (minor and patch 0-99). The release workflow derives `versionName` and `versionCode` from it and stops if the tag does not parse.

🤝 Contributing
---------------

Thank you for your interest in contributing to **FreeRemote**.

Issues and pull requests are welcome. Please search the
[existing issues](https://github.com/TangoMan75/freeremote/issues) before
opening a new one, keep changes focused, and run `make test` and `make lint`
before submitting a pull request.

📜 License
----------

Copyrights (c) 2026 "Matthias Morin" <mat@tangoman.io>

![License](https://img.shields.io/badge/Licence-MIT-green.svg)
Distributed under the MIT license.

If you like **FreeRemote** please star, follow or tweet:

[![GitHub stars](https://img.shields.io/github/stars/TangoMan75/freeremote?style=social)](https://github.com/TangoMan75/freeremote/stargazers)
[![GitHub followers](https://img.shields.io/github/followers/TangoMan75?style=social)](https://github.com/TangoMan75)
[![Twitter](https://img.shields.io/twitter/url?style=social&url=https%3A%2F%2Fgithub.com%2FTangoMan75%2Ffreeremote)](https://twitter.com/intent/tweet?text=Wow:&url=https%3A%2F%2Fgithub.com%2FTangoMan75%2Ffreeremote)

🙏 Acknowledgements
-------------------

- **remotefreebox-gui:** reference client for the Freebox Player HID/RUDP protocol and source of the button SVGs.
- **remotefreebox:** Python HID/RUDP implementation used by the reference GUI.
- **pvr.freebox:** Kodi PVR client used as a reference for the undocumented Freebox TV/EPG endpoints.
- **Free SDK and `foils_hid`:** HID key-code tables, protocol documentation and the relative mouse report example.
- **THIRD_PARTY_NOTICES.md:** full BSD-2-Clause notices for the icon and mouse-report sources.

👋 Let's Build Your Next Project Together !
-------------------------------------------

Clean code. Clear communication.

From first sketch to final launch, I've got your back.

[![tangoman.io](https://img.shields.io/badge/✉️%20Get%20in%20touch%20now%20!-FD9400?style=for-the-badge)](https://tangoman.io)
