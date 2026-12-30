param(
    [switch]$RestablecerCredenciales,
    [switch]$MostrarCredenciales,
    [switch]$SoloOrquestador
)

$ErrorActionPreference = 'Stop'

if ($MostrarCredenciales -and -not $RestablecerCredenciales) {
    $savedUsername = [Environment]::GetEnvironmentVariable('ORQUESTADOR_USERNAME', 'User')
    if ([string]::IsNullOrWhiteSpace($savedUsername)) { $savedUsername = 'DigitransPA' }
    $savedPassword = [Environment]::GetEnvironmentVariable('ORQUESTADOR_PASSWORD', 'User')
    if ([string]::IsNullOrWhiteSpace($savedPassword)) {
        throw 'No hay una contraseña guardada para el Orquestador. Usa -RestablecerCredenciales para crear una.'
    }
    Write-Host "Usuario del Orquestador: $savedUsername"
    Write-Host "Contraseña guardada del Orquestador: $savedPassword"
    exit 0
}

$scriptsRoot = $PSScriptRoot
$root = Split-Path -Parent $scriptsRoot
. (Join-Path $scriptsRoot 'Configurar-Java17.ps1')
. (Join-Path $scriptsRoot 'security\Initialize-JwtRuntime.ps1')
Initialize-JwtRuntime -ProjectScriptsRoot $scriptsRoot

