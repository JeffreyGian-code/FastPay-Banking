@echo off
setlocal
set "FASTPAY_LAUNCHER_PATH=%~f0"
powershell.exe -NoLogo -NoProfile -Command "$parts = (Get-Content -Raw -LiteralPath $env:FASTPAY_LAUNCHER_PATH) -split '(?m)^:powershell\r?\n', 2; & ([scriptblock]::Create($parts[1]))"
exit /b %errorlevel%

:powershell
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath (Split-Path -Parent $env:FASTPAY_LAUNCHER_PATH)

function Test-FastPay {
    try {
        $health = Invoke-RestMethod "$baseUrl/actuator/health/readiness" -UseBasicParsing -TimeoutSec 2
        if ($health.status -ne 'UP') { return $false }

        $page = Invoke-WebRequest $consoleUrl -UseBasicParsing -TimeoutSec 2
        return $page.Content.Contains('<title>Developer Console | FastPay</title>')
    } catch {
        return $false
    }
}

function Open-DeveloperConsole {
    Write-Host "FastPay developer console: $consoleUrl"
    try {
        Start-Process $consoleUrl
    } catch {
        Write-Warning 'The default browser could not be started. Open the URL above manually.'
    }
}

function Test-DockerEngine {
    # Use the exit code so an unavailable engine does not interrupt the retry loop.
    $ErrorActionPreference = 'Continue'
    & $docker info --format '{{.ServerVersion}}' 2>$null | Out-Null
    return $LASTEXITCODE -eq 0
}

try {
    if (-not (Test-Path -LiteralPath '.env')) {
        $settings = Get-Content -Raw -LiteralPath '.env.example'
        $settings = $settings -replace '(?m)^MYSQL_PASSWORD=(?=\r?$)', ('MYSQL_PASSWORD=' + [guid]::NewGuid().ToString('N'))
        $settings = $settings -replace '(?m)^MYSQL_ROOT_PASSWORD=(?=\r?$)', ('MYSQL_ROOT_PASSWORD=' + [guid]::NewGuid().ToString('N'))
        Set-Content -LiteralPath '.env' -Value $settings -Encoding Ascii -NoNewline
        Write-Host 'Created .env with local MySQL passwords.'
    }

    function Initialize-LocalSecret([string]$name) {
        if ([Environment]::GetEnvironmentVariable($name) -or
                (Select-String -LiteralPath '.env' -Pattern "^\s*$name\s*=\s*\S")) { return }
        $keyBytes = New-Object byte[] 32
        $random = [Security.Cryptography.RandomNumberGenerator]::Create()
        try {
            $random.GetBytes($keyBytes)
        } finally {
            $random.Dispose()
        }
        $encodedKey = [Convert]::ToBase64String($keyBytes)
        $path = Join-Path (Get-Location).Path '.env'
        $settings = [IO.File]::ReadAllText($path)
        if ($settings -match "(?m)^[ \t]*$name[ \t]*=[ \t]*(?=\r?$)") {
            $settings = $settings -replace "(?m)^[ \t]*$name[ \t]*=[ \t]*(?=\r?$)", "$name=$encodedKey"
            [IO.File]::WriteAllText($path, $settings)
        } else {
            [IO.File]::AppendAllText($path, "`r`n$name=$encodedKey`r`n")
        }
        Write-Host "Added $name to .env."
    }
    Initialize-LocalSecret 'FASTPAY_JWT_SIGNING_KEY'
    Initialize-LocalSecret 'FASTPAY_MPIN_PEPPER'

    $port = $env:SERVER_PORT
    if (-not $port) {
        $portSetting = Select-String -LiteralPath '.env' -Pattern '^SERVER_PORT\s*=\s*(\d+)\s*$' |
            Select-Object -Last 1
        $port = if ($portSetting) { $portSetting.Matches[0].Groups[1].Value } else { '8080' }
    }
    if ($port -notmatch '^\d{1,5}$' -or [int]$port -lt 1 -or [int]$port -gt 65535) {
        throw 'SERVER_PORT must be a number between 1 and 65535.'
    }
    $baseUrl = "http://localhost:$([int]$port)"
    $consoleUrl = "$baseUrl/dev/index.html"

    if (Test-FastPay) {
        Open-DeveloperConsole
        exit 0
    }

    if ($env:JAVA_HOME) {
        $javac = Join-Path $env:JAVA_HOME 'bin\javac.exe'
        if (-not (Test-Path -LiteralPath $javac)) {
            throw 'JAVA_HOME does not point to a JDK. Set it to your JDK 25 installation.'
        }
    } else {
        $javac = (Get-Command javac.exe -ErrorAction SilentlyContinue).Source
    }
    $javaVersion = if ($javac) { & $javac -version }
    if ($javaVersion -notmatch '^javac (\d+)' -or [int]$Matches[1] -lt 25) {
        throw 'JDK 25 or newer is required. Set JAVA_HOME or add the JDK to PATH.'
    }

    $desktopDirectories = @(
        "$env:ProgramFiles\Docker\Docker"
        "$env:LOCALAPPDATA\Programs\DockerDesktop"
    )
    $docker = (Get-Command docker.exe -ErrorAction SilentlyContinue).Source
    if (-not $docker) {
        $docker = $desktopDirectories | ForEach-Object { Join-Path $_ 'resources\bin\docker.exe' } |
            Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
    }
    if (-not $docker) { throw 'Docker was not found. Install Docker Desktop with the Compose plugin.' }

    & $docker compose version | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Docker Compose is required.' }

    if (-not (Test-DockerEngine)) {
        $desktop = $desktopDirectories | ForEach-Object { Join-Path $_ 'Docker Desktop.exe' } |
            Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
        if (-not $desktop) { throw 'The Docker engine is unavailable. Start Docker and run this launcher again.' }

        Write-Host 'Starting Docker Desktop...'
        Start-Process -FilePath $desktop -WindowStyle Hidden
        $deadline = [DateTime]::UtcNow.AddMinutes(2)
        do {
            Start-Sleep -Seconds 2
            $engineReady = Test-DockerEngine
        } until ($engineReady -or [DateTime]::UtcNow -ge $deadline)
        if (-not $engineReady) { throw 'Docker did not become ready. Check Docker Desktop and run this launcher again.' }
    }

    Write-Host 'Starting MySQL and waiting for its health check...'
    & $docker compose up -d --wait --wait-timeout 180 mysql
    if ($LASTEXITCODE -ne 0) { throw 'MySQL did not start. Check the Docker Compose output above.' }

    Write-Host 'Starting FastPay. Press Ctrl+C to stop the server.'
    $startInfo = New-Object System.Diagnostics.ProcessStartInfo
    $startInfo.FileName = $env:ComSpec
    $startInfo.Arguments = '/d /c call mvnw.cmd spring-boot:run'
    $startInfo.WorkingDirectory = (Get-Location).Path
    $startInfo.UseShellExecute = $false
    $server = [System.Diagnostics.Process]::Start($startInfo)

    $deadline = [DateTime]::UtcNow.AddMinutes(5)
    $ready = $false
    while (-not $server.HasExited -and [DateTime]::UtcNow -lt $deadline) {
        $ready = Test-FastPay
        if ($ready) {
            Open-DeveloperConsole
            break
        }
        Start-Sleep -Seconds 1
    }

    if (-not $server.HasExited -and -not $ready) {
        Write-Warning "FastPay is still starting. Check the server output and open $consoleUrl once it is ready."
    }

    $server.WaitForExit()
    exit $server.ExitCode
} catch {
    [Console]::Error.WriteLine($_.Exception.Message)
    exit 1
}
