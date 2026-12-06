# Offline integration tests of the real entry script. No Docker daemon or credentials used.
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../../..'))
$fixture = Join-Path ([IO.Path]::GetTempPath()) ('taobay-script-tests-' + [guid]::NewGuid().ToString('N'))
[void](New-Item -ItemType Directory -Path "$fixture/scripts/registration/lib", "$fixture/deploy")
Copy-Item "$repo/scripts/registration/live-sms-stack.ps1" "$fixture/scripts/registration"
Copy-Item "$repo/scripts/registration/lib/live-sms-images.ps1", "$repo/scripts/registration/lib/live-sms-local.ps1" "$fixture/scripts/registration/lib"
Copy-Item "$repo/deploy/compose.sms-lifecycle.yaml" "$fixture/deploy"
$savedHost = $env:DOCKER_HOST
$savedContext = $env:DOCKER_CONTEXT
$previousTestState = Get-Variable SmsStackTestState -Scope Global -ErrorAction SilentlyContinue
$global:SmsStackTestState = @{ checks = 0 }

function Assert-True($condition, $message) { if (!$condition) { throw $message } }
function Reset-Case {
    $env:DOCKER_HOST = $null; $env:DOCKER_CONTEXT = $null
    $global:SmsStackTestState.calls = [Collections.Generic.List[string]]::new()
    $global:SmsStackTestState.endpoint = 'npipe:////./pipe/dockerDesktopLinuxEngine'
    $global:SmsStackTestState.engine = 'linux'
    $global:SmsStackTestState.daemonExit = 0
    $global:SmsStackTestState.contextExit = 0
}
function docker {
    $line = $args -join ' '
    $global:SmsStackTestState.calls.Add($line)
    $global:LASTEXITCODE = 0
    if ($line -like 'context inspect*') {
        $global:LASTEXITCODE = $global:SmsStackTestState.contextExit
        'WARNING: test context warning'
        ConvertTo-Json -Compress -InputObject $global:SmsStackTestState.endpoint
        return
    }
    # Every daemon/Compose operation must use the checked local endpoint, not a context changed later.
    Assert-True (!$env:DOCKER_CONTEXT) 'Child commands must not inherit a context override'
    Assert-True ($env:DOCKER_HOST -eq $global:SmsStackTestState.endpoint) 'Endpoint must be pinned before contacting Docker'
    if ($line -like 'info*') {
        'WARNING: test Docker Desktop stderr warning'
        $global:SmsStackTestState.engine
        $global:LASTEXITCODE = $global:SmsStackTestState.daemonExit
    } elseif ($line -eq 'compose version --short') { '2.24.0' }
    elseif ($line -eq 'buildx inspect default') { 'Driver: docker' }
    elseif ($line -like 'image inspect*') { 'cached' }
    elseif ($line -like 'compose *') {
        Assert-True ($line -notmatch '--env-file|config --quiet|--volumes|(^| )-v( |$)') 'Management actions must not load secrets or delete volumes'
    } else { throw "Unexpected command: $line" }
}
function Run-Success($action) {
    $beforeHost=$env:DOCKER_HOST; $beforeContext=$env:DOCKER_CONTEXT
    & "$fixture/scripts/registration/live-sms-stack.ps1" $action
    Assert-True ($env:DOCKER_HOST -eq $beforeHost -and $env:DOCKER_CONTEXT -eq $beforeContext) 'Caller environment must be restored'
    $global:SmsStackTestState.checks++
}
function Run-Rejected($action, $pattern) {
    $beforeHost=$env:DOCKER_HOST; $beforeContext=$env:DOCKER_CONTEXT
    $errorText = $null
    try { & "$fixture/scripts/registration/live-sms-stack.ps1" $action } catch { $errorText = $_.Exception.Message }
    Assert-True ($errorText -and $errorText -like $pattern) "Expected rejection matching $pattern; got: $errorText"
    Assert-True ($env:DOCKER_HOST -eq $beforeHost -and $env:DOCKER_CONTEXT -eq $beforeContext) 'Rejected actions must restore environment'
    $global:SmsStackTestState.checks++
}
try {
    foreach ($hostValue in @('ssh://example.test', 'tcp://example.test:2376', 'tcp://127.0.0.1:2375', 'npipe:////server/pipe/docker_engine')) {
        Reset-Case; $env:DOCKER_HOST=$hostValue
        Run-Rejected 'start' '*endpoint rejected*'
        Assert-True ($global:SmsStackTestState.calls.Count -eq 0) 'Remote DOCKER_HOST must be rejected before any Docker call'
    }
    Reset-Case; $global:SmsStackTestState.endpoint='ssh://example.test'; $env:DOCKER_CONTEXT='remote-test'
    Run-Rejected 'stop' '*endpoint rejected*'
    Assert-True ($global:SmsStackTestState.calls.Count -eq 1 -and $global:SmsStackTestState.calls[0] -like 'context inspect*remote-test') 'Remote context must only be inspected locally'

    Reset-Case; $global:SmsStackTestState.endpoint='tcp://example.test:2376'
    Run-Rejected 'prepare' '*endpoint rejected*'
    Assert-True ($global:SmsStackTestState.calls.Count -eq 1) 'Saved remote context must be rejected before contacting its daemon'

    Reset-Case; $env:DOCKER_HOST='ssh://ignored.test'; $env:DOCKER_CONTEXT='desktop-linux'
    Run-Success 'prepare'
    Assert-True ($global:SmsStackTestState.calls[0] -like 'context inspect*desktop-linux') 'DOCKER_CONTEXT must take precedence over DOCKER_HOST'

    Reset-Case; $env:DOCKER_HOST=$global:SmsStackTestState.endpoint
    Run-Success 'prepare'
    Assert-True ($global:SmsStackTestState.calls[0] -like 'info*') 'Explicit local DOCKER_HOST must bypass the saved context'

    Reset-Case; $global:SmsStackTestState.endpoint='unix:///var/run/docker.sock'
    Run-Success 'prepare'

    Reset-Case; $global:SmsStackTestState.engine='windows'
    Run-Rejected 'prepare' '*Linux containers*'
    Reset-Case; $global:SmsStackTestState.daemonExit=1
    Run-Rejected 'prepare' '*Docker is not ready*'
    Reset-Case; $global:SmsStackTestState.contextExit=1
    Run-Rejected 'prepare' '*Cannot inspect*'

    Reset-Case
    Run-Success 'stop'
    Assert-True ($global:SmsStackTestState.calls[$global:SmsStackTestState.calls.Count-1] -like '*compose.sms-lifecycle.yaml down --remove-orphans') 'Stop must work with no credentials file'
    [IO.File]::WriteAllText("$fixture/deploy/.env.sms-test", 'SMS_ACCESS_KEY_ID=')
    Reset-Case
    Run-Success 'stop'
    Reset-Case
    Run-Success 'status'
    Write-Host "PASS: $($global:SmsStackTestState.checks) local-endpoint, warning, environment and secret-free lifecycle scenarios."
} finally {
    $env:DOCKER_HOST=$savedHost; $env:DOCKER_CONTEXT=$savedContext
    # Exact, unique test fixture; no repository or user data is removed.
    $resolvedFixture = [IO.Path]::GetFullPath($fixture)
    $expectedPrefix = Join-Path ([IO.Path]::GetFullPath([IO.Path]::GetTempPath())) 'taobay-script-tests-'
    if (!$resolvedFixture.StartsWith($expectedPrefix, [StringComparison]::OrdinalIgnoreCase)) { throw 'Unexpected fixture cleanup path' }
    Remove-Item -LiteralPath $resolvedFixture -Recurse -Force
    if ($previousTestState) { $global:SmsStackTestState = $previousTestState.Value } else { Remove-Variable SmsStackTestState -Scope Global }
}
