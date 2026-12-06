# Shared by the live stack and its offline failure-path tests. No credentials are needed here.
function Invoke-SmsDocker {
    param([string[]]$Arguments)
    # Windows PowerShell 5.1 treats native stderr differently from PowerShell 7.
    # Inspect the exit code ourselves so a failed primary pull can reach the fallback.
    $savedPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $PSNativeCommandUseErrorActionPreference = $false
    try {
        $output = @(& docker @Arguments 2>&1 | ForEach-Object { "$_" })
        $code = $LASTEXITCODE
    } finally { $ErrorActionPreference = $savedPreference }
    return @{ ExitCode = $code; Output = $output }
}

function Ensure-SmsImage {
    param([Parameter(Mandatory)][string]$Image, [switch]$Refresh)
    $canonical = "docker.io/library/$Image"
    if (!$Refresh) {
        $cached = Invoke-SmsDocker -Arguments @('image','inspect',$canonical)
        if ($cached.ExitCode -eq 0) { Write-Host "Using cached $Image"; return }
    }
    foreach ($source in @($canonical, "public.ecr.aws/docker/library/$Image")) {
        Write-Host "Downloading $source (TLS verification enabled)..."
        $pull = Invoke-SmsDocker -Arguments @('pull', $source)
        if ($pull.ExitCode -ne 0) {
            Write-Host (($pull.Output | Select-Object -Last 3) -join [Environment]::NewLine)
            continue
        }
        if ($source -ne $canonical) {
            $tag = Invoke-SmsDocker -Arguments @('tag', $source, $canonical)
            if ($tag.ExitCode -ne 0) { throw "Downloaded $source but could not create the local $canonical tag." }
        }
        $verified = Invoke-SmsDocker -Arguments @('image','inspect',$canonical)
        if ($verified.ExitCode -ne 0) { throw "Docker reported a successful pull but $canonical is not available locally." }
        Write-Host "Ready: $Image"
        return
    }
    throw "Could not download $Image from Docker Hub or public ECR. Check Docker Desktop network/proxy/certificate settings, then retry prepare. TLS verification was not disabled."
}
