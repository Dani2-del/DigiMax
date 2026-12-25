$ErrorActionPreference = 'Stop'

$candidates = [System.Collections.Generic.List[string]]::new()
foreach ($candidate in @($env:JAVA17_HOME, $env:JAVA_HOME, 'C:\Program Files\Java\jdk-17')) {
    if (-not [string]::IsNullOrWhiteSpace($candidate)) {
        $candidates.Add($candidate)
    }
}

$jdk17Home = $null
foreach ($candidate in $candidates | Select-Object -Unique) {
    $javaExecutable = Join-Path $candidate 'bin\java.exe'
    $releaseFile = Join-Path $candidate 'release'
    if ((Test-Path -LiteralPath $javaExecutable) -and (Test-Path -LiteralPath $releaseFile)) {
        $releaseInfo = Get-Content -LiteralPath $releaseFile -Raw
        if ($releaseInfo -match 'JAVA_VERSION="17(?:\.|"|\+)') {
            $jdk17Home = $candidate
            break
        }
    }
}

if ($null -eq $jdk17Home) {
    throw 'No se encontró un JDK 17. Configura JAVA17_HOME con la ruta de tu instalación de JDK 17.'
}

$javaBinEntry = '%JAVA_HOME%\bin'
$userPath = [Environment]::GetEnvironmentVariable('Path', 'User')
$pathEntries = @($userPath -split ';' | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
$hasJavaBin = $false
foreach ($entry in $pathEntries) {
    if ($entry.Trim().TrimEnd('\') -ieq $javaBinEntry.TrimEnd('\') -or
            $entry.Trim().TrimEnd('\') -ieq (Join-Path $jdk17Home 'bin').TrimEnd('\')) {
        $hasJavaBin = $true
        break
    }
}

[Environment]::SetEnvironmentVariable('JAVA_HOME', $jdk17Home, 'User')
if (-not $hasJavaBin) {
    $pathEntries += $javaBinEntry
    [Environment]::SetEnvironmentVariable('Path', ($pathEntries -join ';'), 'User')
}

# Apply the same settings to this PowerShell session too.
$env:JAVA_HOME = $jdk17Home
$env:Path = "$(Join-Path $jdk17Home 'bin');$env:Path"

Write-Host "JAVA_HOME permanente: $jdk17Home"
Write-Host "Java 17 añadido al Path del usuario: $(-not $hasJavaBin)"
Write-Host 'La terminal actual ya usa Java 17. Reinicia VS Code para que las demás terminales lo detecten.'
java -version
