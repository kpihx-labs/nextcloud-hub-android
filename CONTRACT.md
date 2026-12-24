# Interface Contract

Version: 1.0.0

## 1. Application identity
| Field | Value |
| --- | --- |
| Application ID / package | `org.nextcloudhub.app` |
| Display name | `Nextcloud Hub` |
| Minimum SDK | Android 8.0 (API 26) |
| Target SDK | Android 15 (API 35) |
| Compile SDK | Android 16 (API 36) |
| Deep link | `nextcloudhub://settings` |
| Settings action | `org.nextcloudhub.app.action.SETTINGS` |
| Shortcut extra | `org.nextcloudhub.app.extra.START_URL` |

No fixed server host is embedded in the application. All origins are supplied by the user at runtime.

## 2. Server URL contract
- Only `https` origins are accepted. Plain `http` is rejected.
- A host is optional-port (`<host>[:<port>]`), no userinfo, no query, no fragment.
- Live validation performs `GET <origin>/status.php` and requires a JSON response containing a non-empty `versionString` field.
- Default start module paths relative to the origin:

| Module | Path |
| --- | --- |
| Dashboard | `/apps/dashboard/` |
| Mail | `/apps/mail/` |
| Calendar | `/apps/calendar/` |
| Files | `/apps/files/` |
| Talk | `/apps/spreed/` |
| Notes | `/apps/notes/` |
| Custom | user-supplied absolute path beginning with `/` |

## 3. Trusted Web Activity contract
- Launch uses `com.google.androidbrowserhelper.trusted.TwaLauncher` with the configured start URL.
- Frameless TWA is achieved when the origin publishes `https://<host>/.well-known/assetlinks.json` containing a statement with:
  - `relation`: `["delegate_permission/common.handle_all_urls"]`
  - `target.namespace`: `"android_app"`
  - `target.package_name`: `"org.nextcloudhub.app"`
  - `target.sha256_cert_fingerprints`: colon-separated uppercase SHA-256 hex of the APK signing certificate.
- When verification fails, `TwaLauncher` falls back to a Custom Tab. The diagnostics card reports `Verified TWA` (green) or `Custom Tab fallback` (amber).
- Notification delegation is provided by `NotificationDelegationService` (ABH `DelegationService`) and `NotificationPermissionRequestActivity`.
- The app requests `POST_NOTIFICATIONS` on Android 13+ and exposes battery-optimization whitelist status and a settings shortcut.

## 4. Dynamic shortcuts contract
Long-press launcher icon yields: Dashboard, Mail, Calendar, Files, Settings.
- Module shortcuts start `LauncherActivity` with `org.nextcloudhub.app.extra.START_URL` set to `<origin><module path>`.
- Settings shortcut always starts `SetupActivity` so the server and module can be reconfigured at any time.

## 5. DAVx5 integration contract
- Detected package: `at.bitfire.davdroid`.
- Deep link attempted when installed: `davx5://<host>/remote.php/dav`.
- Fallback: launch DAVx5 main activity and copy `https://<host>/remote.php/dav` to the clipboard.
- When absent: step-by-step setup guide plus `https://f-droid.org/packages/at.bitfire.davdroid/`.

## 6. Signing contract
- Release signing material is generated locally (`make keystore`) and stored in gitignored `keystore/release.jks` + `keystore.properties`.
- Keystore type: PKCS12, RSA 4096, SHA256withRSA.
- APK is verified with `apksigner verify --verbose --print-certs`.
- The runtime fingerprint shown in-app must equal `keytool -list -v` SHA-256 output for the release keystore.

## 7. License
Business Source License 1.1 with a maximum four-year change period, converting to `AGPL-3.0-only`. See `LICENSE`.
