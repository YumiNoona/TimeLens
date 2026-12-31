# TimeLens Family bot

This Worker connects a Telegram private chat to one or more independently paired TimeLens installations. See [family setup](../android/FAMILY.md) for commands. TimeJudge does not host or authenticate the bot.

## Operator setup

Use the Cloudflare account that owns the existing timelens-family Worker. The Android client and setup script both expect the hostname in Connect-Bot.ps1. A different deployment needs its own hostname and bot name in both clients and setup.

1. From this directory, run `node --test *.test.mjs` with Node 24 or 25. Tests use an in-memory database and simulated Telegram requests.
2. Check `npx --yes wrangler@4 whoami`, then deploy via `npx --yes wrangler@4 deploy`. Keep the existing SQLite migration and Durable Object name. Replacing the database disconnects all devices.
3. Only for initial setup or token rotation, set the PowerShell environment variable TIMELENS_CLOUDFLARE_OWNER to the account email. From PowerShell 7 run `.\Connect-Bot.ps1` and enter the token locally. This writes TOKEN and HOOK to Worker secrets, replaces the bot webhook and installs commands. Never put these secrets in source control. If setup fails after updating secrets, run setup again so the webhook and Worker agree.
4. Check /health. Ready means the two secrets are configured. Confirm that /start replies in a private chat and that /kids shows only that account's devices. Pair a test phone, request /today and unlink before using real data.

## Operations

Each active Telegram device polls approximately every 18 seconds while idle. Monitor Worker requests, Durable Object requests, storage and CPU in the Cloudflare dashboard. Free quotas are shared across the account. A single directory serializes state changes. Review capacity before rolling out to a large audience. If requests fail, the phone retries while sharing is active. Local limits continue offline. A timeout cannot prove a command failed, so check status before retrying.

The database stores hashed device tokens, device nicknames, pairing state, Telegram owner IDs, monotonically increasing internal slot counters (buttons use permanent slots, typed commands use current positions in /kids), rate counters, recent update IDs and short-lived pending commands. Replies pass through the Worker. Message content is held by Telegram. Unpair each device before uninstalling. When a phone is lost, use /unpair from the linked private chat. If Telegram access is lost, unlink on the phone. Stop sharing locally to stop polling immediately. Remove any orphaned listing from /kids if the phone was offline during unlink.

## Visual reports

The device menu offers Today, Top apps and Visits by app. /visits 2 uses the same app report and usage permission as /apps 2. It ranks the reported apps by visits. The sharing phone returns up to 24 apps. The first six rows have bars showing their share of the daily total. Minutes are rounded down on the phone, so the percentages are approximate. The average visit duration uses the daily minutes divided by all visits. The limits screen shows remaining minutes for each active rule.

The Worker integration test exercises all 21 callback types with synthetic Telegram updates and a simulated phone. It verifies the generated map URL without sending location data to Google.

A private /phone DEVICE MINUTES request creates a Normal daily whole-phone limit only if the linked phone grants control and has no existing whole-phone rule. Durable Object alarms update pending Telegram messages at expiry. A timeout means the result is unknown. Check status before retrying.

## Webhook recovery

If Telegram cannot resolve the Worker hostname during registration, Connect-Bot.ps1 retries with a resolved IPv4 address while keeping the original HTTPS URL. Telegram then delivers to that specific address. If Cloudflare changes routing and the bot stops responding, check getWebhookInfo for delivery errors and repeat setup to refresh it. A successful /health response by itself only indicates that the Worker secrets exist.

The Worker uses manual redirect handling for Telegram API requests. A redirected response is a failed delivery and the Worker never forwards bot credentials to another host. Validate changes with a private test pairing. Verify the child actually replies, since the initial request acknowledgement comes from the Worker.

## Telegram controls

Open /kids → choose a phone → Disconnect → Disconnect now. You can also use /remove, /unlink #2 or /unpair 2. Confirm within three minutes. Cancel keeps the phone connected. Removal works offline and leaves local rules and chat history intact. A disconnected phone learns of the removal on its next poll.

Queued requests can be cancelled with the button or /cancel 2. Once processing begins, wait for Completed, Needs attention or Timed out. If a change times out, check the phone's status or limits before repeating it. No child approval is needed for permitted requests. History buttons show month and day. Use /history 2 YYYY-MM-DD for another saved date.

Open My devices to see when each phone last checked in. Offline means no TimeLens check-in for 90 seconds. Sharing may be paused, or Android may have stopped the service. Tap Refresh connection for a current reading. The first check-in after a gap sends one back-online message. Use Alerts on that phone’s menu to mute or restore these messages. The Worker keeps each device’s last poll time, alert preference and pending notification timestamp until unlink. Telegram messages are snapshots. /presence 2 refreshes the status for device 2. /alerts 2 opens its alert controls.
