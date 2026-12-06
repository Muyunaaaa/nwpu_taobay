param([switch]$SkipSend)
$ErrorActionPreference = 'Stop'
function Invoke-RegistrationRequest {
    param([string]$Uri, [object]$Body)
    try {
        return Invoke-WebRequest -Method Post -ContentType 'application/json' -UseBasicParsing -Uri $Uri -Body $Body -TimeoutSec 20
    } catch {
        $response = $_.Exception.Response
        if (!$response) { throw 'Cannot reach the gateway. Run scripts/registration/live-sms-stack.ps1 status. The outcome may be unknown; check the phone/provider before resending.' }
        $status = [int]$response.StatusCode
        switch ($status) {
            400 { throw 'HTTP 400: check password rules, agreements and the six-digit code (expires after 10 minutes).' }
            409 { throw 'HTTP 409: this phone already has an account. No further registration SMS is needed.' }
            429 { throw 'HTTP 429: send/verification limit reached. Wait before retrying; do not repeatedly request SMS.' }
            503 { throw 'HTTP 503: a registration dependency or SMS provider failed. Run .\scripts\registration\live-sms-stack.ps1 diagnose and check deploy/live-sms.md. Do not immediately resend.' }
            default { throw "HTTP ${status}: registration request failed. Check service status; request contents are not printed." }
        }
    }
}
$phone = Read-Host 'Your configured test phone (11 digits)'
if ($phone -notmatch '^1[3-9][0-9]{9}$') { throw 'Invalid phone number' }
$root = 'http://127.0.0.1:8080'
if (!$SkipSend) {
    if ((Read-Host 'Send ONE billable SMS to this number? Type SEND') -cne 'SEND') { return }
    $sent = Invoke-RegistrationRequest -Uri "$root/mall4cloud_auth/ua/sms/send" -Body (@{ phone=$phone; purpose='REGISTER' } | ConvertTo-Json)
    if ($sent.StatusCode -ne 204) { throw "Unexpected send status: $($sent.StatusCode)" }
    Write-Host '204: accepted. Check your phone; do not resend immediately.'
} else { Write-Host 'Using a code already sent through Taobay. No new SMS will be requested.' }
$code = Read-Host 'Enter the six digits received on this phone'
if ($code -notmatch '^[0-9]{6}$') { throw 'Expected six digits' }
if ((Read-Host 'Accept the registration, privacy and membership agreements for this test account? Type YES') -cne 'YES') { return }
$secret = Read-Host 'New test password (6-20 characters, at least two character classes)' -AsSecureString
try {
    $pwdText = [System.Net.NetworkCredential]::new('', $secret).Password
    $payload = @{phone=$phone; password=$pwdText; confirmPassword=$pwdText; code=$code; agreementsAccepted=$true} | ConvertTo-Json
    $registered = Invoke-RegistrationRequest -Uri "$root/mall4cloud_user/ua/user/register" -Body ([Text.Encoding]::UTF8.GetBytes($payload))
    $result = $registered.Content | ConvertFrom-Json
    if ($registered.StatusCode -ne 201 -or $result.memberId -isnot [string] -or $result.memberId -notmatch '^[1-9][0-9]*$' -or $result.nextAction -ne 'LOGIN') { throw 'Unexpected registration response' }
    Write-Host "201: memberId=$($result.memberId), nextAction=LOGIN"
} finally {
    $secret.Dispose()
    Remove-Variable pwdText,payload,code -ErrorAction SilentlyContinue
}
