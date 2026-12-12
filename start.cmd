@echo off
rem Double-click to start SupplyGuard and open its dashboard in the browser.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\start.ps1" %*
if errorlevel 1 pause
