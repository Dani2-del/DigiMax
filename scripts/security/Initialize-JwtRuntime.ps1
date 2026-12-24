function Initialize-JwtRuntime([string]$ProjectScriptsRoot, [switch]$SkipRedisCheck) {
    $scriptsRoot = $ProjectScriptsRoot
    if ([string]::IsNullOrWhiteSpace($scriptsRoot)) { throw 'Indica la carpeta scripts del proyecto.' }
    $generatorSource = Join-Path $scriptsRoot 'security\GenerateJwtKeys.java'
    if (-not (Test-Path -LiteralPath $generatorSource)) {
        throw 'No se encontró el generador local de claves RSA para JWT.'
    }

    $stateDirectory = Join-Path $env:LOCALAPPDATA 'DigiMax'
    $statePath = Join-Path $stateDirectory 'jwt-keys.xml'
    New-Item -ItemType Directory -Path $stateDirectory -Force | Out-Null
    $state = if (Test-Path -LiteralPath $statePath) { Import-Clixml -LiteralPath $statePath } else { $null }
    if ($null -eq $state -or $null -eq $state.PrivateKey -or $null -eq $state.PublicKey) {
        $temporaryDirectory = Join-Path $env:TEMP ('digitrans-jwt-' + [guid]::NewGuid().ToString('N'))
        $privatePath = Join-Path $temporaryDirectory 'jwt-private.pem'
        $publicPath = Join-Path $temporaryDirectory 'jwt-public.pem'
        New-Item -ItemType Directory -Path $temporaryDirectory -Force | Out-Null
        try {
            & java $generatorSource $privatePath $publicPath
            if ($LASTEXITCODE -ne 0 -or
                    -not (Test-Path -LiteralPath $privatePath) -or
                    -not (Test-Path -LiteralPath $publicPath)) {
                throw 'Java no pudo generar las claves RSA para JWT.'
            }
            $state = [pscustomobject]@{
                PrivateKey = ConvertTo-SecureString -String ([IO.File]::ReadAllText($privatePath)) -AsPlainText -Force
                PublicKey = ConvertTo-SecureString -String ([IO.File]::ReadAllText($publicPath)) -AsPlainText -Force
            }
            $state | Export-Clixml -LiteralPath $statePath -Force
        }
        finally {
            Remove-Item -LiteralPath $temporaryDirectory -Recurse -Force -ErrorAction SilentlyContinue
        }
    }

    $credential = [System.Net.NetworkCredential]::new('', $state.PrivateKey)
    [Environment]::SetEnvironmentVariable('APP_JWT_PRIVATE_KEY', $credential.Password, 'Process')
    $credential = [System.Net.NetworkCredential]::new('', $state.PublicKey)
    [Environment]::SetEnvironmentVariable('APP_JWT_PUBLIC_KEY', $credential.Password, 'Process')

    $redisUrl = [Environment]::GetEnvironmentVariable('REDIS_URL', 'Process')
    if ([string]::IsNullOrWhiteSpace($redisUrl)) {
        $redisUrl = [Environment]::GetEnvironmentVariable('REDIS_URL', 'User')
    }
    if ([string]::IsNullOrWhiteSpace($redisUrl)) { $redisUrl = 'redis://127.0.0.1:6379' }
    [Environment]::SetEnvironmentVariable('REDIS_URL', $redisUrl, 'Process')

    if ($SkipRedisCheck) { return }
    try {
        $redisUri = [Uri]$redisUrl
        if ($redisUri.Scheme -ne 'redis') { throw 'REDIS_URL debe usar el esquema redis://.' }
        $port = if ($redisUri.IsDefaultPort) { 6379 } else { $redisUri.Port }
        $client = [System.Net.Sockets.TcpClient]::new()
        try {
            $connection = $client.BeginConnect($redisUri.Host, $port, $null, $null)
            if (-not $connection.AsyncWaitHandle.WaitOne(500)) { throw 'timeout' }
            $client.EndConnect($connection)
            $client.ReceiveTimeout = 500
            $client.SendTimeout = 500
            $stream = $client.GetStream()
            $ping = [Text.Encoding]::ASCII.GetBytes("*1`r`n`$4`r`nPING`r`n")
            $stream.Write($ping, 0, $ping.Length)
            $reader = [IO.StreamReader]::new($stream, [Text.Encoding]::ASCII, $false, 128, $true)
            if ($reader.ReadLine() -ne '+PONG') { throw 'Redis no respondió PONG.' }
        }
        finally { $client.Dispose() }
    }
    catch {
        throw "Redis no está disponible en REDIS_URL. Inicia Redis local antes de continuar. Detalle: $($_.Exception.Message)"
    }
}
