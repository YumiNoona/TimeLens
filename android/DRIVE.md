# Register Google Drive access for TimeLens

Both the release and preview are registered in [TimeLens Android](https://console.cloud.google.com/auth/clients?project=timelens-android). The Drive API is enabled and the only declared data scope is drive.file. The [audience](https://console.cloud.google.com/auth/audience?project=timelens-android) is External and In production. The test-user list and testing-only seven-day consent expiry no longer apply to new authorizations. A previously issued test authorization may require one reconnect. Users can revoke consent and account administrators can restrict access. Billing was not enabled during setup. On-device authorization and live uploads still need to be verified on a signed-in phone.

For this build, start at step 5. The first four steps describe the one-time app registration for future builds with a different package or signing certificate. Users do not need to create projects. The preview contains no OAuth client secret.

1. In the intended [Google Cloud project](https://console.cloud.google.com/), enable the [Google Drive API](https://console.cloud.google.com/apis/library/drive.googleapis.com).
2. Configure Google Auth Platform branding, audience and support contact. When testing with an external audience, add the intended Google accounts as test users.
3. Under Data Access request only [drive.file](https://developers.google.com/workspace/drive/api/guides/api-specific-auth). TimeLens uses the Android [AuthorizationClient](https://developer.android.com/identity/authorization). It does not require an embedded web secret.
4. In [Clients](https://console.cloud.google.com/auth/clients), create an Android OAuth client with the package and SHA-1 below. Google Play services matches the installed package and certificate automatically.
5. Install the matching APK on a phone with Google Play services. Grant Usage access. In **Settings → Online backup** give each device a name, then tap **Connect Google Drive**, select the intended account and grant file access. Check for a timestamp and yesterday’s workbook. Use **Sync now** again and verify that only the backup is updated. An interrupted job retries when Android runs it again.
6. Verify restoration on the same device, Android user and signing certificate with test data before relying on it. Reconnect, confirm the existing-backup prompt and restore. Verify the dates in History. Do not remove the original app or its backups while testing.

| Release identity | Value |
| --- | --- |
| Package | `com.veilafk.timelens` |
| Signing SHA-1 | `24:4C:29:9C:A4:52:3C:AA:D0:93:77:D9:7E:2E:AB:7D:DF:EF:4D:3A` |
| Google client | TimeLens Android Release |

| Preview identity | Value |
| --- | --- |
| Package | `com.veilafk.timelens.preview` |
| Signing SHA-1 | `08:7A:69:C4:AF:55:26:D6:A6:47:BE:E7:85:03:9A:E5:70:BF:CC:2B` |

Release build 80723 uses the local TimeLens release certificate. The December 2026 GitHub APK has SHA-1 `D0:8D:62:8C:C9:7F:2B:5D:5F:BA:FE:66:AD:17:3C:26:C8:91:7D:E3` and cannot be upgraded in place with this certificate. The v1.0.0 release remains available. Verify an export before removing an older installation. If the original key becomes available, register its package and SHA-1 before shipping a build signed with it. A different machine may use a different debug certificate. Keep signing keys private.

The application checks the signed-in Drive account before each sync and pauses if it finds a previously unknown backup. One account can back up several devices. Each has an independent top-level folder named `TimeLens - User1 (a1b2c3)`, a rolling `TimeLens-history.gz`, and dated workbooks such as `2026-12/2026-12-29/TimeLens-2026-12-29.xlsx`. Each device uses local dates. The short suffix is for identification. Matching uses a longer private app property derived from the account and app-scoped Android ID. Renaming a folder in TimeLens preserves its ID and files. After a factory reset, Android user change or signing key change, the original folder may no longer be recognized. Earlier flat backups remain untouched. To restore one, download the appropriate .gz and use **Settings → Storage & backup → Restore history**. Google Drive is an external destination. Anyone with file access can read the data. The history file is compressed, not password protected. Removing local history does not erase external workbooks or previous Drive versions. Stop syncing first if you want to retain the current cloud snapshot unchanged.
