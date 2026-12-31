@echo off
REM Startet update.ps1 ohne dass die Windows-Ausführungsrichtlinie im Weg steht.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0update.ps1" %*
pause
