# TimeLens and TimeJudge 5.0.0

Install **TimeLens-Android.apk** on each supervised Android phone. Install **TimeJudge.apk** on your own Android phone. Use one profile per device. Both apps work on Android 10 or newer. The family connection does not require Google accounts, Family Link or WhatsApp.

## Connect two phones

1. Set a secure Android screen lock on the parent phone. Unlock TimeJudge and tap **Pair a phone** for the first device or **+ Add child** for another. Use a nickname.
2. On the corresponding child phone open **TimeLens → Settings → Permissions**. Allow notifications and Usage access. For enforcement turn on Accessibility and blocking, then create a whole-phone allowance or app groups in **Block → Shared time limits**.
3. Keep TimeJudge open. In **TimeLens → Settings → Family**, enter the five-character code within three minutes. Check the six-digit number on both screens before sharing. If the numbers differ, cancel and create a new code. Do this together in person. Only pair with someone you trust.
4. Choose whether to share live location. Review the disclosure, then start sharing. TimeLens displays a sharing notification. Wait for the first report. A pairing code is for setup only.
5. Repeat with another profile and a new code for the second phone. Never reuse a profile on two devices. If pairing is interrupted before the first report, unpair and remove the old profile before trying again.

## Adjust limits directly

Select a child to view today’s total, the twelve most-used apps, visits, limits and the latest shared position. In **Limits → Change**, edit daily minutes, grant 15, 30 or 60 minutes, pause a limit until midnight or restore its regular schedule. Daily edits persist on the child phone. Bonuses replace the previous bonus for the rule. Pausing one rule leaves other limits intact.

No manual approval messages are needed. Keep TimeJudge open until the child device confirms. Allow a few seconds for both phones to exchange updates. The first connection can take longer. Check the acknowledgment before assuming a change worked. Pending commands expire after five minutes, and a sharing restart invalidates commands from an older session. Existing schedules still run offline. This version edits up to 24 existing rules per device. Create new rules on the child phone.

## Location

Location starts on the sharing phone and continues until stopped. To resume after the first unlock following reboot, enable **Resume after reboot** in Settings → Family with precise location and **Allow all the time**. Stop from the persistent notification or Family to cancel automatic restart. A parent cannot remotely enable location.

In TimeJudge open **Places** to save the current point or use **Trips & stays** to select a sample. Name it Home, School or another place. Choose a radius and arrivals, departures or both. Enable notifications and keep the place monitor running for background updates. A first reading establishes a baseline. A change takes two reliable fixes at least eight seconds apart. Missed updates can mean missed alerts.

Open Map to see all shared locations together. A pulsing dot means a recent fix. A ring marked Last known means the position is saved and may have changed. Select a child and open Trips & stays to choose a date in the last 500 days. Each phone retains up to 500 days of sampled locations. Lines connect recorded positions and skip gaps longer than 15 minutes. Times at saved places and other stops are estimates in the parent phone’s time zone. Unlabelled stops require at least five minutes within 80 metres. Clearing history in TimeJudge clears the parent copy. Force-stop, revoked permissions or power controls can interrupt monitoring.

TimeJudge shows the age and reported accuracy of each fix. Tap **Show map** for a map centered on the selected phone. Map tiles come from OpenStreetMap and reveal the surrounding area and the parent device IP to the tile provider. Automatic tile loading can be disabled in Manage. Enable Background updates there to check all profiles even without saved places. A received location-off report removes the cached pin. Clearing history removes the saved point until a newer fix arrives. Android power management, signal loss and indoor conditions can affect updates. Do not rely on the app for emergencies or proof of classroom attendance.

## Using both connections

If Telegram is already sharing, choose **Settings → Family → Connect TimeJudge** on the child phone. Type the five characters, tap Check code and compare the six digits. Keep TimeJudge open. Telegram remains linked. For map requests choose **Enable live location** in Family, allow precise location and turn on Android Location. Telegram access alone does not start GPS sharing. A dated last-known position can be up to 24 hours old.

## Telegram without TimeJudge

1. On each child phone open Family → Connect Telegram. Enter a distinct nickname, then Create code.
2. In a private chat with [@TimeLensFamilyBot](https://t.me/TimeLensFamilyBot) send /pair followed by that code within three minutes. Enter the bot’s six digits back in TimeLens, select permissions and confirm the parent. Never forward a pairing code.
3. Enable live location or family breaks separately if needed. Tap Start sharing. Keep the child online with sharing active. Repeat for the second phone in the same chat. TimeJudge can also pair independently.
4. Send /kids and use the number shown for each device. Try /today 1, /apps 1, /history 1 YYYY-MM-DD, /where 1 or /status 1. Use /phone 1 120 to create a daily two-hour phone rule if none exists. For existing rules, run /limits 1 first, then /bonus 1 2 15 to add 15 minutes to rule 2 today. Use /help for changes. Wait for the device reply. The bot edits the waiting message when the device replies or after a 90-second timeout. Check current status before repeating a change.
5. /lock 1 30 starts a 30-minute app break if enabled with blocking and Accessibility. Essential controls and exceptions stay available. /unlock 1 ends the break. Use /unpair 1 confirm to remove access or unlink locally. Delete Telegram messages separately.

Cloudflare handles pairing, commands and replies. Telegram receives permitted data. TimeJudge and Drive do not provide the bot with access. Anyone signed into a shared Google account can read that account’s backups. Use separate accounts when privacy between devices is required.

## Data and access

The apps use an encrypted, short-lived relay at timelens.venusapp.in/api/family. Pairing exchanges public keys under the private invite. The resulting per-profile secret stays on the two phones. Devices send authenticated encrypted packets over HTTPS. Only the latest snapshot in each direction is cached. This is polling, not a persistent socket. During active viewing each device checks approximately every five seconds. When idle the sharing phone backs off to approximately twenty seconds. App summaries refresh about every thirty seconds. The regional Vercel cache is non-durable and may evict data early. Network and hosting quotas can interrupt delivery. The service does not store location history.

Use **Drive and saved reports** for a privately shared report folder or imported daily JSON summary. TimeJudge stores the folder link and the latest imported summary locally. Drive permissions and backups remain separate from live sharing. Do not share a full backup folder publicly.

To disconnect, stop and unpair in TimeLens and remove the profile in TimeJudge. Delete Drive shares separately. Unpairing does not erase the daily limits already saved on the child phone. TimeLens → Settings → Security → Blocking protection has a PIN-guarded release for limits and managed policies. Android device ownership requires separate provisioning. Installing these APKs never enrolls a phone.
