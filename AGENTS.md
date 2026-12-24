# Agent Instructions

## Project identity
- Application ID: `org.nextcloudhub.app`
- Display name: `Nextcloud Hub`
- Distribution: self-signed APK; any HTTPS Nextcloud server may be configured at runtime.

## Strict agnostic project law
- No vendor-specific hostnames, private identity strings, personal paths, or environment-specific secrets in source code, resources, strings, defaults, comments, documentation, or tests.
- Use generic documentation placeholders such as `https://cloud.example.com`.
- Author copyright belongs in `LICENSE` and Git commit metadata only.
- Never commit `keystore/`, `keystore.properties`, or `local.properties`.

## Architecture
- `LauncherActivity`: resolves the configured URL (or an explicit shortcut URL) and delegates to ABH `TwaLauncher` with Custom Tab fallback.
- `SetupActivity`: Material 3 setup and reconfiguration UI, server validation, diagnostics, DAVx5 integration, prerequisites guide.
- `HubSettings`: `SharedPreferences`-backed configuration and module path resolution.
- `ServerVerifier`: `/status.php` checks, `/.well-known/assetlinks.json` comparison, runtime signing certificate SHA-256 fingerprint.
- `Shortcuts`: dynamic app shortcuts via `ShortcutManagerCompat`.
- `NotificationDelegationService`: ABH `DelegationService` subclass for browser notification delegation.

## Build & verification
- Toolchain is user-space only: JDK 21 and Android SDK 36 under `$(HOME)/.local/share`.
- `make build` runs unit tests and produces `app/build/outputs/apk/release/app-release.apk`.
- `make verify` runs `apksigner` and `keytool` checks.
- Keep pure logic in testable Kotlin functions with no Android framework dependency; JVM unit tests must pass offline.
