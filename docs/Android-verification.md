# TimeLens and TimeJudge verification

## 4.2.3 release checks

- Android debug lint returned no issues in both apps. Core stays pinned for Android SDK 36 compatibility. The Drive folder identity and staged preference writes have narrow, documented exceptions. The follow-up cleanup compiled debug and release Kotlin for TimeLens, TimeJudge and TimeLens Personal without warnings.
- The final Gradle build passed both release APK tasks, the Play bundle task and 54 local tests. The debug emulator checks reported OK for 56 TimeLens cases with PlatformIntegrationTest excluded and the managed-owner option off, and 7 TimeJudge cases.
- Both production packages and certificates were verified against 4.2.2. Testing on the signed TimeLens build covered linking a disposable profile, a completed status command, cancelling a queued command without connectivity, observing the offline state, receiving one reconnect message, removing the profile and observing the phone stop sharing. No real family profile was changed.
- All 14 Worker tests and 19 project JavaScript tests passed. Real calls, payments, GPS journeys and Google Drive account access remain outside this run.

The public Android and parent download routes returned the signed 4.2.3 APKs. Their SHA-256 digests matched the release checksums. On the saved emulator, All permissions showed both “Allowed by Android” and “Exempt from Doze” after refreshing the page. Battery settings are specific to that installation.

## Previous debug run

This run used the Android 15 fast emulator with an isolated temporary data partition and debug builds. Real family profiles and Drive accounts were excluded. The public bot backend was checked separately.

## Coverage

| Area | Evidence | Remaining checks |
| --- | --- | --- |
| Usage and history | Local policy and database tests cover session boundaries, visits, deduplication, annual ranges, retention, website observations and UI refresh. | Compare a full day against real phone use, including split screen and manufacturer battery restrictions. |
| Limits | Budget, phone ledger, playback and call policy tests. Real Chrome website blocking and Brave app blocking on the emulator, including sleep, wake and Home. | Physical incoming and outgoing calls, emergency exceptions, streaming controls, Bluetooth, payment apps and manufacturer dialers. |
| Security | App lock, PIN recovery, retry limits, ordinary installs and temporary test-only managed-device removal protection. | Physical device provisioning, reboot and OS updates. |
| Backups | Report and Excel generation, corrupted backups, restore idempotency, two devices sharing one simulated Drive account, account changes and private repository enforcement with test storage. | Signed Google login, actual cloud files, overnight scheduling and clean reinstall using a dedicated test account. |
| TimeJudge | Compose tests exercise phone and tablet navigation, pairing code and proof states, expiry, renewal, profile switching and a shared map with two simulated devices. Route tests cover date-line framing, offline gaps and stay duration. | Real two-phone pairing, GPS accuracy, weak networks, background delivery, location alerts, widgets and long-term history. |
| Telegram | Signed webhook simulation with fake Telegram transport and SQLite. Includes account separation, menu callbacks, charts, cancellation, retries, timeout, removal, stale confirmations and revocation. Live Worker health and disposable invite, unlink and revoked poll checked. | Test chat delivery on Telegram clients with a dedicated paired test phone. Confirm edits, disabled permissions, network recovery and removal during an outstanding request. |

## Repeat the checks

1. Run `npm test` and `node --test family-cloud/*.test.mjs` at the repository root.
2. In Android, run `gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :parent:assembleDebug :parent:assembleDebugAndroidTest :app:lintDebug :parent:lintDebug :play:bundleRelease`.
3. Use only a disposable read-only session of the existing fast emulator. Install both debug apps and their matching instrumentation APKs. Complete Chrome and Brave welcome prompts without signing in. Use a fresh profile without a screen lock or existing administrator.
4. Run AndroidJUnitRunner for com.veilafk.timelens.test and com.veilafk.timelens.parent.test serially with an explicit emulator serial. Keep the emulator foreground uninterrupted. Only pass allowManagedPolicyTest=true on an isolated test-only emulator. Check that no device owner remains afterward.
5. Check the final test summaries and crash logs. Remove temporary session data and screenshots after verification.

## Earlier results before the 4.2.3 lint cleanup

- TimeLens passed 54 local tests. The final emulator run passed 62 of 63 tests, including both browsers and both removal protection tests. The filter and Block tab navigation test timed out during ActivityScenario teardown while the emulator also logged launcher timeouts. The isolated rerun passed in 11.6 seconds. The cause of that timing failure remains unconfirmed.
- TimeJudge passed all 7 tests in a single run. Cold launch on the fresh emulator opened the unlock screen. Without a screen lock, Unlock TimeJudge led to Android security settings. The component tests used simulated reports. Google Play services crashed separately during emulator setup, so this run cannot validate Google account integrations.
- All 14 bot tests and 19 project JavaScript tests passed. The production health check returned ready. No real Telegram family was paired or removed.
- Both debug builds and the Play release bundle task succeeded. Debug lint reported zero errors, 179 TimeLens warnings and 37 TimeJudge warnings. This run did not publish a mobile release.
