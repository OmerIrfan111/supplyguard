# Long-running soak test (T8.10): runs the simulator for a long time and samples memory.
# Runs from a copy of the jar, so rebuilding the project during the run cannot break it.
# Usage: powershell -ExecutionPolicy Bypass -File scripts\soak.ps1 [-Events 100000] [-Rate 20] [-SampleSeconds 60] [-Port 8090]
# Output: data\soak\memory.csv (seconds, working set MB, private bytes MB) and data\soak\run.log.
param(
    [int]$Events = 100000,
    [int]$Rate = 20,
    [int]$SampleSeconds = 60,
    [int]$Port = 8090
)
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path -Parent $PSScriptRoot)
if (-not (Test-Path target\supplyguard.jar)) { throw 'Build first: .\mvnw.cmd -DskipTests package' }

$dir = 'data\soak'
New-Item -ItemType Directory -Force $dir | Out-Null
Remove-Item -Force -ErrorAction SilentlyContinue "$dir\soak.db*", "$dir\memory.csv", "$dir\run.log"
Copy-Item target\supplyguard.jar "$dir\supplyguard.jar" -Force

$javaArgs = @('-ea', '-Xmx512m', '-jar', "$dir\supplyguard.jar", 'simulate', '--seed', '7',
          '--events', "$Events", '--rate', "$Rate", '--workers', '4', '--db', "$dir\soak.db",
          '--dashboard', "$Port")
$proc = Start-Process java -ArgumentList $javaArgs -PassThru -NoNewWindow `
    -RedirectStandardOutput "$dir\run.log" -RedirectStandardError "$dir\run.err.log"
'time,working_set_mb,private_mb' | Out-File -Encoding utf8 "$dir\memory.csv"
$start = Get-Date
while (-not $proc.HasExited) {
    try {
        $p = Get-Process -Id $proc.Id
        '{0},{1},{2}' -f [int]((Get-Date) - $start).TotalSeconds,
            [int]($p.WorkingSet64 / 1MB), [int]($p.PrivateMemorySize64 / 1MB) |
            Out-File -Append -Encoding utf8 "$dir\memory.csv"
    } catch { }
    # The simulator keeps serving the dashboard after the run; stop once the summary is printed.
    if ((Test-Path "$dir\run.log") -and (Select-String -Path "$dir\run.log" -Pattern 'The run is over' -Quiet)) {
        Stop-Process -Id $proc.Id
        break
    }
    Start-Sleep -Seconds $SampleSeconds
}
$errors = (Select-String -Path "$dir\run.err.log", "$dir\run.log" -Pattern 'Exception|ERROR' -ErrorAction SilentlyContinue | Measure-Object).Count
Write-Host "Soak finished after $([int]((Get-Date) - $start).TotalMinutes) minutes; error lines: $errors"
Write-Host "Memory samples: $dir\memory.csv"