if ($SoloOrquestador) {
    function Get-OrquestadorEnvironmentValue([string]$Name) {
        $value = [Environment]::GetEnvironmentVariable($Name, 'User')
        if ([string]::IsNullOrWhiteSpace($value)) {
            $value = [Environment]::GetEnvironmentVariable($Name, 'Process')
        }
        return $value
    }

    function Save-OrquestadorEnvironmentValue([string]$Name, [string]$Value) {
        [Environment]::SetEnvironmentVariable($Name, $Value, 'User')
        [Environment]::SetEnvironmentVariable($Name, $Value, 'Process')
    }

    $orquestadorUsername = Get-OrquestadorEnvironmentValue 'ORQUESTADOR_USERNAME'
    if ([string]::IsNullOrWhiteSpace($orquestadorUsername)) {
        $orquestadorUsername = 'DigitransPA'
    }
    Save-OrquestadorEnvironmentValue 'ORQUESTADOR_USERNAME' $orquestadorUsername

    $orquestadorPassword = Get-OrquestadorEnvironmentValue 'ORQUESTADOR_PASSWORD'
    $generatedPassword = [string]::IsNullOrWhiteSpace($orquestadorPassword)
    if ($generatedPassword) {
        $bytes = New-Object byte[] 32
        $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
        $orquestadorPassword = [Convert]::ToBase64String($bytes).TrimEnd('=').Replace('+', 'A').Replace('/', 'B')
    }
    Save-OrquestadorEnvironmentValue 'ORQUESTADOR_PASSWORD' $orquestadorPassword

    $lectorApiKey = Get-OrquestadorEnvironmentValue 'LECTOR_API_KEY'
    if ([string]::IsNullOrWhiteSpace($lectorApiKey)) {
        $lectorApiKey = [guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')
    }
    Save-OrquestadorEnvironmentValue 'LECTOR_API_KEY' $lectorApiKey

    $pagosProvider = Get-OrquestadorEnvironmentValue 'PAGOS_PROVIDER'
    if ([string]::IsNullOrWhiteSpace($pagosProvider)) {
        $pagosProvider = 'simulado'
        Write-Host 'Pagos usara el simulador local si inicias modulos desde el panel.'
    }
    Save-OrquestadorEnvironmentValue 'PAGOS_PROVIDER' $pagosProvider

    $apiToken = Get-OrquestadorEnvironmentValue 'ORQUESTADOR_API_TOKEN'
    if ([string]::IsNullOrWhiteSpace($apiToken)) {
        $bytes = New-Object byte[] 32
        $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
        $apiToken = [BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant()
    }
    Save-OrquestadorEnvironmentValue 'ORQUESTADOR_API_TOKEN' $apiToken

    if ($generatedPassword) {
        Write-Host "Usuario del Orquestador: $orquestadorUsername"
        Write-Host "Contrasena generada: $orquestadorPassword"
        Write-Host 'Guarda esta contrasena; se guardo en las variables de usuario de Windows.'
    }

    Write-Host 'Iniciando solo el Orquestador en http://localhost:8087 ...'
    Push-Location (Join-Path $root 'Orquestador')
    try {
        & .\gradlew.bat --no-daemon bootRun
        exit $LASTEXITCODE
    }
    finally {
        Pop-Location
    }
}

$requiredSecrets = @('APP_JWT_SECRET', 'MAIL_SERVICE_API_KEY', 'LECTOR_API_KEY')
$atlasDatabases = [ordered]@{
    ACCESO_MONGODB_URI = 'digitrans_acceso'
    PAGOS_MONGODB_URI = 'digitrans_pagos'
    TRANSPORTE_MONGODB_URI = 'digitrans_transporte'
    BILLETERA_MONGODB_URI = 'digitrans_billetera'
    RECARGAS_MONGODB_URI = 'digitrans_recargas'
}

function Get-AvailableEnvironmentValue([string]$Name) {
    $value = [Environment]::GetEnvironmentVariable($Name, 'Process')
    if ([string]::IsNullOrWhiteSpace($value)) {
        $value = [Environment]::GetEnvironmentVariable($Name, 'User')
    }
    return $value
}

function Save-EnvironmentValue([string]$Name, [string]$Value) {
    [Environment]::SetEnvironmentVariable($Name, $Value, 'User')
    [Environment]::SetEnvironmentVariable($Name, $Value, 'Process')
}

$pagosProvider = Get-AvailableEnvironmentValue 'PAGOS_PROVIDER'
if ([string]::IsNullOrWhiteSpace($pagosProvider)) {
    $pagosProvider = 'simulado'
    Write-Host 'Pagos usa el proveedor simulado para este arranque local.'
}
Save-EnvironmentValue 'PAGOS_PROVIDER' $pagosProvider

foreach ($name in $requiredSecrets) {
    $value = Get-AvailableEnvironmentValue $name
    if ([string]::IsNullOrWhiteSpace($value)) {
        throw "Falta la variable $name. Configúrala en las variables de entorno de Windows y vuelve a ejecutar este script."
    }
    Save-EnvironmentValue $name $value
}

foreach ($name in $atlasDatabases.Keys) {
    $value = Get-AvailableEnvironmentValue $name
    if ($name -eq 'PAGOS_MONGODB_URI' -and [string]::IsNullOrWhiteSpace($value)) {
        $accesoUri = Get-AvailableEnvironmentValue 'ACCESO_MONGODB_URI'
        if (-not [string]::IsNullOrWhiteSpace($accesoUri)) {
            $value = ([regex]'^(mongodb\+srv://[^/]+/)[^/?]+').Replace(
                $accesoUri, '${1}digitrans_pagos', 1)
        }
    }
    $database = [regex]::Escape($atlasDatabases[$name])
    if ([string]::IsNullOrWhiteSpace($value) -or $value -notmatch "^mongodb\+srv://[^/]+/$database(?:\?|$)") {
        throw "Falta una URI Atlas válida en $name. Revisa las variables de entorno de Windows."
    }
    Save-EnvironmentValue $name $value
}

$lectorUri = Get-AvailableEnvironmentValue 'LECTOR_MONGODB_URI'
if ([string]::IsNullOrWhiteSpace($lectorUri)) {
    $accesoUri = Get-AvailableEnvironmentValue 'ACCESO_MONGODB_URI'
    $lectorUri = ([regex]'^(mongodb\+srv://[^/]+/)[^/?]+').Replace(
        $accesoUri, '${1}digitrans_lector', 1)
}
if ($lectorUri -notmatch '^mongodb\+srv://[^/]+/digitrans_lector(?:\?|$)') {
    throw 'Falta una URI Atlas válida en LECTOR_MONGODB_URI.'
}
Save-EnvironmentValue 'LECTOR_MONGODB_URI' $lectorUri

$comunicacionesUri = Get-AvailableEnvironmentValue 'COMUNICACIONES_MONGODB_URI'
if ([string]::IsNullOrWhiteSpace($comunicacionesUri)) {
    $accesoUri = Get-AvailableEnvironmentValue 'ACCESO_MONGODB_URI'
    $comunicacionesUri = ([regex]'^(mongodb\+srv://[^/]+/)[^/?]+').Replace(
        $accesoUri, '${1}digitrans_comunicaciones', 1)
}
if ($comunicacionesUri -notmatch '^mongodb\+srv://[^/]+/digitrans_comunicaciones(?:\?|$)') {
    throw 'Falta una URI Atlas válida en COMUNICACIONES_MONGODB_URI.'
}
Save-EnvironmentValue 'COMUNICACIONES_MONGODB_URI' $comunicacionesUri

$securityApiKey = Get-AvailableEnvironmentValue 'ACCOUNT_SECURITY_API_KEY'
if ([string]::IsNullOrWhiteSpace($securityApiKey)) {
    $bytes = New-Object byte[] 32
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    $securityApiKey = [BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant()
}
Save-EnvironmentValue 'ACCOUNT_SECURITY_API_KEY' $securityApiKey

$pagosServiceApiKey = Get-AvailableEnvironmentValue 'PAGOS_SERVICE_API_KEY'
if ([string]::IsNullOrWhiteSpace($pagosServiceApiKey)) {
    $bytes = New-Object byte[] 32
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    $pagosServiceApiKey = [BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant()
}
Save-EnvironmentValue 'PAGOS_SERVICE_API_KEY' $pagosServiceApiKey

foreach ($name in @('GOOGLE_CLIENT_ID', 'GOOGLE_CLIENT_SECRET', 'SMTP_USERNAME', 'SMTP_PASSWORD')) {
    $value = Get-AvailableEnvironmentValue $name
    if (-not [string]::IsNullOrWhiteSpace($value)) {
        Save-EnvironmentValue $name $value
    }
}

Save-EnvironmentValue 'SPRING_PROFILES_ACTIVE' 'db-atlas'

$apiToken = Get-AvailableEnvironmentValue 'ORQUESTADOR_API_TOKEN'
if ([string]::IsNullOrWhiteSpace($apiToken)) {
    $bytes = New-Object byte[] 32
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    $apiToken = [BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant()
}
Save-EnvironmentValue 'ORQUESTADOR_API_TOKEN' $apiToken

$orquestadorUsername = [Environment]::GetEnvironmentVariable('ORQUESTADOR_USERNAME', 'User')
if ([string]::IsNullOrWhiteSpace($orquestadorUsername)) {
    $orquestadorUsername = $env:ORQUESTADOR_USERNAME
}
if ([string]::IsNullOrWhiteSpace($orquestadorUsername)) {
    $orquestadorUsername = 'DigitransPA'
}
Save-EnvironmentValue 'ORQUESTADOR_USERNAME' $orquestadorUsername
$orquestadorPassword = [Environment]::GetEnvironmentVariable('ORQUESTADOR_PASSWORD', 'User')
if ([string]::IsNullOrWhiteSpace($orquestadorPassword)) {
    $orquestadorPassword = $env:ORQUESTADOR_PASSWORD
}
$generatedOrquestadorPassword = $RestablecerCredenciales -or [string]::IsNullOrWhiteSpace($orquestadorPassword)
if ($generatedOrquestadorPassword) {
    $bytes = New-Object byte[] 32
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    $orquestadorPassword = [Convert]::ToBase64String($bytes).TrimEnd('=').Replace('+', 'A').Replace('/', 'B')
    $generatedOrquestadorPassword = $true
}
Save-EnvironmentValue 'ORQUESTADOR_PASSWORD' $orquestadorPassword
$generatedOrquestadorPassword = $generatedOrquestadorPassword -or $MostrarCredenciales

Write-Host 'Entorno configurado para MongoDB Atlas. Iniciando Orquestador y sus módulos...'
if ($generatedOrquestadorPassword) {
    Write-Host "Credenciales iniciales del Orquestador - usuario: $orquestadorUsername"
    Write-Host "Guarda esta contrasena ahora; solo se muestra al generarla: $orquestadorPassword"
}
Push-Location (Join-Path $root 'Orquestador')
try {
    & .\gradlew.bat --no-daemon bootRun
    exit $LASTEXITCODE
}
finally {
    Pop-Location
}
