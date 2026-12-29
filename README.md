# Nextcloud Hub (Android)

A generic, server-agnostic Android Trusted Web Activity (TWA) companion for self-hosted Nextcloud instances. Configure **any** HTTPS Nextcloud server on first launch, pick a default module, and get a frameless app experience plus native notification delegation, dynamic shortcuts, on-device asset-links diagnostics, and DAVx5 integration.

Application ID: `org.nextcloudhub.app`
License: **AGPL-3.0-only**

## Installation

Signed release APKs are published on [GitHub Releases](https://github.com/kpihx-labs/nextcloud-hub-android/releases) with a `SHA256SUMS` checksum file. Verify the download with `sha256sum -c SHA256SUMS` before installing.

- **Obtainium**: add the source `https://github.com/kpihx-labs/nextcloud-hub-android` (GitHub Releases), select the `Nextcloud Hub` app, and enable automatic updates. Obtainium tracks the signed `nextcloud-hub-v*.apk` asset on each release.
- **IzzyOnDroid**: install from the [IzzyOnDroid F-Droid repository](https://apt.izzysoft.de/fdroid/index/apk/org.nextcloudhub.app) once inclusion is published (see the inclusion request in `IzzyOnDroid/repo`).
- **F-Droid**: inclusion is prepared in `docs/fdroid-org.nextcloudhub.app.yml` for submission to [fdroiddata](https://gitlab.com/fdroid/fdroiddata); until included, use GitHub Releases or Obtainium.
- **Manual**: download `nextcloud-hub-v2.2.0.apk` from the [v2.2.0 release](https://github.com/kpihx-labs/nextcloud-hub-android/releases/tag/v2.2.0) and install it on Android 8.0 (API 26) or newer.

All runtime dependencies are free and open source (AndroidX, Material Components, Android Browser Helper, OkHttp, Kotlinx). There are **no Google Play Services or Firebase dependencies**; no tracking, telemetry, or hardcoded server addresses.

## Features

- **Material 3 setup wizard & settings** - adaptive light/dark theme, live `/status.php` validation (HTTPS + `versionString`), default start module selection (Dashboard, Mail, Calendar, Files, Talk, Notes, or custom path).
- **Live prerequisites & server diagnostics**
  - Computes this APK's SHA-256 signing certificate fingerprint at runtime.
  - Generates the exact `/.well-known/assetlinks.json` snippet with one-tap Copy and live Verify (green **Verified TWA** vs amber **Custom Tab fallback**).
  - Shows `POST_NOTIFICATIONS` and Doze/battery-optimization whitelist status with one-tap action buttons.
  - Expandable WebPush & Mail server prerequisites guide.
- **Native DAVx5 integration** - detects `at.bitfire.davdroid`, launches `davx5://<host>/remote.php/dav` with graceful fallback, or shows an install guide with an F-Droid link.
- **TWA launcher with notification delegation** - powered by `androidbrowserhelper` (`TwaLauncher`, `DelegationService`, `NotificationPermissionRequestActivity`).
- **Dynamic shortcuts** - long-press the app icon for Dashboard, Mail, Calendar, Files, and Settings. Settings always reopens the configuration screen; `nextcloudhub://settings` also opens it directly.
- **Instant push notifications (v2.1)** - auto-discovers `notify_push` from the OCS capabilities endpoint and keeps a silent `dataSync` foreground WebSocket connection for sub-second native alerts, with exponential-backoff reconnect, immediate network-restore reconnect and a 15-minute WorkManager safety net. Servers without `notify_push` gracefully fall back to periodic polling.
- **Permanent WebView session (v2.1)** - cookies are explicitly enabled and flushed across lifecycle transitions, and the Nextcloud "Remember me" checkbox is auto-checked on login pages so a single sign-in survives app restarts. `singleTask` launch mode reuses the existing Hub WebView when opening notifications.

## Requirements

No root access is needed; the toolchain lives entirely in user space.

- JDK 21 (set `JAVA_HOME`, default `~/.local/share/jdk/jdk-21`)
- Android SDK with `platforms;android-36`, `build-tools;36.0.0`, and `platform-tools` (set `ANDROID_HOME`, default `~/.local/share/android-sdk`)

Example user-space installation:

```bash
mkdir -p ~/.local/share/jdk ~/.local/share/android-sdk/cmdline-tools ~/.local/share/gradle
curl -fsSL -o /tmp/jdk.tar.gz \
  "https://corretto.aws/downloads/latest/amazon-corretto-21-x64-linux-jdk.tar.gz"
tar -xzf /tmp/jdk.tar.gz -C ~/.local/share/jdk
mv ~/.local/share/jdk/amazon-corretto-21* ~/.local/share/jdk/jdk-21

curl -fsSL -o /tmp/cmdline-tools.zip \
  "https://dl.google.com/android/repository/commandlinetools-linux-13114758_latest.zip"
unzip -q /tmp/cmdline-tools.zip -d ~/.local/share/android-sdk/cmdline-tools
mv ~/.local/share/android-sdk/cmdline-tools/cmdline-tools \
   ~/.local/share/android-sdk/cmdline-tools/latest

export JAVA_HOME=~/.local/share/jdk/jdk-21
export ANDROID_HOME=~/.local/share/android-sdk
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
yes | sdkmanager --licenses
sdkmanager "platforms;android-36" "build-tools;36.0.0" "platform-tools"
```

## Generating your own release keystore

Every user signs their own build. The keystore is created locally and is **never committed**:

```bash
make keystore
```

This generates `keystore/release.jks` (PKCS12, RSA 4096, SHA256withRSA) with randomly generated passwords stored in `keystore.properties` (both gitignored) and prints the SHA-256 fingerprint.

Equivalent manual command:

```bash
mkdir -p keystore
keytool -genkeypair -v -storetype PKCS12 \
  -keystore keystore/release.jks \
  -alias nextcloudhub \
  -keyalg RSA -keysize 4096 -sigalg SHA256withRSA \
  -validity 10000 \
  -dname "CN=Nextcloud Hub, OU=Mobile, O=Nextcloud Hub, L=Unknown, ST=Unknown, C=US"
keytool -list -v -keystore keystore/release.jks -alias nextcloudhub
```

Put the resulting credentials in `keystore.properties`:

```properties
storeFile=keystore/release.jks
storePassword=<your store password>
keyAlias=nextcloudhub
keyPassword=<your key password>
```

> Keep `keystore/release.jks` safe. Losing it means you cannot publish updates signed with the same certificate, and existing TWA asset links will no longer match.

## Build, test, verify

```bash
make env                # check toolchain
make test               # Gradle JVM unit tests
make assemble-release   # signed release APK
make build              # tests + signed release APK
make verify             # apksigner + keytool checks
make fingerprint        # print SHA-256 certificate fingerprint
```

Output: `app/build/outputs/apk/release/app-release.apk`.

## Publishing `/.well-known/assetlinks.json`

For frameless TWA instead of Custom Tab fallback, serve the generated snippet at:

```
https://cloud.example.com/.well-known/assetlinks.json
```

```json
[
  {
    "relation": ["delegate_permission/common.handle_all_urls"],
    "target": {
      "namespace": "android_app",
      "package_name": "org.nextcloudhub.app",
      "sha256_cert_fingerprints": [
        "<YOUR_SHA256_FINGERPRINT>"
      ]
    }
  }
]
```

Substitute `<YOUR_SHA256_FINGERPRINT>` with the colon-separated uppercase SHA-256 printed by `make fingerprint` or shown in the app's diagnostics card. The endpoint must be publicly reachable over HTTPS with `Content-Type: application/json` and **no redirect**. The setup screen's **Verify** button performs this exact check against your server.

## Server WebPush & Mail prerequisites

The expandable guide in the app covers these server-side settings:

- `webpush_enabled`: enables the Nextcloud push notification backend.
- `webpush_browsers_enabled`: enables WebPush for browser/service-worker clients (required for TWA notification delegation).
- **Service-worker background patch**: ensure the Nextcloud service worker handling `push` and `notificationclick` is served with correct scope over HTTPS, is not stripped by CSP, and is not aggressively cached by the reverse proxy.
- `mail_notifier`: enable the Mail app notifier so new messages produce push notifications.

Example system config keys (adjust to your Nextcloud version):

```bash
occ config:system:set webpush_enabled --value=true --type=boolean
occ config:system:set webpush_browsers_enabled --value=true --type=boolean
occ config:app:set mail mail_notifier --value=true
```

## Calendar & contacts with DAVx5

Install [DAVx5](https://f-droid.org/packages/at.bitfire.davdroid/) from F-Droid, then use **Configure Calendar & Contacts in DAVx5** in the app. The CalDAV/CardDAV endpoint is:

```
https://cloud.example.com/remote.php/dav
```

When DAVx5 is installed, the app launches `davx5://cloud.example.com/remote.php/dav`; if that deep link is unavailable, it opens DAVx5 and copies the endpoint URL to the clipboard.

## Shortcuts & deep link

Long-press the launcher icon for **Dashboard**, **Mail**, **Calendar**, **Files**, and **Settings**. Settings always opens `SetupActivity` so the server URL and start module can be changed at any time. You can also open `nextcloudhub://settings` directly.

## License

Licensed under **AGPL-3.0-only** (GNU Affero General Public License, version 3 only). See [LICENSE](LICENSE) for the full license text and [CONTRACT.md](CONTRACT.md) for the interface contract.

Source code, issue tracker, and signed releases: <https://github.com/kpihx-labs/nextcloud-hub-android> (mirror: <https://gitlab.com/kpihx-labs/nextcloud-hub-android>).
