# Building UDM

## Requirements

- JDK 17
- Android SDK Platform 36 (the project requests Android 16 QPR2 APIs)
- Android SDK Build-Tools 36.0.0 or a compatible 36.x release
- Gradle Wrapper included in this repository

## Debug APK

The GitHub Actions workflow at `.github/workflows/android-apk.yml` builds and verifies the debug APK on pushes to `main`.

The project currently uses a custom `debugConfig` signing configuration that expects `debug.keystore` at the repository root. CI creates a temporary Android debug keystore for each run; it is not committed to source control.

After a successful run, download the `UDM-debug-APK` artifact from the workflow run.

## Release signing

The release build expects a private upload keystore and the `KEYSTORE_PATH`, `STORE_PASSWORD`, and `KEY_PASSWORD` environment variables. Do not commit keystores or signing passwords. A release APK signed with a different key cannot update an installation signed with the original key.
