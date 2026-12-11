[CmdletBinding()]
param([Parameter(Mandatory,Position=0)][string]$Service)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'lib/local-dev.ps1')
$services = @(Get-LocalServices)
$selected = $services | Where-Object Name -eq $Service
if (-not $selected) { throw "Unknown service. Choose: $($services.Name -join ', ')" }
$values = Initialize-LocalEnv
$key = $DbKeys[$selected.Name]
$saved = @{}
Push-Location $Backend
try {
    # Let Compose read deploy/.env without inherited password overrides.
    foreach ($name in @('MYSQL_ROOT_PASSWORD', 'USER_DB_PASSWORD', 'AUTH_DB_PASSWORD')) {
        $saved[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
        Remove-Item -LiteralPath "Env:$name" -ErrorAction SilentlyContinue
    }
    if ($key) {
        $compose = @('compose', '--env-file', $EnvFile, '-f', (Join-Path $Repo 'deploy/compose.yaml'))
        $id = & docker @compose ps -q mysql
        if ($LASTEXITCODE -ne 0) { throw 'Could not inspect MySQL. Check Docker Desktop.' }
        if ($id) {
            $deadline = (Get-Date).AddMinutes(2)
            do {
                $health = & docker inspect --format '{{.State.Health.Status}}' $id
                if ($LASTEXITCODE -ne 0 -or $health -eq 'unhealthy') { throw 'Existing MySQL is not healthy; inspect its logs.' }
                if ($health -eq 'healthy') { break }
                if ((Get-Date) -ge $deadline) { throw 'Timed out waiting for existing MySQL.' }
                Start-Sleep -Seconds 2
            } while ($true)
            Write-Host 'Reusing the running Compose MySQL.'
        } else {
            & docker @compose up -d --no-recreate --wait mysql
            if ($LASTEXITCODE -ne 0) { throw 'Could not start MySQL. Check Docker Desktop and deploy/.env.' }
        }
        [Environment]::SetEnvironmentVariable($key, $values[$key], 'Process')
    }
    & (Join-Path $Backend 'mvnw.cmd') -pl $selected.Path spring-boot:run
    if ($LASTEXITCODE -ne 0) { throw "Maven exited with code $LASTEXITCODE." }
} finally {
    foreach ($name in $saved.Keys) {
        if ($null -eq $saved[$name]) { Remove-Item -LiteralPath "Env:$name" -ErrorAction SilentlyContinue }
        else { [Environment]::SetEnvironmentVariable($name, $saved[$name], 'Process') }
    }
    Pop-Location
}
