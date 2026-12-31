# TimeLens for Android

Native local activity tracking for Android 10+, with Today, Apps, History, Block and Settings. Version 5.0.0 uses build code 80728 for TimeLens. TimeJudge is the separate parent app. Tracking works offline. Optional backups use Google Drive or a private GitHub repository.

## Features

- Daily summaries, hourly activity, categories, goals and favorites.
- Search/filter/sort for apps and selected-day history. One total per app with expandable visits; range reports include a year and 500 days. No activity-calendar grid.
- Comfort allowances over a rolling 24 hours and Strict app/site rules, bulk app rules, optional PIN and custom blocking banners.
- Optional website observations through known address bars in supported browsers, including Chrome, Firefox, Edge, Brave, Samsung Internet, Vivaldi and DuckDuckGo.
- Light/dark toggle, original or grayscale app icons, compact cards, clock/duration choices and configurable dashboard modules.
- Native switches, full-row settings taps, clear search controls, numeric/URL keyboards, Search/Done actions and keyboard-aware layout.
- App-activity CSV/JSON export and supported JSON restore, exclusions, retention and local deletion controls.

## Shared limits and history recovery

The preview APK uses the separate package `com.veilafk.timelens.preview` and a development signature. It can coexist with the release and has its own data and permissions.

1. Grant Usage access, then open **Block → Apps**, enable the Accessibility service and turn on Blocking.
2. Open **Block → Apps → Add shared limit**. Choose 30m, 1h, 2h or 3h, or enter custom minutes. Leave **Whole phone**, 120 minutes and all days selected for a cumulative two-hour allowance that resets at local midnight. Tick exceptions that should stay available without spending the allowance. TimeLens, Home, calls, the keyboard and system recovery controls remain accessible.
3. For a separate allowance choose **App group** and select the apps that share it. For example, 80 minutes in one and 40 minutes in another exhaust a 120-minute group. Enable **Continue after phone limit** to keep a group available until its own minutes run out. New groups start with this enabled. Existing groups keep their previous behavior until you opt in. Two hours in Music spend two hours of both the phone and Music budgets, leaving one hour for a three-hour Music group. A shorter exhausted group still blocks any apps shared with Music. A phone exception may still have its own rule.
4. Times use local 24-hour time. A single window must end later on the same day, with 24:00 meaning midnight. Phone limits measure unlocked screen time within that window. Group limits measure foreground app use within it, including earlier use that day. For music or video, turn on **Background playback** in the group editor and grant TimeLens notification access. Supported local Android media sessions spend group minutes even with the display off. Overlapping playback and foreground time count once. TimeLens asks the player to pause or stop at the limit. Some players, remote playback and web embeds may ignore commands or report playback under a browser package. Keep Usage access and blocking enabled. Outside the window the rule is inactive. Changing analytics exclusions or clearing history does not reset an allowance.
5. Normal offers five-minute breaks, subject to any configured blocking PIN. Medium requires a PIN. Strict has no break. Use the blocking PIN to protect edits. Android permissions and service availability still control enforcement.

In **History**, choose 7 days, 30 days or 1 year ending on the selected day. Use the calendar icon beside the presets to select Start and End, then Apply. Both dates count. Select the same date twice for a single day. Comparisons use the preceding equal number of days. Tap history is optional under **Settings → Data → Storage & backup**. It records the time and app of reported Accessibility clicks. In Block → Settings → Banking & payments, choose Manage protected apps to add a bank. Protected apps skip block screens, family breaks, timer overlays, tap counts and keyboard estimates. Usage and phone time still count. If a bank rejects enabled accessibility services, turn off TimeLens in Android accessibility settings. Re-enable it afterward to restore blocking. TimeJudge uses no accessibility service or overlay. Android can omit or combine events. Button labels and typed text are never collected.

For reinstall recovery, choose **Settings → Data → Storage & backup → Choose backup folder**. Use a private folder that persists outside the app. Backups are unencrypted and a cloud folder may sync. Android schedules copies roughly every six hours and may defer them. Use **Back up now** and check the timestamp before removal. This installation rotates its two latest files. Stopping backups or clearing history leaves external files in place.

