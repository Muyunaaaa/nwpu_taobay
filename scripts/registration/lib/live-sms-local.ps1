# Resolve CLI endpoint precedence without contacting a daemon or reading SMS credentials.
function Get-SmsLocalDockerEndpoint {
    if (!$env:DOCKER_CONTEXT -and $env:DOCKER_HOST) {
        $endpoint = $env:DOCKER_HOST
    } else {
        $arguments = @('context','inspect','--format','{{json .Endpoints.docker.Host}}')
        if ($env:DOCKER_CONTEXT) { $arguments += $env:DOCKER_CONTEXT }
        $context = Invoke-SmsDocker -Arguments $arguments
        if ($context.ExitCode -ne 0) { throw 'Cannot inspect the selected Docker context. Select a local Docker Desktop context.' }
        # The JSON string is a separate line; unrelated stderr warnings are not endpoint data.
        $hosts = @($context.Output | Where-Object { $_.Trim().StartsWith('"') } | ForEach-Object {
            try { $_ | ConvertFrom-Json -ErrorAction Stop } catch { }
        })
        if ($hosts.Count -ne 1 -or $hosts[0] -isnot [string]) { throw 'Cannot determine the selected Docker endpoint safely.' }
        $endpoint = $hosts[0]
    }
    # Even loopback TCP/SSH may forward to another machine. Accept local IPC only.
    $localPipe = $endpoint -cmatch '^npipe:////\./pipe/[A-Za-z0-9_.-]+$'
    $localSocket = $endpoint -cmatch '^unix:///(?!/)[^\r\n]+$'
    if (!$localPipe -and !$localSocket) {
        throw 'Remote or non-IPC Docker endpoint rejected. Select local Docker Desktop and clear remote DOCKER_HOST/DOCKER_CONTEXT overrides. No stack operations were performed.'
    }
    return $endpoint
}
