param(
    [string] $Destination = (Join-Path $env:LOCALAPPDATA 'Digitrans\backups')
)

$ErrorActionPreference = 'Stop'

$dumpCommand = Get-Command mongodump -ErrorAction SilentlyContinue
if (-not $dumpCommand) {
    throw 'No se encontró mongodump. Instala MongoDB Database Tools y vuelve a ejecutar este script.'
}

$timestamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$backupDirectory = Join-Path $Destination $timestamp
New-Item -ItemType Directory -Path $backupDirectory -Force | Out-Null

$databases = @(
    @{ Name = 'Acceso'; Variable = 'ACCESO_MONGODB_URI'; Default = 'mongodb://localhost:27017/digitrans_acceso' },
    @{ Name = 'Pagos'; Variable = 'PAGOS_MONGODB_URI'; Default = 'mongodb://localhost:27017/digitrans_pagos' },
    @{ Name = 'Transporte'; Variable = 'TRANSPORTE_MONGODB_URI'; Default = 'mongodb://localhost:27017/digitrans_transporte' },
    @{ Name = 'Billetera'; Variable = 'BILLETERA_MONGODB_URI'; Default = 'mongodb://localhost:27017/digitrans_billetera' },
    @{ Name = 'RecargasMovil'; Variable = 'RECARGAS_MONGODB_URI'; Default = 'mongodb://localhost:27017/digitrans_recargas' },
    @{ Name = 'Comunicaciones'; Variable = 'COMUNICACIONES_MONGODB_URI'; Default = 'mongodb://localhost:27017/digitrans_comunicaciones' },
    @{ Name = 'Lector'; Variable = 'LECTOR_MONGODB_URI'; Default = 'mongodb://localhost:27017/digitrans_lector' }
)

foreach ($database in $databases) {
    $uri = [Environment]::GetEnvironmentVariable($database.Variable)
    if ([string]::IsNullOrWhiteSpace($uri)) {
        $uri = $database.Default
    }

    $archivePath = Join-Path $backupDirectory ($database.Name + '.archive.gz')
    Write-Host "Respaldando $($database.Name)..."
    & $dumpCommand.Source "--uri=$uri" "--archive=$archivePath" --gzip --quiet
    if ($LASTEXITCODE -ne 0) {
        throw "Falló el respaldo de $($database.Name). Los archivos previos quedan en $backupDirectory."
    }
}

Write-Host "Respaldo terminado: $backupDirectory"
