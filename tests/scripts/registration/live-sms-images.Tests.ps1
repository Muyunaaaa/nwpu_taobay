# Run with Windows PowerShell 5.1 or PowerShell 7; no Docker, network or secrets required.
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../../..'))
. (Join-Path $repo 'scripts/registration/lib/live-sms-images.ps1')

function Invoke-SmsDocker {
    param([string[]]$Arguments)
    $script:calls.Add(($Arguments -join ' '))
    if ($Arguments[0] -eq 'image') {
        if ($script:cached -or $script:available) { return @{ExitCode=0;Output=@('image')} }
        return @{ExitCode=1;Output=@('missing')}
    }
    if ($Arguments[0] -eq 'pull') {
        $ok = if ($Arguments[1].StartsWith('public.ecr.aws/')) { $script:mirrorOk } else { $script:primaryOk }
        if ($ok) {
            if ($Arguments[1].StartsWith('docker.io/')) { $script:available = $true }
            return @{ExitCode=0;Output=@('downloaded')}
        }
        return @{ExitCode=1;Output=@('test: certificate failure')}
    }
    if ($Arguments[0] -eq 'tag') {
        if ($script:tagOk) { $script:available = $true; return @{ExitCode=0;Output=@()} }
        return @{ExitCode=1;Output=@('test: tag failure')}
    }
    throw 'Unexpected Docker operation'
}
function Reset-Case {
    $script:calls = [Collections.Generic.List[string]]::new()
    $script:cached=$false; $script:available=$false; $script:primaryOk=$false; $script:mirrorOk=$false; $script:tagOk=$true
}
function Assert-True($condition, $message) { if (!$condition) { throw $message } }
function Assert-Fails($action, $pattern) {
    $caught = $null
    try { & $action } catch { $caught = $_.Exception.Message }
    Assert-True ($caught -and $caught -like $pattern) "Expected failure matching $pattern"
}
$image = 'maven:3.9.11-eclipse-temurin-17'
Reset-Case
$script:cached=$true
Ensure-SmsImage $image
Assert-True ($calls.Count -eq 1) 'Cached image must not access the network'

Reset-Case
$script:primaryOk=$true
Ensure-SmsImage $image
Assert-True ($calls.Count -eq 3 -and $available) 'Primary pull should populate the local image'

Reset-Case
$script:mirrorOk=$true
Ensure-SmsImage $image
Assert-True ($calls.Contains("tag public.ecr.aws/docker/library/$image docker.io/library/$image")) 'Fallback must preserve the canonical tag used in Dockerfiles'
Assert-True $available 'Fallback image must be inspected before success'

Reset-Case
Assert-Fails { Ensure-SmsImage $image } '*Docker Hub or public ECR*'
Assert-True ($calls.Count -eq 3) 'Both failures must terminate without a build or startup'

Reset-Case
$script:mirrorOk=$true; $script:tagOk=$false
Assert-Fails { Ensure-SmsImage $image } '*could not create*'

Reset-Case
$script:cached=$true; $script:primaryOk=$true
Ensure-SmsImage $image -Refresh
Assert-True ($calls[0] -eq "pull docker.io/library/$image") 'Refresh must exercise the registry even if an image is cached'
Write-Host 'PASS: six image-cache, download and failure scenarios.'
