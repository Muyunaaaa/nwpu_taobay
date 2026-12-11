$Repo = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../../..'))
$Backend = Join-Path $Repo 'backend'
$EnvFile = Join-Path $Repo 'deploy/.env'
$DbKeys = @{ user = 'USER_DB_PASSWORD'; auth = 'AUTH_DB_PASSWORD' }

function Initialize-LocalEnv {
    $keys = @('MYSQL_ROOT_PASSWORD', 'USER_DB_PASSWORD', 'AUTH_DB_PASSWORD')
    if (-not [IO.File]::Exists($EnvFile)) {
        $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
        try {
            $lines = foreach ($key in $keys) {
                $bytes = New-Object byte[] 24
                $rng.GetBytes($bytes)
                "$key=$([BitConverter]::ToString($bytes).Replace('-', ''))"
            }
            # CreateNew never replaces credentials created by another invocation.
            $stream = [IO.File]::Open($EnvFile, 'CreateNew', 'Write', 'None')
            try {
                $data = [Text.Encoding]::ASCII.GetBytes(($lines -join "`n") + "`n")
                $stream.Write($data, 0, $data.Length)
            } finally { $stream.Dispose() }
        } finally { $rng.Dispose() }
    }
    $values = @{}
    foreach ($line in [IO.File]::ReadAllLines($EnvFile)) {
        if ($line -notmatch '^\s*(USER_DB_PASSWORD|AUTH_DB_PASSWORD)\s*=\s*([A-Za-z0-9]+|"[A-Za-z0-9]+"|''[A-Za-z0-9]+'')\s*(?:#.*)?$') { continue }
        $values[$Matches[1]] = $Matches[2].Trim([char]34, [char]39)
    }
    foreach ($key in $DbKeys.Values) {
        if (-not $values[$key]) { throw "Missing or invalid $key in deploy/.env; existing file was not changed." }
    }
    return $values
}

function Get-LocalServices {
    [xml]$parent = Get-Content -Raw (Join-Path $Backend 'pom.xml')
    foreach ($path in $parent.project.modules.module) {
        [xml]$pom = Get-Content -Raw (Join-Path $Backend "$path/pom.xml")
        $name = Split-Path $path -Leaf
        $main = (Get-ChildItem (Join-Path $Backend "$path/src/main/java") -Recurse -Filter '*Application.java').BaseName
        [pscustomobject]@{ Name=$name; Path=$path; Module=$pom.project.artifactId; Main="com.nwpu.taobay.$name.$main" }
    }
}
