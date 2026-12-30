# Interactive owner-only provisioning. No token in arguments, files, or console output.
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing
$form=[Windows.Forms.Form]::new()
$form.Text='TimeLens • Connect @TimeLensFamilyBot'
$form.ClientSize=[Drawing.Size]::new(530,206)
$form.StartPosition='CenterScreen'
$form.TopMost=$true
$form.Font=[Drawing.Font]::new('Segoe UI',10)
$info=[Windows.Forms.Label]::new()
$info.SetBounds(18,14,490,74)
$info.Text='Paste the token from your private @BotFather chat for @TimeLensFamilyBot. This connects Telegram to your timelens-family Cloudflare Worker. No token will be saved in the project.'
$field=[Windows.Forms.TextBox]::new()
$field.SetBounds(18,95,490,32)
$field.UseSystemPasswordChar=$true
$connect=[Windows.Forms.Button]::new()
$connect.SetBounds(350,145,158,39)
$connect.Text='Connect securely'
$connect.DialogResult='OK'
$form.Controls.AddRange(@($info,$field,$connect))
$form.AcceptButton=$connect
$form.ActiveControl=$field
if ($form.ShowDialog() -ne 'OK') { 'Cancelled';exit 1 }
$token=$field.Text.Trim()
$field.Clear()
$form.Dispose()
if ($token -notmatch '^[0-9]{5,16}:[a-zA-Z0-9_-]{30,80}$') { 'Token format invalid';exit 1 }
$base="https://api.telegram.org/bot$token"
$service='https://timelens-family.yetbuilt.workers.dev'
$stage='Checking account'
try {
  $who=npx --yes wrangler@4 whoami 2>&1 | Out-String
  if(!$env:TIMELENS_CLOUDFLARE_OWNER -or !$who.Contains('associated with the email '+$env:TIMELENS_CLOUDFLARE_OWNER+'.')) { throw 'Account mismatch' }
  $stage='Checking bot'
  $me=Invoke-RestMethod "$base/getMe" -MaximumRedirection 0
  if(!$me.ok -or $me.result.username -ne 'TimeLensFamilyBot'){throw 'Unexpected bot'}
  $stage='Checking destination'
  $health=Invoke-RestMethod "$service/health" -MaximumRedirection 0
  if($health.version -ne 1){throw 'Wrong Worker'}
  $hook=[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
  $stage='Storing Worker secrets'
  @{ TOKEN=$token; HOOK=$hook } | ConvertTo-Json -Compress | npx --yes wrangler@4 secret bulk 2>&1 | Out-Null
  if($LASTEXITCODE -ne 0){throw 'Worker secrets failed'}
  $stage='Activating webhook'
  $payload=@{
      url="$service/hook";secret_token=$hook;allowed_updates=@('message','callback_query');max_connections=8
  }
  function Set-TimeLensWebhook {
    Invoke-RestMethod "$base/setWebhook" -Method Post -MaximumRedirection 0 -ContentType 'application/json' -Body ($payload|ConvertTo-Json -Compress)
  }
  try { $result=Set-TimeLensWebhook }
  catch {
    if ($_.ErrorDetails.Message -notmatch 'Failed to resolve host') { throw }
    # Keep the original HTTPS host and certificate verification. Only override routing.
    $stage='Resolving Worker address'
    $address=[Net.Dns]::GetHostAddresses(([uri]$service).DnsSafeHost) |
        Where-Object AddressFamily -eq InterNetwork | Select-Object -First 1
    if (!$address) { throw 'No IPv4 address' }
    $payload.ip_address=$address.IPAddressToString
    $stage='Retrying webhook with resolved address'
    $result=Set-TimeLensWebhook
  }
  $check=Invoke-RestMethod "$base/getWebhookInfo" -MaximumRedirection 0
  if(!$result.ok -or $check.result.url -ne "$service/hook"){throw 'Not configured'}
  $stage='Configuring bot menu'
  $commands=@('start|Pair a child phone','kids|Choose a child','pair|Link using the code from TimeLens','today|Usage today, e.g. /today 1','apps|Top apps and visits, e.g. /apps 1','history|Usage, e.g. /history 1 2026-12-20','map|Current Google Maps link, e.g. /map 1','where|Location and accuracy, e.g. /where 1','limits|Show rules, e.g. /limits 1','status|Device state, e.g. /status 1','bonus|Set bonus minutes, e.g. /bonus 1 2 15','limit|Set daily minutes, e.g. /limit 1 2 120','pause|Pause rule today, e.g. /pause 1 2','resume|Restore rule, e.g. /resume 1 2','lock|Pause eligible apps, e.g. /lock 1 30','unlock|End break, e.g. /unlock 1','unpair|Remove child access, e.g. /unpair 1','help|Show examples','privacy|See data use')|ForEach-Object {$a=$_.Split('|');@{command=$a[0];description=$a[1]}}
  $result=Invoke-RestMethod "$base/setMyCommands" -Method Post -MaximumRedirection 0 -ContentType 'application/json' -Body (@{commands=$commands}|ConvertTo-Json -Depth 4 -Compress)
  if(!$result.ok){throw 'Not configured'}
  'Webhook verified and menu installed'
} catch {
  "Connection failed at $stage"
  exit 1
} finally { $token=$null;$base=$null;$hook=$null }
