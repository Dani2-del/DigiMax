#requires -Version 5.1
param([switch]$Reconfigurar)

$ErrorActionPreference = 'Stop'

$scriptsRoot = $PSScriptRoot
$projectRoot = Split-Path -Parent $scriptsRoot
$orchestratorDirectory = Join-Path $projectRoot 'Orquestador'
$mailpitExecutable = Join-Path $projectRoot 'mailpit-windows-amd64\mailpit.exe'
$configDirectory = Join-Path $env:LOCALAPPDATA 'DigiMax'
$configPath = Join-Path $configDirectory 'performance-lab.xml'

. (Join-Path $scriptsRoot 'Configurar-Java17.ps1')

function Get-ExistingValue([string]$Name) {
    $value = [Environment]::GetEnvironmentVariable($Name, 'Process')
    if ([string]::IsNullOrWhiteSpace($value)) {
        $value = [Environment]::GetEnvironmentVariable($Name, 'User')
    }
    return $value
}

function ConvertTo-ProtectedValue([string]$Value) {
    return ConvertTo-SecureString -String $Value -AsPlainText -Force
}

function ConvertFrom-ProtectedValue([System.Security.SecureString]$Value) {
    return [System.Net.NetworkCredential]::new('', $Value).Password
}

function Read-SecretValue([string]$Name, [string]$Prompt) {
    $value = Get-ExistingValue $Name
    if (-not [string]::IsNullOrWhiteSpace($value)) { return $value }
    $secure = Read-Host -Prompt $Prompt -AsSecureString
    if ($secure.Length -eq 0) { throw "Falta un valor para $Name." }
    return ConvertFrom-ProtectedValue $secure
}

function Get-DatabaseName([string]$Uri) {
    $match = [regex]::Match($Uri, '^mongodb(?:\+srv)?://[^/]+/([^?]*)')
    if (-not $match.Success -or [string]::IsNullOrWhiteSpace($match.Groups[1].Value)) {
        return $null
    }
    return $match.Groups[1].Value.TrimEnd('/')
}

function New-LoadtestUri([string]$SourceUri, [string]$DatabaseName) {
    if ([string]::IsNullOrWhiteSpace($SourceUri) -or
        $SourceUri -notmatch '^mongodb(?:\+srv)?://[^/]+/[^?]+(?:\?.*)?$') {
        throw "No se pudo derivar la URI aislada de $DatabaseName."
    }
    return [regex]::Replace($SourceUri, '(^mongodb(?:\+srv)?://[^/]+/)[^?]*(?=\?|$)', "`${1}$DatabaseName", 1)
}

function New-RandomApiKey {
    $bytes = New-Object byte[] 32
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    return [BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant()
}

function New-RsaJwtKeyPair {
    $generatorSource = Join-Path $scriptsRoot 'security\GenerateJwtKeys.java'
    if (-not (Test-Path -LiteralPath $generatorSource)) { throw 'No se encontro el generador de claves JWT.' }
    $temporaryDirectory = Join-Path $env:TEMP ('digitrans-jwt-' + [guid]::NewGuid().ToString('N'))
    $privatePath = Join-Path $temporaryDirectory 'jwt-private.pem'
    $publicPath = Join-Path $temporaryDirectory 'jwt-public.pem'
    New-Item -ItemType Directory -Path $temporaryDirectory -Force | Out-Null
    try {
        & java $generatorSource $privatePath $publicPath
        if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $privatePath) -or -not (Test-Path -LiteralPath $publicPath)) {
            throw 'Java no pudo generar el par RSA para JWT.'
        }
        return [pscustomobject]@{
            PrivateKey = [IO.File]::ReadAllText($privatePath)
            PublicKey = [IO.File]::ReadAllText($publicPath)
        }
    } finally {
        Remove-Item -LiteralPath $temporaryDirectory -Recurse -Force -ErrorAction SilentlyContinue
    }
}

