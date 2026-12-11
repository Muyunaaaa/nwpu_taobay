[CmdletBinding()]
param()
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'lib/local-dev.ps1')
$null = Initialize-LocalEnv
$outDir = Join-Path $Repo '.idea/runConfigurations'
[void][IO.Directory]::CreateDirectory($outDir)
foreach ($service in Get-LocalServices) {
    [xml]$config = @"
<component name="ProjectRunConfigurationManager">
  <configuration default="false" name="Taobay Local - $($service.Name)" type="Application" factoryName="Application">
    <option name="MAIN_CLASS_NAME" value="$($service.Main)" />
    <module name="$($service.Module)" />
    <option name="envFilePaths"><option value="`$PROJECT_DIR`$/deploy/.env" /></option>
    <method v="2"><option name="Make" enabled="true" /></method>
  </configuration>
</component>
"@
    $config.Save((Join-Path $outDir "Taobay_Local_$($service.Name).xml"))
}
Write-Host 'Local run configurations are ready. Open the repository root in IDEA and import backend/pom.xml.'
