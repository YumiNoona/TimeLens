# TimeLens family handbook
**Android 5.0.0**  ·  [Downloads](https://timelens.venusapp.in/#downloads)  ·  [Telegram](https://t.me/TimeLensFamilyBot)

[TimeLens APK for the supervised device](https://timelens.venusapp.in/api/download?platform=android) · [TimeJudge APK for the parent](https://timelens.venusapp.in/api/download?platform=parent)

Install over the previous signed version to keep local history and connections.

## Daily dashboard

Allow Usage access in TimeLens. In Block → Apps, add a whole-phone allowance. Open Settings → Preview home screen widgets → Daily dashboard → + Add and confirm placement. Tap Start live on the widget. The countdown ticks every second. App totals and exceptions refresh about every 15 seconds while the screen is on. Tap Next to see more apps, or tap the clock to refresh. Stop live returns to periodic snapshots. With no active allowance, the widget shows today’s screen time.

The dashboard works without Accessibility. Monitor only means the phone can go past the limit. To enforce limits, turn on Blocking and the TimeLens Accessibility service. The separate floating timer is off by default, including after this update. Turn it on in Block → Settings if needed. Some banks reject any enabled accessibility service, even with the timer hidden.

The live dashboard runs with a foreground notification. App Lock hides usage unless you enable Dashboard with App Lock in the widget previews. Anyone who can see the home screen can then see the app names and times.

## Start here

| What you want | Where to go |
|---|---|
| Give 15 extra minutes today | TimeJudge → Limits → Change, or Telegram → My devices → Time limits → Adjust |
| End an app break now | TimeJudge → Limits → End family break, or Telegram → App breaks → End break |
| Restore a paused rule | Resume the rule. This also clears today’s bonus. |
| Stop all local restrictions | TimeLens → Settings → Security → Blocking protection → Stop limits and release policies |
| Reset the app PIN | TimeLens lock screen → Forgot PIN? Requires prior recovery setup |
| Find a phone after it loses internet | TimeJudge → Map → Last known. Check the age before relying on it. |
| See where a phone stopped | Map → select the profile → Trips & stays → choose a date |
| Check a missing spreadsheet | TimeLens → Settings → Data → Online backup → Last workbook → Sync now |

## 1. Set up two devices

Install **TimeLens-Android.apk** on each phone or tablet. Set a different nickname on each, for example School phone and Home tablet. Install **TimeJudge.apk** once on the parent phone if you want a shared map, saved routes or place alerts. Telegram works independently. No parent phone needs to act as the bot server.

1. In each TimeLens installation, open **Settings → Permissions**. Grant Usage access for reports, Accessibility for blocking, and notifications for visible sharing and warnings. Enable **Blocking** in Block → Settings. Turn on only the optional features your family wants. Explain the visible sharing notification and its Stop action.
2. Create phone and app rules on each device. TimeJudge adjusts existing rules. Telegram can also create a phone rule. They cannot grant Android permissions remotely.
3. Pair the apps together in person. In TimeJudge, secure the phone with an Android screen lock and tap **Pair a phone** for your first device or **+ Add child** for another. Enter the five-character code in TimeLens → Settings → Family → Connect TimeJudge within three minutes. Compare both six-digit numbers, then tap Share only if they match. Use a separate profile for every device.
4. For Telegram, open **Connect Telegram** on the sharing device. Create a code, then privately send `/pair ABC23` to [@TimeLensFamilyBot](https://t.me/TimeLensFamilyBot), replacing ABC23 with that code. Type the six digits returned by the bot into TimeLens. Select access and confirm. Start sharing. Regular users never need BotFather or a token.
5. To add TimeJudge while Telegram is sharing, open Settings → Family → Connect TimeJudge. Enter the five characters, tap Check code and compare the six digits. Telegram stays linked. To add Telegram to TimeJudge, stop sharing first, link Telegram and restart sharing. Never forward a code.

Google Drive, TimeJudge and Telegram are three separate connections. Sharing a Google login does not pair a phone. Disconnecting one service does not revoke the others.

## 2. PINs, admin controls and recovery

| Protection | How it works |
|---|---|
| App lock | A separate 4–12 digit PIN gates opening or returning to TimeLens. |
| App PIN recovery | Before forgetting the PIN, open Settings → Security → App lock → Set up PIN recovery. Enter the current app PIN, an email address and a unique 12–128 character passphrase. Store the passphrase privately. Recovery is local and sends no email. |
| Forgot PIN? | Enter the enrolled details and a new app PIN. Recovery is consumed after success. Enroll again. Five incorrect attempts trigger a one-minute delay. |
| Blocking PIN | Guards rule changes and protected release actions. The app PIN recovery process cannot reset it. Save it securely before enabling strict controls. |
| Parent authentication | TimeJudge uses the parent device’s own screen lock. Telegram access follows the linked private account. Protect both accounts and devices. |

**There is no universal password or dial code.** Entering `#0575#` does not release protection. Never put actual passwords, pairing codes or bot tokens into a shared guide.

### Owner release procedure

On the supervised phone, open **Settings → Security → Blocking protection → Stop limits and release policies**. Enter the blocking PIN if configured, review the dialog and tap **Stop limits**. Check the status afterward. This stops focus, app, web, media and call limits and attempts to release TimeLens restrictions on installs, the clock and removal. It keeps rules, PINs, history, backups and Android enrollment. Stop Family sharing separately. If the managed policy does not clear, contact the authorized administrator.

**Ordinary phone** — Add extra removal step uses Android device administration. The owner can remove it. Use Turn off extra removal step before uninstalling.

**Device Owner setup and removal.** On builds showing **Set up with a PC**, see the [Device Owner guide](Device-Owner.md). This development option is for account-free test devices only. The ordinary admin switch cannot enroll the phone.

**Managed device** — An independently provisioned device or profile owner can enforce policies in its authorized scope. When available, use Allow new app installs, Protect clock and time zone, and uninstall protection. A profile policy only covers that profile. A normal APK install cannot create full device ownership. No mode guarantees that every workaround is impossible.

## 3. Daily screen time, exceptions and calls

- **Two-hour phone rule.** Block → Shared time limits → Add shared limit → Whole phone. Set 120 minutes, 00:00–24:00, and the days. Home, Settings and TimeLens count while unlocked. Locking, screen off and allowed apps pause this timer. Essential controls remain reachable even after time runs out.
- **Music for three hours.** Create an App group for the player, set 180 minutes and enable Continue after phone limit. Enable Background playback and grant notification access. Supported media sessions can count with the display off. A player that has used 120 minutes has 60 left. Unsupported players may not pause automatically.
- **Normal** allows five-minute breaks subject to the configured PIN. **Medium** requires a blocking PIN for each break. **Strict** offers no local break. Protect rule edits separately.
- **Warnings and widgets.** Select warning times and vibration in the limit editor. Check the Android notification channel. Add the Daily dashboard to the home screen.
- **Calls.** In Block → Apps → Call limit → Set limit, choose daily minutes. Save full allowed numbers with country codes. Link phone limit applies both caps. Android call screening and redirection can restrict new calls while retaining the existing dialer. Ending eligible active calls at the cap requires TimeLens as the default Phone app. Emergency calls remain available. Internet calls and inaccurate caller ID can escape these controls. Daily reports → Include calls adds masked rows to new reports.
- **Family break.** Enable Let a parent pause apps locally, blocking and Accessibility. A break pauses eligible apps for 1–120 minutes. It leaves calls and protected controls available. Ending a break does not cancel the daily rule.

**Widget previews.** Open Settings in TimeLens or Manage in TimeJudge. Tap Preview home screen widgets and select Add. Confirm placement in your launcher. TimeJudge shortcuts open the map or usage behind the device lock. TimeLens previews use sample numbers.

## 4. Read the live map

**Map** shows all paired phones. Initials and colors match each profile. A filled pulsing marker means the report is recent and the fix passed freshness checks. A hollow marker means **Last known**. The age is the age of the position, and ± metres is the reported accuracy. No pin means no usable point has arrived, the saved point was cleared, or sharing was reported off. A network failure cannot tell you whether someone moved.

- On TimeLens enable **Share live location** and precise location. For restarts enable **Resume after reboot** with Android’s **Allow all the time** permission. Sharing resumes after first unlock when Android allows it.
- In TimeJudge → Manage enable **Background updates** for all profiles and allow notifications. This runs a visible background service. A force-stop, revoked permission, battery restriction, lack of GPS or lost connectivity can interrupt updates. There is no guaranteed uninterrupted 24-hour fix.
- **Show map** loads nearby tiles from OpenStreetMap and remembers that choice. Turn it off in Manage. Offline, streets may be unavailable while saved markers remain. Tap the map to focus, use + or − to zoom, and Fit to restore the family view. Opening Google Maps shares the chosen coordinates with Google.
- **Places** saves a point, name and radius. Select arrival and departure alerts. The first observation establishes a baseline. A change needs two reliable samples at least eight seconds apart. **Trips & stays** estimates stops from recorded samples. Gaps over 15 minutes break route lines. Times use the parent phone’s zone. Missing samples cannot prove attendance or absence.
- Clearing one profile’s history clears that parent’s saved pin and travel records for that profile. Saved places remain. A newer shared fix can appear again. Stopping sharing while offline cannot immediately erase data held by another phone.

## 5. Telegram quick reference

To create a whole-phone rule, select Time limits → Set daily phone limit or send /phone 2 120 for device 2. This creates a Normal rule with 120 minutes every day. Today’s usage counts immediately. Enable Change time limits in Telegram access. If blocking, Accessibility or Usage access is off, enable it on the phone. Edit an existing rule with Adjust. Create app groups in TimeLens.

Telegram location access allows the bot to request a position. In TimeLens → Settings → Family, also enable live location and confirm sharing. Android Location and Precise access must be on. If a fresh fix is unavailable, Map can show a dated last-known point from this sharing session for up to 24 hours. Check its age and accuracy.

Tap **My devices** or send `/kids`. Pick the number shown. After a removal, devices are renumbered from #1 in pairing order. Check /kids before typing a command. Old buttons can only target the original pairing. The examples below use device 2 and rule 1.

| Send | What happens |
|---|---|
| `/today 2` or `/apps 2` | Total screen time or app usage and visits |
| `/visits 2` | Rank the reported apps by visits. Use Time by app to switch back. |
| `/history 2 2026-12-29` | Saved usage for that local date |
| `/map 2` or `/where 2` | A fresh map link or coordinates when allowed |
| `/status 2` | Check blocking and break status |
| `/limits 2` | List rules and unlock rule edits for five minutes |
| `/bonus 2 1 15` | Set today’s bonus to 15 minutes. Repeating it does not add another 15. |
| `/limit 2 1 120` | Set the daily allowance to 120 minutes and remove today’s override |
| `/pause 2 1` | Suspend the limit until midnight. This allows more use. |
| `/resume 2 1` | Return to the regular schedule and clear today’s override |
| `/lock 2 30` | Start a 30-minute family break. This restricts use. |
| `/unlock 2` | End the family break early |
| `/cancel 2` | Stop a queued request before the phone picks it up |
| `/remove` or `/unpair 2` | Select the phone, then choose Disconnect now or Cancel within three minutes |

**Check-ins during sleep**

In TimeLens → Settings → Permissions → All permissions, check Background activity and Battery optimization separately. Tap Manage beside Battery optimization, show all apps and select TimeLens. Choose Don’t optimize if available. Look for “Exempt from Doze” when you return. This can increase battery use. Android may still delay work.

**Connection and alerts**

Open My devices to see when each phone last checked in. Offline means no TimeLens check-in for 90 seconds. Sharing may be paused, or Android may have stopped the service. Tap Refresh connection for a current reading. The first check-in after a gap sends one back-online message. Use Alerts on that phone’s menu to mute or restore these messages.

**Request status**

Queued means the bot is waiting for the phone. Tap Cancel request to stop it. Once Processing appears, the phone may already be applying the change. Wait for Completed or Needs attention. Each phone handles one request at a time. If Timed out appears after 90 seconds, check the phone’s connection, sharing notification and current limits before trying again. TimeJudge has a separate five-minute timeout.

To remove an offline phone, open My devices → Disconnect, check its name and number, then confirm. Telegram access ends immediately. The phone sees the change when it reconnects. Local limits, TimeJudge pairing and Telegram chat history stay in place. A command already received may still take effect.

Telegram messages are cloud messages. Cloudflare processes the requests and Telegram receives the replies. Prefer limited permissions. If a parent device is lost, unlink on the sharing phone. Delete chat messages separately.

## 6. Backups, reports and reinstalling

1. On each device use **Settings → Data → Online backup**, set a unique device name and connect Google Drive. Check Last backup and Last workbook. A shared account can see both folders.
2. Look for a folder like `TimeLens - School phone (a1b2c3)`. It contains `TimeLens-history.gz` and dated workbooks such as `2026-12/2026-12-29/TimeLens-2026-12-29.xlsx`. The backup updates roughly every six hours. A completed day’s workbook follows midnight. Android may defer jobs.
3. Before uninstalling, use **Sync now**, check the timestamp and verify the file in Drive. Prefer installing a signed update in place. A different signing key may prevent an in-place update.
4. After reinstalling, reconnect the same account on the same device and Android user. Review any existing-backup prompt and choose **Restore from Drive** before replacing the backup. If a reset or device change prevents matching, download the correct .gz and use Settings → Storage & backup → Restore history. Inspect History afterward. Recheck permissions, rules, PINs and pairings separately.
5. Keep usage retention high enough for the history you need. Existing shorter settings can persist. Up to 500 previous days plus today are available when recorded. A compressed backup is readable by anyone with access. Clearing local history does not erase Drive copies or exported reports.

**Before relying on the setup**, confirm that each nickname opens the correct phone, try a short bonus, restore the schedule, verify the location timestamp and inspect one completed workbook. Do this again after a major Android update.
