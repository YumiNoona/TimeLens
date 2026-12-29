# TimeLens Family setup

These two Android builds are separate from the public v2.0.0 release. Install **TimeLens-Child.apk** on each child's phone and **TimeLens-Parent.apk** on your phone. The child build is TimeLens 80718 and updates the signed v2.0.0 build 80717. Back up before upgrading. Android may refuse a downgrade or an update signed with a different certificate.

## See both phones and get school alerts

1. Set up Google's [Family Link](https://support.google.com/families/answer/7103413) with a separate supervised Google account for each child. Explain what the family shares. TimeLens never requests GPS access.
2. On the parent phone, open **TimeLens Parent → Open Family Link → Location**. Set up sharing for each child. Enable location and high accuracy on the child phones.
3. Under **Family places**, add the school and any separate class locations. Choose arrival and departure alerts per child. If two classes share a building, GPS cannot tell you which class someone attended.
4. In Google Maps you can also use the profile menu → Location sharing. Account age and supervision affect the options. Share only with the intended parent account.
5. Check the last update time and accuracy. A powered-off, idle or offline device can show stale results. This does not require WhatsApp to be open. No location service guarantees continuous precise readings.

## Pair and approve extra time

1. On the parent phone, set an Android screen lock. Create a separate profile per child with **Add child**. Select a profile, tap **Share pairing code** and send the public code privately.
2. On that child's device, set a blocking PIN under **Settings → Blocking protection**. In **Settings → Family**, paste the parent's public code and confirm pairing with your PIN. Keep the PIN private. Pair before issuing any approvals.
3. Create a whole-phone allowance or named group under **Block → Shared time limits**. Give groups unique names. If messaging is needed to receive messages after the cap, select that app as an exception with care.
4. In Parent, leave the name blank for a single whole-phone rule or type the exact group name. Select 15, 30 or 60 minutes, 0 to reset, or pause that limit for the rest of the day. Tap **Approve and share**, authenticate and send the signed message. The parent phone holds the private key in Android Keystore.
5. In TimeLens → Settings → Family, paste the message, review it and tap **Apply** within 30 minutes. Use messages in order. An older or replayed approval is rejected. Each value replaces the bonus for that rule and resets at local midnight. It cannot raise the allowance above 1,440 minutes. Other rules continue to apply.

TimeLens approvals require a message and local confirmation. There is no always-connected command service. For direct changes to Google's screen limits, use [Family Link's screen-time controls](https://support.google.com/families/answer/7103340). Those limits are independent of TimeLens.

## Reports for each child

- In TimeLens, name the device and connect its own Google Drive account. Daily Excel reports are stored under the device folder, year-month and date. Use Drive to share only the report folders you choose with the parent's email, with Viewer access. Share the next month separately. Leave the backup file private.
- In Parent, save that restricted folder link on the corresponding profile. This opens Drive with its own access controls. It does not make the folder public.
- For a local summary, share a daily JSON report from TimeLens and import it in the selected profile. This replaces the previous summary. Parent keeps the summary and folder link on your phone. Deleting the profile removes these local details and the signing key. Unpair in TimeLens too and revoke any Drive and Google location shares separately.

## Permissions and recovery

Use **Settings → Permissions** for usage, Accessibility, media, notifications, battery, alarms, calls, administration, reports and backups. Android asks for each grant separately. Enable only features you need.

On an ordinary phone, Android permits disabling device admin. Use [Family Link](https://support.google.com/families/answer/7103028) for Play approvals. These do not cover every installer. The managed install switch requires TimeLens to be the device owner on an independently provisioned fully managed Android device. The switch applies Android's install restriction to the managed user and can affect updates. Review the recovery path before enabling it. Android enrollment is separate and can require a reset. No enrollment is performed by installing these APKs.

For recovery, open **Settings → Blocking protection → Stop limits and release policies**, authenticate with the configured blocking PIN and confirm. This turns off TimeLens limits, releases its managed install, clock and uninstall restrictions and keeps rules and history. Google supervision, device ownership, app lock, backup and analytics are separate. There is no dialer code or universal override.