function New-EncryptedConfiguration {
    $accessUri = Get-ExistingValue 'ACCESO_MONGODB_URI'
    if ([string]::IsNullOrWhiteSpace($accessUri)) {
        $accessUri = Read-SecretValue 'ACCESO_MONGODB_URI' `
            'URI MongoDB de Acceso (se guardara cifrada para tu usuario de Windows)'
    }

    $databaseName = Get-DatabaseName $accessUri
    if ($null -eq $databaseName) {
        throw 'La URI no contiene un nombre de base despues del host. Configura una URI con nombre de base y vuelve a ejecutar.'
    }
    if ($databaseName -notmatch '(?i)(test|prueba|loadtest)') {
        $accessUri = [regex]::Replace(
            $accessUri,
            '(^mongodb(?:\+srv)?://[^/]+/)[^?]*(?=\?|$)',
            '${1}digitrans_acceso_loadtest',
            1)
        $databaseName = Get-DatabaseName $accessUri
        Write-Host "Se usara la base aislada '$databaseName'. La URI original no se modifica en Windows."
    }
    if ($databaseName -notmatch '(?i)(test|prueba|loadtest)') {
        throw 'No se pudo validar el nombre de la base aislada de pruebas.'
    }

    $jwtSecret = Read-SecretValue 'APP_JWT_SECRET' 'APP_JWT_SECRET para iniciar Acceso de pruebas'
    $jwtKeys = New-RsaJwtKeyPair
    $mailApiKey = Read-SecretValue 'MAIL_SERVICE_API_KEY' 'MAIL_SERVICE_API_KEY compartida entre Acceso y Correo'
    $accountSecurityApiKey = Get-ExistingValue 'ACCOUNT_SECURITY_API_KEY'
    if ([string]::IsNullOrWhiteSpace($accountSecurityApiKey)) { $accountSecurityApiKey = New-RandomApiKey }
    $transportUri = Get-ExistingValue 'TRANSPORTE_MONGODB_URI'
    if ([string]::IsNullOrWhiteSpace($transportUri)) { $transportUri = $accessUri }
    $transportUri = New-LoadtestUri $transportUri 'digitrans_transporte_loadtest'
    $paymentsUri = Get-ExistingValue 'PAGOS_MONGODB_URI'
    if ([string]::IsNullOrWhiteSpace($paymentsUri)) { $paymentsUri = $accessUri }
    $paymentsUri = New-LoadtestUri $paymentsUri 'digitrans_pagos_loadtest'
    $paymentsApiKey = Get-ExistingValue 'PAGOS_SERVICE_API_KEY'
    if ([string]::IsNullOrWhiteSpace($paymentsApiKey)) { $paymentsApiKey = New-RandomApiKey }
    $walletUri = Get-ExistingValue 'BILLETERA_MONGODB_URI'
    if ([string]::IsNullOrWhiteSpace($walletUri)) { $walletUri = $accessUri }
    $walletUri = New-LoadtestUri $walletUri 'digitrans_billetera_loadtest'
    $mobileUri = Get-ExistingValue 'RECARGAS_MONGODB_URI'
    if ([string]::IsNullOrWhiteSpace($mobileUri)) { $mobileUri = $accessUri }
    $mobileUri = New-LoadtestUri $mobileUri 'digitrans_recargas_loadtest'
    $orchestratorUser = Get-ExistingValue 'ORQUESTADOR_USERNAME'
    if ([string]::IsNullOrWhiteSpace($orchestratorUser)) {
        $orchestratorUser = Read-Host 'Usuario de inicio de sesion del Orquestador'
    }
    $orchestratorPassword = Read-SecretValue 'ORQUESTADOR_PASSWORD' 'Contrasena de inicio de sesion del Orquestador'

    $configuration = [pscustomobject]@{
        AccessMongoUri = ConvertTo-ProtectedValue $accessUri
        TransportMongoUri = ConvertTo-ProtectedValue $transportUri
        PaymentsMongoUri = ConvertTo-ProtectedValue $paymentsUri
        WalletMongoUri = ConvertTo-ProtectedValue $walletUri
        MobileMongoUri = ConvertTo-ProtectedValue $mobileUri
        AppJwtSecret = ConvertTo-ProtectedValue $jwtSecret
        AppJwtPrivateKey = ConvertTo-ProtectedValue $jwtKeys.PrivateKey
        AppJwtPublicKey = ConvertTo-ProtectedValue $jwtKeys.PublicKey
        AccountSecurityApiKey = ConvertTo-ProtectedValue $accountSecurityApiKey
        MailServiceApiKey = ConvertTo-ProtectedValue $mailApiKey
        PaymentsServiceApiKey = ConvertTo-ProtectedValue $paymentsApiKey
        OrchestratorUsername = ConvertTo-ProtectedValue $orchestratorUser
        OrchestratorPassword = ConvertTo-ProtectedValue $orchestratorPassword
    }
    New-Item -ItemType Directory -Path $configDirectory -Force | Out-Null
    $configuration | Export-Clixml -LiteralPath $configPath -Force
    Write-Host "Configuracion creada y cifrada para este usuario de Windows. Base: $databaseName"
}

function Test-LocalPort([int]$Port) {
    $client = [System.Net.Sockets.TcpClient]::new()
    try {
        $pending = $client.BeginConnect('127.0.0.1', $Port, $null, $null)
        if (-not $pending.AsyncWaitHandle.WaitOne(400)) { return $false }
        $client.EndConnect($pending)
        return $client.Connected
    }
    catch { return $false }
    finally { $client.Dispose() }
}

function Set-ProcessEnvironment([string]$Name, [string]$Value) {
    [Environment]::SetEnvironmentVariable($Name, $Value, 'Process')
}

try {
    if (-not (Test-Path -LiteralPath $orchestratorDirectory)) {
        throw 'No se encontro la carpeta Orquestador en la raiz del proyecto.'
    }
    if (-not (Test-Path -LiteralPath $mailpitExecutable)) {
        throw 'Falta mailpit-windows-amd64\mailpit.exe en la raiz del proyecto.'
    }
    $k6 = Get-Command 'k6' -ErrorAction SilentlyContinue
    if ($null -eq $k6) { throw 'No se encontro k6 en PATH. Instala k6 o agrega k6.exe al PATH de Windows.' }
    if (Test-LocalPort 8087) {
        throw 'El puerto 8087 ya esta ocupado. Cierra el Orquestador anterior para iniciar con la configuracion de pruebas.'
    }

    if ($Reconfigurar -or -not (Test-Path -LiteralPath $configPath)) {
        New-EncryptedConfiguration
    }
    $configuration = Import-Clixml -LiteralPath $configPath
    if ($null -eq $configuration.AppJwtPrivateKey -or $null -eq $configuration.AppJwtPublicKey) {
        $jwtKeys = New-RsaJwtKeyPair
        $configuration | Add-Member -Force -NotePropertyName AppJwtPrivateKey -NotePropertyValue (ConvertTo-ProtectedValue $jwtKeys.PrivateKey)
        $configuration | Add-Member -Force -NotePropertyName AppJwtPublicKey -NotePropertyValue (ConvertTo-ProtectedValue $jwtKeys.PublicKey)
        $configuration | Export-Clixml -LiteralPath $configPath -Force
        Write-Host 'Se generaron las claves RSA de JWT y se guardaron cifradas para este usuario de Windows.'
    }
    $accessUri = ConvertFrom-ProtectedValue $configuration.AccessMongoUri
    $databaseName = Get-DatabaseName $accessUri
    if ($databaseName -notmatch '(?i)(test|prueba|loadtest)') {
        throw 'La configuracion cifrada no apunta a una base aislada; vuelve a crearla con la opcion de reinicio del setup.'
    }

    if (($null -eq $configuration.TransportMongoUri) -or
        ($null -eq $configuration.PaymentsMongoUri) -or
        ($null -eq $configuration.WalletMongoUri) -or
        ($null -eq $configuration.MobileMongoUri) -or
        ($null -eq $configuration.CommunicationsMongoUri) -or
        ($null -eq $configuration.PaymentsServiceApiKey)) {
        $transportUri = Get-ExistingValue 'TRANSPORTE_MONGODB_URI'
        if ([string]::IsNullOrWhiteSpace($transportUri)) { $transportUri = $accessUri }
        $paymentsUri = Get-ExistingValue 'PAGOS_MONGODB_URI'
        if ([string]::IsNullOrWhiteSpace($paymentsUri)) { $paymentsUri = $accessUri }
        $walletUri = Get-ExistingValue 'BILLETERA_MONGODB_URI'
        if ([string]::IsNullOrWhiteSpace($walletUri)) { $walletUri = $accessUri }
        $mobileUri = Get-ExistingValue 'RECARGAS_MONGODB_URI'
        if ([string]::IsNullOrWhiteSpace($mobileUri)) { $mobileUri = $accessUri }
        $communicationsUri = Get-ExistingValue 'COMUNICACIONES_MONGODB_URI'
        if ([string]::IsNullOrWhiteSpace($communicationsUri)) { $communicationsUri = $accessUri }
        $paymentsApiKey = Get-ExistingValue 'PAGOS_SERVICE_API_KEY'
        if ([string]::IsNullOrWhiteSpace($paymentsApiKey)) { $paymentsApiKey = New-RandomApiKey }
        $configuration | Add-Member -Force -NotePropertyName TransportMongoUri -NotePropertyValue (ConvertTo-ProtectedValue (New-LoadtestUri $transportUri 'digitrans_transporte_loadtest'))
        $configuration | Add-Member -Force -NotePropertyName PaymentsMongoUri -NotePropertyValue (ConvertTo-ProtectedValue (New-LoadtestUri $paymentsUri 'digitrans_pagos_loadtest'))
        $configuration | Add-Member -Force -NotePropertyName WalletMongoUri -NotePropertyValue (ConvertTo-ProtectedValue (New-LoadtestUri $walletUri 'digitrans_billetera_loadtest'))
        $configuration | Add-Member -Force -NotePropertyName MobileMongoUri -NotePropertyValue (ConvertTo-ProtectedValue (New-LoadtestUri $mobileUri 'digitrans_recargas_loadtest'))
        $configuration | Add-Member -Force -NotePropertyName CommunicationsMongoUri -NotePropertyValue (ConvertTo-ProtectedValue (New-LoadtestUri $communicationsUri 'digitrans_comunicaciones_loadtest'))
        $configuration | Add-Member -Force -NotePropertyName PaymentsServiceApiKey -NotePropertyValue (ConvertTo-ProtectedValue $paymentsApiKey)
        $configuration | Export-Clixml -LiteralPath $configPath -Force
    }

    if ($null -eq $configuration.AccountSecurityApiKey) {
        $accountSecurityApiKey = Get-ExistingValue 'ACCOUNT_SECURITY_API_KEY'
        if ([string]::IsNullOrWhiteSpace($accountSecurityApiKey)) { $accountSecurityApiKey = New-RandomApiKey }
        $configuration | Add-Member -Force -NotePropertyName AccountSecurityApiKey -NotePropertyValue (ConvertTo-ProtectedValue $accountSecurityApiKey)
        $configuration | Export-Clixml -LiteralPath $configPath -Force
    }

    $transportUri = if ($null -ne $configuration.TransportMongoUri) { ConvertFrom-ProtectedValue $configuration.TransportMongoUri } else { $accessUri }
    $paymentsUri = if ($null -ne $configuration.PaymentsMongoUri) { ConvertFrom-ProtectedValue $configuration.PaymentsMongoUri } else { $accessUri }
    $walletUri = if ($null -ne $configuration.WalletMongoUri) { ConvertFrom-ProtectedValue $configuration.WalletMongoUri } else { $accessUri }
    $mobileUri = if ($null -ne $configuration.MobileMongoUri) { ConvertFrom-ProtectedValue $configuration.MobileMongoUri } else { $accessUri }
    $communicationsUri = if ($null -ne $configuration.CommunicationsMongoUri) { ConvertFrom-ProtectedValue $configuration.CommunicationsMongoUri } else { $accessUri }
    if ([string]::IsNullOrWhiteSpace($transportUri) -or $transportUri -notmatch '^mongodb(?:\+srv)?://[^/]+/[^?]+(?:\?.*)?$') { $transportUri = $accessUri }
    if ([string]::IsNullOrWhiteSpace($paymentsUri) -or $paymentsUri -notmatch '^mongodb(?:\+srv)?://[^/]+/[^?]+(?:\?.*)?$') { $paymentsUri = $accessUri }
    if ([string]::IsNullOrWhiteSpace($walletUri) -or $walletUri -notmatch '^mongodb(?:\+srv)?://[^/]+/[^?]+(?:\?.*)?$') { $walletUri = $accessUri }
    if ([string]::IsNullOrWhiteSpace($mobileUri) -or $mobileUri -notmatch '^mongodb(?:\+srv)?://[^/]+/[^?]+(?:\?.*)?$') { $mobileUri = $accessUri }
    if ([string]::IsNullOrWhiteSpace($communicationsUri) -or $communicationsUri -notmatch '^mongodb(?:\+srv)?://[^/]+/[^?]+(?:\?.*)?$') { $communicationsUri = $accessUri }
    $transportUri = New-LoadtestUri $transportUri 'digitrans_transporte_loadtest'
    $paymentsUri = New-LoadtestUri $paymentsUri 'digitrans_pagos_loadtest'
    $walletUri = New-LoadtestUri $walletUri 'digitrans_billetera_loadtest'
    $mobileUri = New-LoadtestUri $mobileUri 'digitrans_recargas_loadtest'
    $communicationsUri = New-LoadtestUri $communicationsUri 'digitrans_comunicaciones_loadtest'
    $paymentsApiKey = if ($null -ne $configuration.PaymentsServiceApiKey) { ConvertFrom-ProtectedValue $configuration.PaymentsServiceApiKey } else { $null }
    if ([string]::IsNullOrWhiteSpace($paymentsApiKey) -or $paymentsApiKey.Length -lt 32) { $paymentsApiKey = New-RandomApiKey }
    $configuration | Add-Member -Force -NotePropertyName TransportMongoUri -NotePropertyValue (ConvertTo-ProtectedValue $transportUri)
    $configuration | Add-Member -Force -NotePropertyName PaymentsMongoUri -NotePropertyValue (ConvertTo-ProtectedValue $paymentsUri)
    $configuration | Add-Member -Force -NotePropertyName WalletMongoUri -NotePropertyValue (ConvertTo-ProtectedValue $walletUri)
    $configuration | Add-Member -Force -NotePropertyName MobileMongoUri -NotePropertyValue (ConvertTo-ProtectedValue $mobileUri)
    $configuration | Add-Member -Force -NotePropertyName CommunicationsMongoUri -NotePropertyValue (ConvertTo-ProtectedValue $communicationsUri)
    $configuration | Add-Member -Force -NotePropertyName PaymentsServiceApiKey -NotePropertyValue (ConvertTo-ProtectedValue $paymentsApiKey)
    $configuration | Export-Clixml -LiteralPath $configPath -Force

    Set-ProcessEnvironment 'ACCESO_MONGODB_URI' $accessUri
    Set-ProcessEnvironment 'TRANSPORTE_MONGODB_URI' $transportUri
    Set-ProcessEnvironment 'PAGOS_MONGODB_URI' $paymentsUri
    Set-ProcessEnvironment 'BILLETERA_MONGODB_URI' $walletUri
    Set-ProcessEnvironment 'RECARGAS_MONGODB_URI' $mobileUri
    Set-ProcessEnvironment 'COMUNICACIONES_MONGODB_URI' $communicationsUri
    Set-ProcessEnvironment 'PAGOS_SERVICE_API_KEY' $paymentsApiKey
    Set-ProcessEnvironment 'APP_JWT_SECRET' (ConvertFrom-ProtectedValue $configuration.AppJwtSecret)
    Set-ProcessEnvironment 'APP_JWT_PRIVATE_KEY' (ConvertFrom-ProtectedValue $configuration.AppJwtPrivateKey)
    Set-ProcessEnvironment 'APP_JWT_PUBLIC_KEY' (ConvertFrom-ProtectedValue $configuration.AppJwtPublicKey)
    Set-ProcessEnvironment 'REDIS_URL' (Get-ExistingValue 'REDIS_URL')
    if ([string]::IsNullOrWhiteSpace($env:REDIS_URL)) { Set-ProcessEnvironment 'REDIS_URL' 'redis://127.0.0.1:6379' }
    Set-ProcessEnvironment 'ACCOUNT_SECURITY_API_KEY' (ConvertFrom-ProtectedValue $configuration.AccountSecurityApiKey)
    Set-ProcessEnvironment 'MAIL_SERVICE_API_KEY' (ConvertFrom-ProtectedValue $configuration.MailServiceApiKey)
    Set-ProcessEnvironment 'ORQUESTADOR_USERNAME' (ConvertFrom-ProtectedValue $configuration.OrchestratorUsername)
    Set-ProcessEnvironment 'ORQUESTADOR_PASSWORD' (ConvertFrom-ProtectedValue $configuration.OrchestratorPassword)
    Set-ProcessEnvironment 'ORQUESTADOR_TESTS_ENABLED' 'true'
    Set-ProcessEnvironment 'ORQUESTADOR_TEST_ACCESS_URL' 'http://127.0.0.1:8180'
    Set-ProcessEnvironment 'ORQUESTADOR_TEST_CORREO_URL' 'http://127.0.0.1:8084'
    Set-ProcessEnvironment 'ORQUESTADOR_TEST_COMMUNICATIONS_URL' 'http://127.0.0.1:8189'
    Set-ProcessEnvironment 'ORQUESTADOR_MAILPIT_URL' 'http://127.0.0.1:8025'
    Set-ProcessEnvironment 'MAILPIT_EXECUTABLE' $mailpitExecutable
    Set-ProcessEnvironment 'K6_EXECUTABLE' $k6.Source

    $browserJob = Start-Job -ArgumentList 'http://127.0.0.1:8087/login.html' -ScriptBlock {
        param($url)
        for ($attempt = 0; $attempt -lt 120; $attempt++) {
            try {
                $response = Invoke-WebRequest -Uri $url -UseBasicParsing -TimeoutSec 2
                if ($response.StatusCode -eq 200) {
                    Start-Process $url
                    return
                }
            }
            catch { Start-Sleep -Seconds 1 }
        }
    }

    Write-Host "Iniciando Orquestador. Base aislada de Acceso: $databaseName"
    if (-not (Test-LocalPort 6379)) {
        throw 'Redis no responde en 127.0.0.1:6379. Inicia un servidor Redis compatible antes de abrir el laboratorio.'
    }
    Write-Host 'El laboratorio iniciara Acceso, Correo/Mailpit, Transporte, Pagos, Billetera, Recargas Moviles, Lector y Seguridad aislados al ejecutar escenarios.'
    Push-Location $orchestratorDirectory
    try {
        & .\gradlew.bat --no-daemon bootRun
        if ($LASTEXITCODE -ne 0) { throw "Orquestador termino con codigo $LASTEXITCODE." }
    }
    finally { Pop-Location }
}
catch {
    Write-Error $_
    exit 1
}
