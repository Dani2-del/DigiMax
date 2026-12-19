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
    $mailApiKey = Read-SecretValue 'MAIL_SERVICE_API_KEY' 'MAIL_SERVICE_API_KEY compartida entre Acceso y Correo'
    $orchestratorUser = Get-ExistingValue 'ORQUESTADOR_USERNAME'
    if ([string]::IsNullOrWhiteSpace($orchestratorUser)) {
        $orchestratorUser = Read-Host 'Usuario de inicio de sesion del Orquestador'
    }
    $orchestratorPassword = Read-SecretValue 'ORQUESTADOR_PASSWORD' 'Contrasena de inicio de sesion del Orquestador'

    $configuration = [pscustomobject]@{
        AccessMongoUri = ConvertTo-ProtectedValue $accessUri
        AppJwtSecret = ConvertTo-ProtectedValue $jwtSecret
        MailServiceApiKey = ConvertTo-ProtectedValue $mailApiKey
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
    $accessUri = ConvertFrom-ProtectedValue $configuration.AccessMongoUri
    $databaseName = Get-DatabaseName $accessUri
    if ($databaseName -notmatch '(?i)(test|prueba|loadtest)') {
        throw 'La configuracion cifrada no apunta a una base aislada; vuelve a crearla con la opcion de reinicio del setup.'
    }

    Set-ProcessEnvironment 'ACCESO_MONGODB_URI' $accessUri
    Set-ProcessEnvironment 'APP_JWT_SECRET' (ConvertFrom-ProtectedValue $configuration.AppJwtSecret)
    Set-ProcessEnvironment 'MAIL_SERVICE_API_KEY' (ConvertFrom-ProtectedValue $configuration.MailServiceApiKey)
    Set-ProcessEnvironment 'ORQUESTADOR_USERNAME' (ConvertFrom-ProtectedValue $configuration.OrchestratorUsername)
    Set-ProcessEnvironment 'ORQUESTADOR_PASSWORD' (ConvertFrom-ProtectedValue $configuration.OrchestratorPassword)
    Set-ProcessEnvironment 'ORQUESTADOR_TESTS_ENABLED' 'true'
    Set-ProcessEnvironment 'ORQUESTADOR_TEST_ACCESS_URL' 'http://127.0.0.1:8180'
    Set-ProcessEnvironment 'ORQUESTADOR_TEST_CORREO_URL' 'http://127.0.0.1:8084'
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

    Write-Host "Iniciando Orquestador. Base aislada: $databaseName"
    Write-Host 'El laboratorio iniciara Acceso, Correo loadtest y Mailpit al pulsar Ejecutar escenario.'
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