After reinstall, use **Restore history** with the newest TimeLens-history file and reselect a folder for future backups. Sessions, tap times, observed domains, blocks and focus sessions restore within retention (default 500 full days plus today). The snapshot does not include rules, PINs, credentials or permissions. Re-enable permissions separately. Data since the last successful save may be missing.

## Google Drive and Excel

**Settings → Data → Online backup → Google Drive** uses the Google account consent screen. This feature requires a registered Android OAuth client. [Registration and verification](DRIVE.md) lists the preview fingerprint and setup. Google Drive keeps a single current `TimeLens-history.gz` plus `TimeLens-YYYY-MM-DD.xlsx` for each completed day, starting with yesterday. Use the same account on phones and tablets. Choose a device name such as User1 or User2 before connecting. Each gets its own Drive folder with a short identifier, a rolling history backup and monthly folders with one date folder per completed day. Rename the device in Online backup. Existing reports remain intact and older flat files are left alone. Leave these files private. TimeLens refuses to update shared or ambiguous files. After a reinstall, reconnect and choose **Restore from Drive** before automatic uploads resume. Disconnect stops sync but leaves files in Drive. You can separately revoke app access from your Google account.

For local Excel files without Google sign-in, use **Settings → Data → Daily reports → XLSX → Choose folder → Save automatically**. Select **Save yesterday’s report now** to verify access. Local reports and Google Drive are independent destinations. The local backup folder under Storage & backup still retains two rotating snapshots.

Under **Storage & backup**, enable **Keyboard & idle estimates** and optionally **Tap history**. The Accessibility service must be running. Keyboard time estimates how long a software keyboard window was visible, sampled around every ten seconds. Hardware keyboards and short appearances can be missed. No keystrokes, message text or screen contents are recorded by these features. Idle means at least 60 seconds without a reported click, scroll or app change. Video, reading and typing may look idle. No idle time is deducted from budgets. The eight workbook sheets use seconds, local times with offsets and overlapping observation intervals. Missing signals are unknown. The workbook can be edited and is not tamper-proof evidence.

## Protection scope

A reached budget remains exhausted for its window even if later usage measurements shrink. Android Usage access is independent of analytics pauses. **Settings → Security → Blocking protection** shows Usage access, Accessibility, PIN and management status. On a fully managed device where TimeLens is already the authorized device owner, Android 11+ offers a reversible policy requiring automatic time and time zone. Ordinary app installation cannot grant that role. Profile-owner controls are limited to their profile. Losing permissions, clearing app data, app removal or an interrupted service can leave gaps. Keep administrator recovery available.

## App lock and daily reports

- **Settings → Security → App lock** protects the entire app with a separate 4–12 digit PIN on launch and return. Keep your PIN safe. Set up one-time recovery with your current PIN, an email address and a unique passphrase. This works locally without sending email. Clearing app data removes local history.
- **Settings → Data → Daily reports** lets you choose Excel, HTML or JSON and grant access to a folder. Turn on **Save automatically** to start with today. Android schedules a save after the local day ends and catches up on retained days when it can. Use **Save yesterday’s report now** for an immediate copy.
- Reports show recorded app and website sessions, hourly activity, blocks and completed focus sessions. Website time overlaps app time. Tracking gaps and disabled permissions can leave totals incomplete. The JSON restore flow restores app sessions only.
- Pick a private folder. Reports stay readable outside the app and survive removal of the app or local history. A cloud storage provider may sync them. Disconnect the folder to stop scheduled saves and release access.

## Permissions and online backup

Under Settings → Permissions, choose Tracking & privacy for exclusions or All permissions for usage access, Accessibility, notifications, media, phone roles, location, alarms and device administration. Background activity shows whether Android restricts the app. Battery optimization separately shows its Doze exemption. Choose a report folder under Data → Daily reports. Use Block → Settings for blocking, website tracking, the side timer and the blocking banner. Sharing uses the Android share sheet.

