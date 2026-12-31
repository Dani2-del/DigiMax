param(
    [ValidateSet('local', 'atlas')]
    [string]$DatabaseProfile
)

$ErrorActionPreference = 'Stop'

$mongoDatabases = [ordered]@{
    ACCESO_MONGODB_URI = 'digitrans_acceso'
    PAGOS_MONGODB_URI = 'digitrans_pagos'
    TRANSPORTE_MONGODB_URI = 'digitrans_transporte'
    BILLETERA_MONGODB_URI = 'digitrans_billetera'
    LECTOR_MONGODB_URI = 'digitrans_lector'
    RECARGAS_MONGODB_URI = 'digitrans_recargas'
    STREAMING_MONGODB_URI = 'digitrans_streaming'
    JUEGOS_MONGODB_URI = 'digitrans_juegos'
    COMUNICACIONES_MONGODB_URI = 'digitrans_comunicaciones'
}

$services = @(
    @{
        Name = 'Acceso'
        Port = 8080
        MainClass = 'com.Servicio.Acceso.AccesoApplication'
        Folder = 'Acceso'
        Command = '.\gradlew.bat --no-daemon bootRun'
    },
    @{
        Name = 'Pagos'
        Port = 8085
        MainClass = 'com.Servicio.Pagos.PagosApplication'
        Folder = 'Pagos'
        Command = '.\gradlew.bat --no-daemon bootRun'
    },
    @{
        Name = 'Billetera'
        Port = 8082
        MainClass = 'com.Servicio.Billetera.BilleteraApplication'
        Folder = 'Billetera'
        Command = '.\gradlew.bat --no-daemon bootRun'
    },
    @{
        Name = 'Transporte'
        Port = 8081
        MainClass = 'com.transcaribe.transcaribe.DigitransMaxApplication'
        Folder = 'Transporte'
        Command = '.\gradlew.bat --no-daemon bootRun'
    },
    @{
        Name = 'Lector'
        Port = 8086
        MainClass = 'com.Servicio.Lector.LectorApplication'
        Folder = 'Lector'
        Command = '.\gradlew.bat --no-daemon bootRun'
    },
    @{
        Name = 'RecargasMovil'
        Port = 8083
        MainClass = 'com.Servicio.RecargasMovil.RecargasMovilApplication'
        Folder = 'RecargasMovil'
        Command = '.\gradlew.bat --no-daemon bootRun'
    },
    @{
        Name = 'Correo'
        Port = 8084
        MainClass = 'com.Servicio.Correo.CorreoApplication'
        Folder = 'Correo'
        Command = '.\gradlew.bat --no-daemon bootRun'
    },
    @{
        Name = 'Seguridad'
        Port = 8088
        MainClass = 'com.seguridad.seguridad.SeguridadApplication'
        Folder = 'Seguridad/seguridad'
        Command = '.\gradlew.bat --no-daemon bootRun'
    },
    @{
        Name = 'Comunicaciones'
        Port = 8089
        MainClass = 'com.Servicio.Comunicaciones.ComunicacionesApplication'
        Folder = 'Comunicaciones'
        Command = '.\gradlew.bat --no-daemon bootRun'
    },
    @{
        Name = 'Transferencia'
        Port = 8090
        MainClass = 'com.Transferencia.Transferencia.TransferenciaApplication'
        Folder = 'Transferencia/Transferencia'
        Command = '.\gradlew.bat --no-daemon bootRun'
    },
    @{
        Name = 'Streaming'
        Port = 8091
        MainClass = 'com.Streaming.Streaming.StreamingApplication'
        Folder = 'Streaming/Streaming'
        Command = '.\gradlew.bat --no-daemon bootRun'
    },
    @{
        Name = 'Juegos'
        Port = 8092
        MainClass = 'com.Juegos.Juegos.JuegosApplication'
        Folder = 'Juegos/Juegos'
        Command = '.\gradlew.bat --no-daemon bootRun'
    }
)

function Get-PortOwners([int]$Port) {
    $connections = @(Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue)
    foreach ($processId in @($connections | Select-Object -ExpandProperty OwningProcess -Unique)) {
        if ($processId) {
            Get-CimInstance Win32_Process -Filter "ProcessId = $processId" -ErrorAction SilentlyContinue
        }
    }
}

