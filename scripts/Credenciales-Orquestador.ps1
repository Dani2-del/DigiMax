param(
    [switch]$Restablecer
)

$ErrorActionPreference = 'Stop'

$usuario = [Environment]::GetEnvironmentVariable('ORQUESTADOR_USERNAME', 'User')
if ([string]::IsNullOrWhiteSpace($usuario)) {
    $usuario = 'DigitransPA'
    [Environment]::SetEnvironmentVariable('ORQUESTADOR_USERNAME', $usuario, 'User')
}

$contrasena = [Environment]::GetEnvironmentVariable('ORQUESTADOR_PASSWORD', 'User')
$generada = $false
if ($Restablecer -or [string]::IsNullOrWhiteSpace($contrasena)) {
    $bytes = New-Object byte[] 32
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    $contrasena = [BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant()
    [Environment]::SetEnvironmentVariable('ORQUESTADOR_PASSWORD', $contrasena, 'User')
    $generada = $true
}

Write-Host ''
Write-Host "Usuario:     $usuario"
Write-Host "Contrasena:  $contrasena"
if ($Restablecer) {
    Write-Host 'Clave restablecida y guardada en las variables de usuario de Windows.'
    Write-Host 'Reinicia el Orquestador para que cargue la nueva clave.'
} elseif ($generada) {
    Write-Host 'Clave generada y guardada en las variables de usuario de Windows.'
} else {
    Write-Host 'Ya habia una clave guardada; no se modifico.'
    Write-Host 'Usa Restablecer-Contrasena-Orquestador.bat para cambiarla.'
}
Write-Host ''
