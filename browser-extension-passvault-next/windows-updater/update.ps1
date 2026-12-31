# ============================================================
#  PassVault Next – Browser-Erweiterung Updater (Windows)
#  Lädt die aktuelle entpackte Version von fdroid.letheapp.de
#  herunter und überschreibt damit den lokalen Erweiterungs-
#  Ordner, aus dem Brave/Chrome/Edge per "Entpackte Erweiterung
#  laden" gestartet wurde. Danach reicht ein Klick auf
#  "Aktualisieren" unter chrome://extensions.
#
#  Nutzung:
#    .\update.ps1 -TargetFolder "C:\Users\<du>\passvault-next-browser-extension"
#
#  Ohne -TargetFolder wird interaktiv danach gefragt, und der
#  Pfad wird für künftige Aufrufe in einer kleinen Konfig-Datei
#  neben dem Skript gemerkt.
# ============================================================

param(
    [string]$TargetFolder
)

$ErrorActionPreference = "Stop"

$DownloadUrl = "https://fdroid.letheapp.de/browser-extension/passvault-next-browser-extension-latest.zip"
$ScriptDir   = Split-Path -Parent $MyInvocation.MyCommand.Path
$ConfigFile  = Join-Path $ScriptDir "update-target.txt"

function Write-Info($msg)  { Write-Host "[UPDATE] $msg" -ForegroundColor Green }
function Write-Warn($msg)  { Write-Host "[WARNUNG] $msg" -ForegroundColor Yellow }
function Write-Err($msg)   { Write-Host "[FEHLER] $msg" -ForegroundColor Red }

# ── Zielordner ermitteln ───────────────────────────────────
if (-not $TargetFolder) {
    if (Test-Path $ConfigFile) {
        $TargetFolder = Get-Content $ConfigFile -Raw | ForEach-Object { $_.Trim() }
        Write-Info "Verwende gemerkten Zielordner: $TargetFolder"
    } else {
        $TargetFolder = Read-Host "Pfad zum Erweiterungs-Ordner (der Ordner, den du in chrome://extensions als 'Entpackte Erweiterung laden' ausgewählt hast)"
    }
}

if (-not (Test-Path $TargetFolder)) {
    Write-Err "Ordner nicht gefunden: $TargetFolder"
    exit 1
}

# Pfad für nächstes Mal merken
Set-Content -Path $ConfigFile -Value $TargetFolder -NoNewline

# ── Herunterladen ──────────────────────────────────────────
$TempZip = Join-Path $env:TEMP "passvault-next-browser-extension-latest.zip"
$TempExtract = Join-Path $env:TEMP "passvault-next-browser-extension-extract"

Write-Info "Lade aktuelle Version herunter..."
Invoke-WebRequest -Uri $DownloadUrl -OutFile $TempZip

if (Test-Path $TempExtract) {
    Remove-Item $TempExtract -Recurse -Force
}
New-Item -ItemType Directory -Path $TempExtract | Out-Null

Write-Info "Entpacke..."
# Bewusst kein Expand-Archive: Der Cmdlet hat einen bekannten Fehler mit
# Zip-Dateien, die leere Verzeichnis-Einträge enthalten (wirft
# "PathNotFound" aus Microsoft.PowerShell.Archive.psm1 beim Aufräumen
# vor dem Überschreiben, obwohl der Zielordner hier schon leer ist).
# .NET's ZipFile-Klasse hat diesen Fehler nicht.
Add-Type -AssemblyName System.IO.Compression.FileSystem
[System.IO.Compression.ZipFile]::ExtractToDirectory($TempZip, $TempExtract)

# ── Zielordner überschreiben (alte Dateien mit entfernen) ──
Write-Info "Aktualisiere $TargetFolder ..."
& robocopy $TempExtract $TargetFolder /MIR /NFL /NDL /NJH /NJS | Out-Null
$robocopyExit = $LASTEXITCODE
# robocopy: Exit-Codes 0-7 sind Erfolg, ab 8 ein echter Fehler
if ($robocopyExit -ge 8) {
    Write-Err "robocopy ist mit Code $robocopyExit fehlgeschlagen."
    exit 1
}

# ── Aufräumen ──────────────────────────────────────────────
Remove-Item $TempZip -Force -ErrorAction SilentlyContinue
Remove-Item $TempExtract -Recurse -Force -ErrorAction SilentlyContinue

Write-Info "Fertig. Lokale Version aktualisiert."
Write-Info "Jetzt in Brave/Chrome/Edge zu chrome://extensions gehen und bei PassVault Next auf 'Aktualisieren' tippen."
