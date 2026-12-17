# Starts SupplyGuard with its dashboard and opens it in the browser.
# Usage: double-click start.cmd, or: powershell -ExecutionPolicy Bypass -File scripts\start.ps1 [-Port 8080]
# The GitHub token is asked for if SUPPLYGUARD_GITHUB_TOKEN is not set. It is kept only in this
# window's memory and never written to a file.
param([int]$Port = 8080, [switch]$NoBrowser)
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path -Parent $PSScriptRoot)
$url = "http://127.0.0.1:$Port/"

function Get-JavaMajor([string]$exe) {
    $text = (cmd /c "`"$exe`" -version 2>&1") -join ' '
    if ($text -match 'version "(\d+)') { return [int]$Matches[1] }
    return 0
}

# 1. Java 21 or newer
$candidates = @()
if ($env:JAVA_HOME) { $candidates += Join-Path $env:JAVA_HOME 'bin\java.exe' }
$candidates += Get-ChildItem 'C:\Program Files\Eclipse Adoptium\jdk-*\bin\java.exe', 'C:\Program Files\Java\jdk-*\bin\java.exe', 'C:\Program Files\Microsoft\jdk-*\bin\java.exe' -ErrorAction SilentlyContinue | ForEach-Object FullName
$candidates += Get-Command java -All -ErrorAction SilentlyContinue | ForEach-Object Source
$java = $candidates | Where-Object { $_ -and (Test-Path $_) -and (Get-JavaMajor $_) -ge 21 } | Select-Object -First 1
if (-not $java) {
    Write-Host 'SupplyGuard needs Java 21 or newer. Install it from https://adoptium.net and run this again.' -ForegroundColor Red
    exit 1
}
$env:JAVA_HOME = Split-Path -Parent (Split-Path -Parent $java)

# 2. Already running?
if (Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue) {
    Write-Host "Something already listens on port $Port. If it is SupplyGuard, it opens now; otherwise run with -Port 8090."
    Start-Process $url
    exit 0
}

# 3. The program
if (-not (Test-Path 'target\supplyguard.jar')) {
    Write-Host 'Building SupplyGuard (first time only, about a minute)...'
    & .\mvnw.cmd -q -DskipTests package
    if ($LASTEXITCODE -ne 0) { Write-Host 'The build failed; see the lines above.' -ForegroundColor Red; exit 1 }
}

# 4. The GitHub token, kept in memory only
if (-not $env:SUPPLYGUARD_GITHUB_TOKEN) {
    Write-Host ''
    Write-Host 'SupplyGuard needs a GitHub token to read your projects.'
    Write-Host 'Make one at https://github.com/settings/personal-access-tokens/new'
    Write-Host '  Repository access: the projects to watch. Permissions: Contents, Pull requests, Issues: read and write.'
    $secure = Read-Host 'Paste the token here (it is not shown and not saved)' -AsSecureString
    $env:SUPPLYGUARD_GITHUB_TOKEN = [Net.NetworkCredential]::new('', $secure).Password
    if (-not $env:SUPPLYGUARD_GITHUB_TOKEN) { Write-Host 'No token given.' -ForegroundColor Red; exit 1 }
}

# 5. Start, and open the page once it answers
Write-Host ''
Write-Host "Starting SupplyGuard. The page opens at $url. Keep this window open; close it to stop."
if (-not $NoBrowser) { Start-Job -ScriptBlock {
    param($u)
    for ($i = 0; $i -lt 60; $i++) {
        try { Invoke-WebRequest -UseBasicParsing -TimeoutSec 2 $u | Out-Null; Start-Process $u; return } catch { Start-Sleep -Milliseconds 500 }
    }
} -ArgumentList $url | Out-Null }
& $java -ea -jar target\supplyguard.jar run --dashboard $Port
