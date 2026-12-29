# TimeLens and TimeJudge 4.0.0

Install **TimeLens-Android.apk** on each supervised Android phone. Install **TimeJudge.apk** on your own Android phone. Use one profile per device. Both apps work on Android 10 or newer. The family connection does not require Google accounts, Family Link or WhatsApp.

## Connect two phones

1. Set a secure Android screen lock on the parent phone. Unlock TimeJudge and tap **Add child**. Use a nickname.
2. On the corresponding child phone open **TimeLens → Settings → Permissions**. Allow notifications and Usage access. For enforcement turn on Accessibility and blocking, then create a whole-phone allowance or app groups in **Block → Shared time limits**.
3. Keep TimeJudge open. In **TimeLens → Settings → Family**, type the private 24-character code shown in TimeJudge, respecting capitalization. The code expires in ten minutes. Do this together in person. Only pair with someone you trust.
4. Choose whether to share live location. Review the disclosure, then start sharing. TimeLens displays a sharing notification. Wait for the first report. A pairing code is for setup only.
5. Repeat with another profile and a new code for the second phone. Never reuse a profile on two devices. If pairing is interrupted before the first report, unpair and remove the old profile before trying again.

## Adjust limits directly

Select a child to view today’s total, the twelve most-used apps, visits, limits and the latest shared position. In **Time limits → Change**, edit daily minutes, grant 15, 30 or 60 minutes, pause a limit until midnight or restore its regular schedule. Daily edits persist on the child phone. Bonuses replace the previous bonus for the rule. Pausing one rule leaves other limits intact.

No manual approval messages are needed. Keep TimeJudge open until the child device confirms. Allow a few seconds for both phones to exchange updates. The first connection can take longer. Check the acknowledgment before assuming a change worked. Pending commands expire after five minutes, and a sharing restart invalidates commands from an older session. Existing schedules still run offline. This version edits up to 24 existing rules per device. Create new rules on the child phone.

## Location

Location starts on the sharing phone and continues until stopped. To resume after the first unlock following reboot, enable **Resume after reboot** in Settings → Family with precise location and **Allow all the time**. Stop from the persistent notification or Family to cancel automatic restart. A parent cannot remotely enable location.

In TimeJudge open **Places** to save the current point or use **History** to select a sample. Name it Home, School or another place. Choose a radius and arrivals, departures or both. Enable notifications and keep the place monitor running for background updates. A first reading establishes a baseline. A change takes two reliable fixes at least eight seconds apart. Missed updates can mean missed alerts.

Each sharing phone keeps up to 144 samples over the last day. The parent can view recent samples and up to 60 arrival and departure events per child. Clearing history in TimeJudge clears the parent copy. Force-stop, revoked permissions or power controls can interrupt monitoring.

TimeJudge shows the age and reported accuracy of each fix. Tap **Show map** for a map centered on the selected phone. Map tiles come from OpenStreetMap and reveal the surrounding area and the parent device IP to the tile provider. The map is hidden when the report or fix goes stale. Android power management, signal loss and indoor conditions can affect updates. Do not rely on the app for emergencies or proof of classroom attendance.

## Data and access

The apps use an encrypted, short-lived relay at timelens.venusapp.in/api/family. Pairing exchanges public keys under the private invite. The resulting per-profile secret stays on the two phones. Devices send authenticated encrypted packets over HTTPS. Only the latest snapshot in each direction is cached. This is polling, not a persistent socket. During active viewing each device checks approximately every five seconds. When idle the sharing phone backs off to approximately twenty seconds. App summaries refresh about every thirty seconds. The regional Vercel cache is non-durable and may evict data early. Network and hosting quotas can interrupt delivery. The service does not store location history.

Use **Drive and saved reports** for a privately shared report folder or imported daily JSON summary. TimeJudge stores the folder link and the latest imported summary locally. Drive permissions and backups remain separate from live sharing. Do not share a full backup folder publicly.

To disconnect, stop and unpair in TimeLens and remove the profile in TimeJudge. Delete Drive shares separately. Unpairing does not erase the daily limits already saved on the child phone. TimeLens → Settings → Blocking protection has a PIN-guarded release for limits and managed policies. Android device ownership requires separate provisioning. Installing these APKs never enrolls a phone.