Settings → Data → Online backup is off by default. Connect your own private GitHub repository using a fine-grained token limited to that repository with Contents read/write. The app checks repository privacy before uploading and stores the token encrypted using Android Keystore. Automatic uploads begin with today after the day ends. Back up yesterday now performs an immediate upload.

Backups contain daily app and website usage reports, not rules, preferences or PINs. JSON restore imports app activity only. Reports are readable by repository collaborators. Disconnecting removes the local token and stops new uploads. Uploaded reports and Git history remain in the repository.

## Install

Use the signed APK from the [Android downloads page](https://timelens.venusapp.in/#downloads). The signed AAB is for Play Console upload and is not directly installable. Usage access enables app reports and Comfort measurement. Blocking additionally needs the optional Accessibility service after its disclosure; sideloaded APKs may require Android App info → Allow restricted settings. Website address-bar access is a separate opt-in in Block → Settings.

Website time overlaps browser app time. Hidden bars, unsupported versions and OEM restrictions can leave gaps; private tabs can be observed if their browser exposes an address bar. The app reads known address controls, not passwords, page contents, URL paths or queries. Optional click times and keyboard visibility estimates are described above. Android does not pair with the PC app.

Standard personal-phone removal protection adds an administrator confirmation step. Android-enforced uninstall blocking requires an independently provisioned, authorized device/profile owner. The app does not enroll a phone automatically.

## Build and verify

Use JDK 17+, SDK platform 36 and Build Tools 35.0.0. From this directory:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintRelease :app:assembleRelease :parent:assembleRelease :play:bundleRelease :play:lintRelease
```

Set the untracked signing.properties fields storeFile, storePassword, keyAlias and keyPassword for a signed release. Keep the keystore and credentials outside Git. APKs are optimized and non-debuggable; the AAB is signed with the same identity. Without local signing, CI builds unsigned validation artifacts and does not publish them as installable releases.

Use the Android_Emulator AVD in a temporary read-only session for :app:connectedDebugAndroidTest. These tests modify the debug installation’s data and permissions. App-activity exports are not complete backups of every preference, rule, website observation or PIN. Build 80728 uses the production package `com.veilafk.timelens` and the local TimeLens release key. Some older builds use another certificate. Keep that installation until its data has been backed up and verified. See [signing identities](DRIVE.md). The older `in.venusapp.timelens` package installs separately. To transfer app activity, use Save JSON in the old app and Restore Android JSON export in the new app. Keep the old app until you verify the import. Future in-place updates require the same package ID and signing key.

## Device Owner

See the [setup and removal guide](../docs/Device-Owner.md) before using the PIN-protected PC helper. Use monitor mode on existing phones with accounts.

## Live limits without Accessibility

In Block → Apps, save a phone or app group allowance. Allow Usage access and notifications. Tap Start live in Shared time limits or on the Daily dashboard. No widget is required. TimeLens checks usage about every ten seconds while the screen is on and sends configured warnings and a limit-reached notification. Android can delay checks.

On ordinary phones this mode only monitors. Android Digital Wellbeing app timers can enforce individual limits separately. They do not sync with TimeLens. Web filtering still requires Accessibility.

If TimeLens is already the Android device owner, choose Managed apps and explicitly select apps to suspend under the saved phone and group allowances. Suspension hides those apps' notifications. Exclude banking, emergency and medical apps. Protected packages stay available. Stop live releases suspensions and ends monitoring. Start live also starts the saved selection again. Suspending a package is not a full device lock. A killed service can delay release until the next background check. Open TimeLens and clear Managed apps to request release immediately. Do not force-stop the app while suspension is active.

## Daily dashboard

Allow Usage access in TimeLens. In Block → Apps, add a whole-phone allowance. Open Settings → Preview home screen widgets → Daily dashboard → + Add and confirm placement. Tap Start live on the widget. The countdown ticks every second. App totals and exceptions refresh about every 15 seconds while the screen is on. Tap Next to see more apps, or tap the clock to refresh. Stop live returns to periodic snapshots. With no active allowance, the widget shows today’s screen time.

The dashboard works without Accessibility. Monitor only means the phone can go past the limit. To enforce limits, turn on Blocking and the TimeLens Accessibility service. The separate floating timer is off by default, including after this update. Turn it on in Block → Settings if needed. Some banks reject any enabled accessibility service, even with the timer hidden.

The live dashboard runs with a foreground notification. App Lock hides usage unless you enable Dashboard with App Lock in the widget previews. Anyone who can see the home screen can then see the app names and times.

### Phone time, calls and home widgets

In Block → Settings, turn on blocking, allow Usage access and enable the accessibility service. Add a shared phone limit and choose the daily window, weekdays and exceptions. The right edge tab displays the active allowance with the least time left. Enable the optional tab in Block → Settings → Floating timer. The time-left widget and tab display seconds. Home, Settings and TimeLens spend phone minutes. Locking the device, switching off the screen or using an exception pauses the timer. The tab switches to the applicable group balance when the phone allowance expires. In the limit editor, choose one or more warning times and optionally enable vibration. Allow Android notifications and check the channel settings for vibration. The tab stays open until tapped or dismissed. Other widgets update periodically.

Choose Block → Apps → Call limit → Set limit to configure a separate daily allowance for connected telephone calls. Add full numbers with country codes. With Link phone limit enabled, either exhausted allowance restricts other calls. Allowed numbers are exempt from both checks and spend no call time. The app compares the number presented by Android, so contact renames have no effect. Caller ID can be withheld or spoofed. Emergency calls and identified emergency callbacks are exempt.

Keep your current Android dialer by selecting TimeLens for caller ID and spam screening and outgoing call redirection in Settings → Permissions → All permissions. Tap Choose for each role and confirm the Android dialog. If the dialog is unavailable, check Android’s Default apps list. These Android roles can replace other filters. Allow call history for the daily minute limit and Contacts to include known incoming callers. Completed calls are attributed to the local date they started. This mode blocks new calls only. Missing caller ID, restricted permissions, unsupported devices, filtering timeouts, and missing or deleted log entries can affect enforcement. To end eligible connected calls at the cap, select TimeLens as the default Phone app. Its call timer continues with the display off. Internet calling apps are outside this scope.

Enable Settings → Data → Daily reports → Include calls to include masked call rows in new Excel, JSON and HTML reports, including connected cloud reports. Full numbers are excluded. Report files are readable by anyone with access to the destination. Prior reports are not rewritten.

Long-press empty space on the home screen to add a widget. On Fast Home select the same widget again to remove it. Other launchers use the Android widget picker.

## Store distribution

Only sign the output of **:play:bundleRelease** for Play. TimeLens Personal uses com.veilafk.timelens.personal and cannot update the full direct APK. Its source set includes only a local activity report and shared launcher resources. No network, family monitoring, location, accessibility, call log, admin, advertising or third-party analytics services are included. The separate application ID requires its own Play listing and matching upload key registration. Review the final merged manifest, usage-access disclosure, store listing, audience, content rating, Data safety and public policy URL with each submission. Run Play pre-launch tests. Store acceptance is determined by Google.

## Local outputs and Android testing

From the android folder, run `.\gradlew.bat :app:assembleRelease :parent:assembleRelease`. Android Gradle builds stage APKs in the repository root’s release folder. Both apps read the same optional signing.properties file, with a relative storeFile resolved from android/app. An unsigned validation file has an -unsigned suffix and does not replace the last signed APK. The separate Personal Play bundle remains in play/build/outputs/bundle/release.

For this workstation, use Android_Emulator, backed by TimeLensFast.avd. Launch a disposable session with `emulator -avd Android_Emulator -read-only -no-snapshot -gpu host`. Use the SDK emulator executable if it is outside PATH. Choose the serial from adb devices, then use `adb -s SERIAL install -r ..\release\TimeLens-Android.apk` or the corresponding TimeJudge.apk. Close the temporary instance when done. Do not wipe the AVD.
