# Resets the demo to a known state (Windows PowerShell).
# Usage: powershell -ExecutionPolicy Bypass -File scripts\reset-demo.ps1 [-Build]
param([switch]$Build)
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path -Parent $PSScriptRoot)

if ($Build -or -not (Test-Path target\supplyguard.jar)) {
    Write-Host 'Building...'
    .\mvnw.cmd -q -DskipTests package
}
Remove-Item -Force -ErrorAction SilentlyContinue data\demo.db, data\demo.db-wal, data\demo.db-shm
Remove-Item -Recurse -Force -ErrorAction SilentlyContinue reports
New-Item -ItemType Directory -Force data | Out-Null

java -ea -jar target\supplyguard.jar policy validate policies\default.policy
if ($LASTEXITCODE -ne 0) { throw 'The default policy does not validate' }
Write-Host 'Demo reset: data\demo.db removed, reports removed, policy valid.'
