$ErrorActionPreference = 'Stop'

$candidates = [System.Collections.Generic.List[string]]::new()
foreach ($candidate in @($env:JAVA17_HOME, $env:JAVA_HOME)) {
    if (-not [string]::IsNullOrWhiteSpace($candidate)) {
        $candidates.Add($candidate)
    }
}

$registryPath = 'HKLM:\SOFTWARE\JavaSoft\JDK'
if (Test-Path -LiteralPath $registryPath) {
    foreach ($key in Get-ChildItem -LiteralPath $registryPath -ErrorAction SilentlyContinue) {
        if ($key.PSChildName -match '^17(?:\.|$)') {
            $javaHome = (Get-ItemProperty -LiteralPath $key.PSPath -ErrorAction SilentlyContinue).JavaHome
            if (-not [string]::IsNullOrWhiteSpace($javaHome)) {
                $candidates.Add($javaHome)
            }
        }
    }
}

$candidates.Add('C:\Program Files\Java\jdk-17')
$jdk17Home = $null
foreach ($candidate in $candidates | Select-Object -Unique) {
    $javaExecutable = Join-Path $candidate 'bin\java.exe'
    if (-not (Test-Path -LiteralPath $javaExecutable)) {
        continue
    }

    $releaseFile = Join-Path $candidate 'release'
    if (-not (Test-Path -LiteralPath $releaseFile)) {
        continue
    }

    $releaseInfo = Get-Content -LiteralPath $releaseFile -Raw
    if ($releaseInfo -match 'JAVA_VERSION="17(?:\.|"|\+)') {
        $jdk17Home = $candidate
        break
    }
}

if ($null -eq $jdk17Home) {
    throw 'No se encontro un JDK 17. Configura JAVA17_HOME con la ruta de tu instalacion de JDK 17.'
}

$env:JAVA_HOME = $jdk17Home
$env:Path = "$(Join-Path $jdk17Home 'bin');$env:Path"
Write-Host "Usando JDK 17: $jdk17Home"
