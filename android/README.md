# TimeLens for Android

Native local activity tracking for Android 10+, with Today, Apps, History, Block and Settings. Version 1.0.0 uses build code 80711. Tracking works offline. Optional online backups use your own private GitHub repository.

## Features

- Daily summaries, hourly activity, categories, goals and favorites.
- Search/filter/sort for apps and selected-day history. One total per app with expandable visits; range reports include a year. No activity-calendar grid.
- Comfort allowances over a rolling 24 hours and Strict app/site rules, bulk app rules, optional PIN and custom blocking banners.
- Optional website observations through known address bars in supported browsers, including Chrome, Firefox, Edge, Brave, Samsung Internet, Vivaldi and DuckDuckGo.
- Light/dark toggle, original or grayscale app icons, compact cards, clock/duration choices and configurable dashboard modules.
- Native switches, full-row settings taps, clear search controls, numeric/URL keyboards, Search/Done actions and keyboard-aware layout.
- App-activity CSV/JSON export and supported JSON restore, exclusions, retention and local deletion controls.

## App lock and daily reports

- **Settings → App lock** protects the entire app with a separate 4–12 digit PIN on launch and return. Keep your PIN safe. There is no PIN recovery. Clearing app data removes local history.
- **Settings → Daily reports** lets you choose HTML or JSON and grant access to a folder. Turn on **Save automatically** to start with today. Android schedules a save after the local day ends and catches up on retained days when it can. Use **Save yesterday’s report now** for an immediate copy.
- Reports show recorded app and website sessions, hourly activity, blocks and completed focus sessions. Website time overlaps app time. Tracking gaps and disabled permissions can leave totals incomplete. The JSON restore flow restores app sessions only.
- Pick a private folder. Reports stay readable outside the app and survive removal of the app or local history. A cloud storage provider may sync them. Disconnect the folder to stop scheduled saves and release access.

## Permissions and online backup

Settings → Permissions contains usage access, Accessibility, website tracking consent, notifications, battery settings, focus alarms and links to report-folder and removal-protection access. Sharing uses the Android share sheet.

Settings → Online backup is off by default. Connect your own private GitHub repository using a fine-grained token limited to that repository with Contents read/write. The app checks repository privacy before uploading and stores the token encrypted using Android Keystore. Automatic uploads begin with today after the day ends. Back up yesterday now performs an immediate upload.

Backups contain daily app and website usage reports, not rules, preferences or PINs. JSON restore imports app activity only. Reports are readable by repository collaborators. Disconnecting removes the local token and stops new uploads. Uploaded reports and Git history remain in the repository.

## Install

Use the signed APK from the [Android 1.0.0 release](https://github.com/YumiNoona/TimeLens/releases/tag/v1.0.0). The signed AAB is for Play Console upload and is not directly installable. Usage access enables app reports and Comfort measurement. Blocking additionally needs the optional Accessibility service after its disclosure; sideloaded APKs may require Android App info → Allow restricted settings. Website address-bar access is a separate opt-in in Block → Web.

Website time overlaps browser app time. Hidden bars, unsupported versions and OEM restrictions can leave gaps; private tabs can be observed if their browser exposes an address bar. The app reads known address controls, not passwords, page contents, URL paths or queries. Android does not collect global input counts or offer Windows media detail, and it does not pair/sync with the PC app.

Standard personal-phone removal protection adds an administrator confirmation step. Android-enforced uninstall blocking requires an independently provisioned, authorized device/profile owner. The app does not enroll a phone automatically.

## Build and verify

Use JDK 17+, SDK platform 36 and Build Tools 35.0.0. From this directory:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintRelease :app:assembleRelease :app:bundleRelease
```

Set the untracked signing.properties fields storeFile, storePassword, keyAlias and keyPassword for a signed release. Keep the keystore and credentials outside Git. APKs are optimized and non-debuggable; the AAB is signed with the same identity. Without local signing, CI builds unsigned validation artifacts and does not publish them as installable releases.

Run :app:connectedDebugAndroidTest only on a dedicated test emulator: tests modify their test installation's data and permissions. App-activity exports are not complete backups of every preference, rule, website observation or PIN. The fresh 1.0.0 release uses package `com.veilafk.timelens` and retains the signing key from 2.x. Its increasing build code updates 2.x in place. The older `in.venusapp.timelens` package installs separately. To transfer app activity, use Save JSON in the old app and Restore Android JSON export in the new app. Keep the old app until you verify the import. Future in-place updates require the same package ID and signing key.
