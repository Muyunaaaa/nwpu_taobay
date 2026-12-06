param(
    [Parameter(Mandatory)][ValidateSet('init','prepare','start','status','diagnose','stop')][string]$Action,
    [switch]$RefreshImages
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
. (Join-Path $PSScriptRoot 'lib/live-sms-images.ps1')
. (Join-Path $PSScriptRoot 'lib/live-sms-local.ps1')
$savedDockerHost = $env:DOCKER_HOST
$savedDockerContext = $env:DOCKER_CONTEXT
Push-Location $repo
try {
    $file = 'deploy/.env.sms-test'
    if ($Action -eq 'init') {
        if (Test-Path -LiteralPath $file) { Write-Host "Keeping existing $file"; return }
        $keys = 'MYSQL_ROOT_PASSWORD','AUTH_DB_PASSWORD','USER_DB_PASSWORD','LEAF_DB_PASSWORD','REGISTRATION_SERVICE_TOKEN','REGISTRATION_CODE_SECRET'
        $lines = @($keys | ForEach-Object { "$_=$([guid]::NewGuid().ToString('N'))" })
        $lines += 'SMS_ACCESS_KEY_ID=','SMS_ACCESS_KEY_SECRET=','SMS_SIGN_NAME=','SMS_TEMPLATE_CODE=','SMS_TEST_PHONE='
        [IO.File]::WriteAllLines((Join-Path $repo $file), [string[]]$lines, [Text.UTF8Encoding]::new($false))
        Write-Host "Fill the five SMS fields in $file. Do not share this file."
        return
    }
    if (!(Get-Command docker -ErrorAction SilentlyContinue)) { throw 'Install Docker Desktop and enable Linux containers first.' }
    $localEndpoint = Get-SmsLocalDockerEndpoint
    # Pin every child command to the endpoint just checked; restore caller settings on exit.
    $env:DOCKER_CONTEXT = $null
    $env:DOCKER_HOST = $localEndpoint
    $daemon = Invoke-SmsDocker -Arguments @('info','--format','{{.OSType}}')
    if ($daemon.ExitCode -ne 0) { throw 'Docker is not ready. Start Docker Desktop and wait for the engine to finish starting.' }
    if (@($daemon.Output | ForEach-Object { $_.Trim() }) -cnotcontains 'linux') { throw 'Switch Docker Desktop to Linux containers.' }
    $compose = Invoke-SmsDocker -Arguments @('compose','version','--short')
    if ($compose.ExitCode -ne 0) { throw 'Docker Compose is missing. Update Docker Desktop.' }
    $composeVersion = [regex]::Match(($compose.Output -join ''), '\d+\.\d+\.\d+').Value
    if (!$composeVersion -or [version]$composeVersion -lt [version]'2.24.0') { throw 'Docker Compose 2.24 or newer is required. Update Docker Desktop.' }
    $stack = @('compose','-p','taobay-sms-test','--env-file',$file,'-f','deploy/compose.yaml','-f','deploy/compose.registration.yaml','-f','deploy/compose.sms-test.yaml')
    if ($Action -in @('status','diagnose','stop')) {
        $stack = @('compose','-p','taobay-sms-test','-f','deploy/compose.sms-lifecycle.yaml')
    }
    if ($Action -eq 'start') {
        if (!(Test-Path -LiteralPath $file)) { throw 'Run scripts/registration/live-sms-stack.ps1 init and fill the SMS fields first.' }
        $config = Invoke-SmsDocker -Arguments ($stack + @('config','--quiet'))
        if ($config.ExitCode -ne 0) { throw 'Compose configuration is incomplete. Check the required fields in deploy/.env.sms-test (do not share its contents).' }
    }
    if ($Action -in @('prepare','start')) {
        # The docker driver uses the same local image store as docker pull/tag.
        $builder = Invoke-SmsDocker -Arguments @('buildx','inspect','default')
        if ($builder.ExitCode -ne 0 -or ($builder.Output -join "`n") -notmatch '(?m)^Driver:\s+docker\s*$') {
            throw 'The local default Docker builder is required. Select the local Docker Desktop context and check docker buildx inspect default.'
        }
        foreach ($image in @('maven:3.9.11-eclipse-temurin-17','eclipse-temurin:17-jre','mysql:8.4','redis:7.4-alpine')) {
            Ensure-SmsImage -Image $image -Refresh:$RefreshImages
        }
        if ($Action -eq 'prepare') { Write-Host 'Images ready. No services started and no SMS sent.'; return }
        foreach ($script in Get-ChildItem (Join-Path $repo 'scripts/mysql/init') -Filter '*.sh') {
            if ([IO.File]::ReadAllText($script.FullName).Contains("`r")) {
                throw "Invalid Windows line endings in $($script.Name). Restore LF line endings before starting MySQL; see deploy/live-sms.md."
            }
        }
        # Pin the backend build to Java 17. No host JDK/Maven or machine-specific paths are required.
        & docker run --rm --pull never --mount "type=bind,source=$repo/backend,target=/workspace" --mount 'type=volume,source=taobay-sms-test_maven-cache,target=/root/.m2' -w /workspace maven:3.9.11-eclipse-temurin-17 mvn -B -ntp -pl 'services/auth,services/user,services/biz,gateway' -am package '-DskipTests'
        if ($LASTEXITCODE -ne 0) { throw 'Backend container build failed. Check the Maven error above and access to Maven Central.' }
        # Build separately so startup cannot silently pull from the failing primary registry again.
        & docker @stack build --builder default auth user biz gateway leaf
        if ($LASTEXITCODE -ne 0) { throw 'Image build failed. Check the error above (Leaf also needs GitHub and Maven Central).' }
        & docker @stack up -d --no-build --pull never --wait mysql redis leaf biz auth user gateway
    } elseif ($Action -eq 'status') { & docker @stack ps }
    elseif ($Action -eq 'diagnose') {
        & docker @stack ps
        if ($LASTEXITCODE -ne 0) { throw 'Could not inspect service status.' }
        $logs = Invoke-SmsDocker -Arguments ($stack + @('logs','--no-color','--tail','200','biz'))
        if ($logs.ExitCode -ne 0) { throw 'Could not read biz diagnostics.' }
        $safe = @($logs.Output | Where-Object { $_ -match 'SMS provider (API error|transport error|rejected request|accepted request):' })
        if ($safe.Count -eq 0) { Write-Host 'No recent SMS provider diagnostics. Check service health and internal communication.' }
        else { $safe | Select-Object -Last 10 | ForEach-Object { Write-Host $_ } }
        Write-Host 'Forbidden.NoPermission: grant dypns:SendSmsVerifyCode to the RAM user owning this AccessKey. See deploy/live-sms.md.'
        return
    }
    else { & docker @stack down --remove-orphans }
    if ($LASTEXITCODE -ne 0) { throw "Docker Compose failed: $Action. Check port conflicts and service health; existing data was retained." }
} finally {
    $env:DOCKER_HOST = $savedDockerHost
    $env:DOCKER_CONTEXT = $savedDockerContext
    Pop-Location
}
