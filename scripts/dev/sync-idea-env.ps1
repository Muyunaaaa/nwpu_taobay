[CmdletBinding()]
param()
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'lib/local-dev.ps1')
$path = Join-Path $Repo '.idea/workspace.xml'
if (-not (Test-Path -LiteralPath $path)) { throw 'Open the repository root in IDEA, create your service run configurations, then close the project before syncing.' }
$null = Initialize-LocalEnv
$keys = @{}
foreach ($line in [IO.File]::ReadAllLines($EnvFile)) {
    if ($line -match '^\s*(#|$)') { continue }
    if ($line -notmatch '^\s*([A-Za-z_]\w*)\s*=\s*(.*)$') { throw 'Expected a single-line KEY=value in deploy/.env.' }
    $keys[$Matches[1]] = $true
}
$doc = New-Object System.Xml.XmlDocument
$doc.PreserveWhitespace = $true
$doc.Load($path)
$mains = @(Get-LocalServices | ForEach-Object Main)
$found = @()
foreach ($cfg in $doc.SelectNodes('//component[@name="RunManager"]/configuration')) {
    $main = $cfg.SelectSingleNode('option[@name="MAIN_CLASS_NAME" or @name="SPRING_BOOT_MAIN_CLASS"]')
    if (-not $main -or $main.GetAttribute('value') -notin $mains) { continue }
    foreach ($entry in @($cfg.SelectNodes('envs/env'))) {
        if ($keys.ContainsKey($entry.GetAttribute('name'))) { $null = $entry.ParentNode.RemoveChild($entry) }
    }
    $paths = $cfg.SelectSingleNode('option[@name="envFilePaths"]')
    if (-not $paths) {
        $paths = $cfg.AppendChild($doc.CreateElement('option'))
        $paths.SetAttribute('name', 'envFilePaths')
    }
    if (-not $paths.SelectSingleNode('option[@value="$PROJECT_DIR$/deploy/.env"]')) {
        $ref = $paths.AppendChild($doc.CreateElement('option'))
        $ref.SetAttribute('value', '$PROJECT_DIR$/deploy/.env')
    }
    $cfg.RemoveAttribute('temporary')
    $found += $main.GetAttribute('value')
}
if (-not $found.Count) { throw 'No existing local service run configurations; nothing was written.' }
$tmp = "$path.$([guid]::NewGuid()).tmp"
try {
    $doc.Save($tmp)
    [IO.File]::Replace($tmp, $path, "$path.before-env-sync.bak")
} finally { if (Test-Path -LiteralPath $tmp) { Remove-Item -LiteralPath $tmp } }
Write-Host "Updated $($found.Count) existing local run configurations. No configurations created."
foreach ($missing in $mains) { if ($missing -notin $found) { Write-Warning "No local configuration for $missing" } }