function Test-LocalPort([int]$Port) {
    $client = New-Object System.Net.Sockets.TcpClient
    try {
        $pending = $client.BeginConnect('127.0.0.1', $Port, $null, $null)
        if (-not $pending.AsyncWaitHandle.WaitOne(500)) {
            return $false
        }
        $client.EndConnect($pending)
        return $client.Connected
    }
    catch {
        return $false
    }
    finally {
        $client.Close()
    }
}

function Wait-ForPort([int]$Port, [int]$TimeoutSeconds = 120) {
    for ($attempt = 0; $attempt -lt $TimeoutSeconds; $attempt++) {
        if (Test-LocalPort -Port $Port) {
            return
        }
        Start-Sleep -Seconds 1
    }
    throw "El servicio no abrió el puerto $Port en $TimeoutSeconds segundos. Revisa la terminal que se abrió."
}

function Wait-ForPortFree([int]$Port, [int]$TimeoutSeconds = 15) {
    for ($attempt = 0; $attempt -lt $TimeoutSeconds; $attempt++) {
        if (-not (Test-LocalPort -Port $Port)) {
            return
        }
        Start-Sleep -Seconds 1
    }
    throw "El puerto $Port continúa ocupado después de cerrar la instancia anterior."
}

try {
    if ([string]::IsNullOrWhiteSpace($DatabaseProfile)) {
        Write-Host 'Selecciona la base de datos para iniciar DigiMAX:'
        Write-Host '  1. Local (localhost:27017)'
        Write-Host '  2. Atlas'
        $selection = (Read-Host 'Elige 1 o 2').Trim()
        switch ($selection) {
            '1' { $DatabaseProfile = 'local' }
            '2' { $DatabaseProfile = 'atlas' }
            default { throw 'Opción inválida. Ejecuta el .bat y elige 1 o 2.' }
        }
    }

    $scriptsRoot = $PSScriptRoot
    $root = Split-Path -Parent $scriptsRoot
    . (Join-Path $scriptsRoot 'Configurar-Java17.ps1')
    . (Join-Path $scriptsRoot 'security\Initialize-JwtRuntime.ps1')
    Initialize-JwtRuntime -ProjectScriptsRoot $scriptsRoot
    $jwtSecret = $env:APP_JWT_SECRET
    if ([string]::IsNullOrWhiteSpace($jwtSecret)) {
        $jwtSecret = [Environment]::GetEnvironmentVariable('APP_JWT_SECRET', 'User')
    }
    if ([string]::IsNullOrWhiteSpace($jwtSecret)) {
        throw 'No está configurado APP_JWT_SECRET en las variables de entorno de tu usuario.'
    }
    $env:APP_JWT_SECRET = $jwtSecret
    $mailApiKey = $env:MAIL_SERVICE_API_KEY
    if ([string]::IsNullOrWhiteSpace($mailApiKey)) {
        $mailApiKey = [Environment]::GetEnvironmentVariable('MAIL_SERVICE_API_KEY', 'User')
    }
    if ([string]::IsNullOrWhiteSpace($mailApiKey)) {
        throw 'No está configurado MAIL_SERVICE_API_KEY en las variables de entorno de tu usuario.'
    }
    $env:MAIL_SERVICE_API_KEY = $mailApiKey

    # Keep a stable key between full launches and individual module restarts.
    $lectorApiKey = [Environment]::GetEnvironmentVariable('LECTOR_API_KEY', 'User')
    if ([string]::IsNullOrWhiteSpace($lectorApiKey)) {
        $lectorApiKey = $env:LECTOR_API_KEY
    }
    if ([string]::IsNullOrWhiteSpace($lectorApiKey)) {
        $lectorApiKey = [guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')
        [Environment]::SetEnvironmentVariable('LECTOR_API_KEY', $lectorApiKey, 'User')
    }
    $env:LECTOR_API_KEY = $lectorApiKey
    $pagosServiceApiKey = [Environment]::GetEnvironmentVariable('PAGOS_SERVICE_API_KEY', 'User')
    if ([string]::IsNullOrWhiteSpace($pagosServiceApiKey)) {
        $pagosServiceApiKey = $env:PAGOS_SERVICE_API_KEY
    }
    if ([string]::IsNullOrWhiteSpace($pagosServiceApiKey)) {
        $bytes = New-Object byte[] 32
        $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
        $pagosServiceApiKey = [BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant()
        [Environment]::SetEnvironmentVariable('PAGOS_SERVICE_API_KEY', $pagosServiceApiKey, 'User')
    }
    $env:PAGOS_SERVICE_API_KEY = $pagosServiceApiKey
    $securityApiKey = [Environment]::GetEnvironmentVariable('ACCOUNT_SECURITY_API_KEY', 'User')
    if ([string]::IsNullOrWhiteSpace($securityApiKey)) {
        $securityApiKey = $env:ACCOUNT_SECURITY_API_KEY
    }
    if ([string]::IsNullOrWhiteSpace($securityApiKey)) {
        $bytes = New-Object byte[] 32
        $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
        $securityApiKey = [BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant()
        [Environment]::SetEnvironmentVariable('ACCOUNT_SECURITY_API_KEY', $securityApiKey, 'User')
    }
    $env:ACCOUNT_SECURITY_API_KEY = $securityApiKey
    $env:LECTOR_BASE_URL = 'http://localhost:8086'

    $env:SPRING_PROFILES_ACTIVE = "db-$DatabaseProfile"
    if ([string]::IsNullOrWhiteSpace($env:PAGOS_PROVIDER)) {
        $env:PAGOS_PROVIDER = 'simulado'
        Write-Host 'Pagos usa el proveedor simulado para este arranque local.'
    }
    if ($DatabaseProfile -eq 'atlas') {
        foreach ($variable in $mongoDatabases.Keys) {
            $uri = [Environment]::GetEnvironmentVariable($variable, 'User')
            if ([string]::IsNullOrWhiteSpace($uri)) {
                $uri = [Environment]::GetEnvironmentVariable($variable, 'Process')
            }
            if ($variable -eq 'LECTOR_MONGODB_URI' -and [string]::IsNullOrWhiteSpace($uri)) {
                $accessUri = [Environment]::GetEnvironmentVariable('ACCESO_MONGODB_URI', 'Process')
                if ([string]::IsNullOrWhiteSpace($accessUri)) {
                    $accessUri = [Environment]::GetEnvironmentVariable('ACCESO_MONGODB_URI', 'User')
                }
                if (-not [string]::IsNullOrWhiteSpace($accessUri)) {
                    $uri = ([regex]'^(mongodb\+srv://[^/]+/)[^/?]+').Replace(
                        $accessUri, '${1}digitrans_lector', 1)
                }
            }
            if ($variable -eq 'PAGOS_MONGODB_URI' -and [string]::IsNullOrWhiteSpace($uri)) {
                $accessUri = [Environment]::GetEnvironmentVariable('ACCESO_MONGODB_URI', 'Process')
                if ([string]::IsNullOrWhiteSpace($accessUri)) {
                    $accessUri = [Environment]::GetEnvironmentVariable('ACCESO_MONGODB_URI', 'User')
                }
                if (-not [string]::IsNullOrWhiteSpace($accessUri)) {
                    $uri = ([regex]'^(mongodb\+srv://[^/]+/)[^/?]+').Replace(
                        $accessUri, '${1}digitrans_pagos', 1)
                }
            }
            if ($variable -eq 'COMUNICACIONES_MONGODB_URI' -and [string]::IsNullOrWhiteSpace($uri)) {
                $accessUri = [Environment]::GetEnvironmentVariable('ACCESO_MONGODB_URI', 'Process')
                if ([string]::IsNullOrWhiteSpace($accessUri)) {
                    $accessUri = [Environment]::GetEnvironmentVariable('ACCESO_MONGODB_URI', 'User')
                }
                if (-not [string]::IsNullOrWhiteSpace($accessUri)) {
                    $uri = ([regex]'^(mongodb\+srv://[^/]+/)[^/?]+').Replace(
                        $accessUri, '${1}digitrans_comunicaciones', 1)
                }
            }
            if ($variable -eq 'STREAMING_MONGODB_URI' -and [string]::IsNullOrWhiteSpace($uri)) {
                $accessUri = [Environment]::GetEnvironmentVariable('ACCESO_MONGODB_URI', 'Process')
                if ([string]::IsNullOrWhiteSpace($accessUri)) {
                    $accessUri = [Environment]::GetEnvironmentVariable('ACCESO_MONGODB_URI', 'User')
                }
                if (-not [string]::IsNullOrWhiteSpace($accessUri)) {
                    $uri = ([regex]'^(mongodb\+srv://[^/]+/)[^/?]+').Replace(
                        $accessUri, '${1}digitrans_streaming', 1)
                }
            }
            $expectedDatabase = [regex]::Escape($mongoDatabases[$variable])
            $atlasUriPattern = "^mongodb\+srv://[^/]+/$expectedDatabase(?:\?|$)"
            if ([string]::IsNullOrWhiteSpace($uri) -or $uri -notmatch $atlasUriPattern) {
                throw "No está configurada una URI Atlas válida para $variable. Configúrala en las variables de usuario y vuelve a abrir la terminal."
            }
            [Environment]::SetEnvironmentVariable($variable, $uri, 'Process')
        }
    } else {
        foreach ($variable in $mongoDatabases.Keys) {
            Remove-Item -Path "Env:\$variable" -ErrorAction SilentlyContinue
        }
    }

    foreach ($service in $services) {
        $owners = @(Get-PortOwners -Port $service.Port)
        foreach ($owner in $owners) {
            if ($owner.CommandLine -notmatch [regex]::Escape($service.MainClass)) {
                throw "El puerto $($service.Port) de $($service.Name) está ocupado por otro proceso (PID $($owner.ProcessId)). No se cerró."
            }
        }
    }

    foreach ($service in $services) {
        $owners = @(Get-PortOwners -Port $service.Port)
        foreach ($owner in $owners) {
            Write-Host "Cerrando instancia anterior de $($service.Name) (PID $($owner.ProcessId), puerto $($service.Port))..."
            Stop-Process -Id $owner.ProcessId -Force
        }
        if ($owners.Count -gt 0) {
            Wait-ForPortFree -Port $service.Port
        }
    }

    foreach ($service in $services) {
        $projectPath = Join-Path $root $service.Folder
        if (-not (Test-Path -LiteralPath $projectPath)) {
            throw "No se encontró la carpeta del módulo $($service.Name): $projectPath"
        }

        $command = "Set-Location -LiteralPath '$projectPath'; $($service.Command)"
        Write-Host "Iniciando $($service.Name) en el puerto $($service.Port)..."
        Start-Process -FilePath 'powershell.exe' `
            -ArgumentList @('-NoExit', '-Command', $command) `
            -WorkingDirectory $projectPath
        Wait-ForPort -Port $service.Port
        Write-Host "$($service.Name) está escuchando en el puerto $($service.Port)."
    }

    # Modelo predictivo: publica las predicciones con la misma base que el perfil elegido.
    # No detiene el arranque: si falla, solo muestra una advertencia.
    $carpetaModelo = $env:DIGITRANS_MODELO
    if ([string]::IsNullOrWhiteSpace($carpetaModelo)) {
        $carpetaModelo = Join-Path (Split-Path -Parent $root) 'modelo_digitrans'
    }
    $scriptModelo = Join-Path $carpetaModelo 'publicar_predicciones.py'
    if (Test-Path -LiteralPath $scriptModelo) {
        if ($DatabaseProfile -eq 'atlas') {
            $uriModelo = [Environment]::GetEnvironmentVariable('ACCESO_MONGODB_URI', 'Process')
        }
        else {
            $uriModelo = 'mongodb://localhost:27017'
        }
        $uriAnterior = $env:MONGO_URI
        $env:MONGO_URI = $uriModelo
        Write-Host "Publicando predicciones del modelo predictivo ($DatabaseProfile)..."
        try {
            Push-Location -LiteralPath $carpetaModelo
            python publicar_predicciones.py
            if ($LASTEXITCODE -ne 0) {
                Write-Warning 'El modelo predictivo no se publicó. Revisa el mensaje anterior.'
            }
        }
        catch {
            Write-Warning "No se pudo ejecutar el modelo predictivo: $($_.Exception.Message)"
        }
        finally {
            Pop-Location
            $env:MONGO_URI = $uriAnterior
        }
    }
    else {
        Write-Warning "No se encontró publicar_predicciones.py en $carpetaModelo. Se omite el modelo predictivo."
    }

    Write-Host "Los doce módulos están iniciados usando MongoDB $DatabaseProfile."
}
catch {
    Write-Error $_
    exit 1
}
