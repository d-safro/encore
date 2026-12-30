# Encore (phone and Wear OS): notes for coding agents

This repo is the Android shell around encore_core (d-safro/encore-core), where nearly everything lives: screens,
player, server client. Here: `lib/phone/` (EncoreHost hooks: Android installer, download notification, home-screen
widget; USB link; watch sign-in), `android/app/src/main/kotlin` (audio-device channel, widget, keep-alive service),
`android/wear` (Encore Baton, the Wear OS app, Kotlin), `android/wearlink` (shared Data Layer code),
`tools/encore-usb.sh`, `tools/release/upload.sh`. Read README.md.

## Hard rules
- **Release signing:** release builds use the key named by `ENCORE_KEY_PROPERTIES` (or `android/key.properties`).
  Never read, print, copy or commit `key.properties` or the keystore. A build signed with another key can't update
  the installed app.
- `version:` in `pubspec.yaml` and `encoreVersion` in `lib/version.dart` change together (`test/split_test.dart`).
- `encore_core` comes from git at a tag (`ref:` in `pubspec.yaml`). Local development uses a git-ignored
  `pubspec_overrides.yaml`; remove it and `flutter pub get` before committing so `pubspec.lock` records the tag.
- Never push old pre-2026-11-22 branches; never rewrite `main`.

## Checks
```bash
flutter pub get && flutter analyze && flutter test
flutter build apk --debug
cd android && ./gradlew :wear:assembleDebug :wearlink:test :wear:testDebugUnitTest   # rewrites wear screenshots
```

## Release
`flutter build apk --release --split-per-abi` (+ a universal `flutter build apk --release`) and
`./gradlew :wear:assembleRelease`, files named `encore-<v>-<abi>.apk`, `encore-<v>-universal.apk`,
`encore-baton-<v>-wear.apk`, attached with `tools/release/upload.sh v<v> dist/*` (draft; keeps SHA256SUMS.txt whole).

## Writing
Plain language; "Tap". Commit as `d-safro <330074961+d-safro@users.noreply.github.com>`.
