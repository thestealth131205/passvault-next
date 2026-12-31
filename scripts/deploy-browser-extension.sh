#!/bin/bash
# ============================================================
#  Browser-Extension Deploy Script – PassVault Next
#  Baut die Erweiterung und veröffentlicht sie auf
#  fdroid.letheapp.de — einmal als ZIP, einmal als entpackter
#  Ordner (zum manuellen "Als Entpackt laden" ohne Download+Entzippen).
# ============================================================

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
EXT_DIR="$SCRIPT_DIR/../browser-extension-passvault-next"
REMOTE_BASE="/root/my-fdroid-repo/browser-extension"
SITE_URL="https://fdroid.letheapp.de/browser-extension"

GREEN='\033[0;32m'
YELLOW='\033[1;33m'
RED='\033[0;31m'
NC='\033[0m'

log()   { echo -e "${GREEN}[EXT-DEPLOY]${NC} $1"; }
warn()  { echo -e "${YELLOW}[WARN]${NC} $1"; }
error() { echo -e "${RED}[ERROR]${NC} $1"; exit 1; }

# ── Zugangsdaten laden ─────────────────────────────────────
CREDENTIALS_FILE="/opt/letheapp/.server-credentials"
[ -f "$CREDENTIALS_FILE" ] || error "Zugangsdaten nicht gefunden: $CREDENTIALS_FILE"
source "$CREDENTIALS_FILE"
command -v sshpass >/dev/null || error "sshpass ist nicht installiert."

SSH="sshpass -p ${SERVER_PASSWORD} ssh -o StrictHostKeyChecking=no -p ${SERVER_PORT} ${SERVER_USER}@${SERVER_IP}"
SCP="sshpass -p ${SERVER_PASSWORD} scp -o StrictHostKeyChecking=no -P ${SERVER_PORT}"
RSYNC_SSH="sshpass -p ${SERVER_PASSWORD} ssh -o StrictHostKeyChecking=no -p ${SERVER_PORT}"

# ── Version ermitteln ──────────────────────────────────────
VERSION=$(grep -oP '"version"\s*:\s*"\K[^"]+' "$EXT_DIR/package.json")
log "Version: ${VERSION}"

# ── Bauen ──────────────────────────────────────────────────
log "Baue Erweiterung (npm ci && npm run typecheck && npm run build)..."
(
  cd "$EXT_DIR"
  npm ci
  npm run typecheck
  npm run build
)

[ -d "$EXT_DIR/dist" ] || error "dist/ fehlt nach dem Build."

# ── ZIP packen ─────────────────────────────────────────────
ZIP_NAME="passvault-next-browser-extension-${VERSION}.zip"
LOCAL_TMP="/tmp/passvault-ext-deploy"
rm -rf "$LOCAL_TMP"
mkdir -p "$LOCAL_TMP"

log "Packe ZIP..."
(cd "$EXT_DIR/dist" && zip -rq "$LOCAL_TMP/$ZIP_NAME" .)

# Stabiler Alias unter fester URL, für den Windows-Updater (update.ps1) —
# der kennt keine Versionsnummer und braucht immer denselben Dateinamen.
cp "$LOCAL_TMP/$ZIP_NAME" "$LOCAL_TMP/passvault-next-browser-extension-latest.zip"

# ── Landing-Page generieren ────────────────────────────────
cat > "$LOCAL_TMP/index.html" <<EOF
<!DOCTYPE html>
<html lang="de">
<head>
<meta charset="utf-8">
<title>PassVault Next – Browser-Erweiterung</title>
</head>
<body style="font-family: sans-serif; max-width: 640px; margin: 2rem auto; line-height: 1.5;">
<h1>PassVault Next – Browser-Erweiterung</h1>
<p>Aktuelle Version: <strong>${VERSION}</strong></p>
<ul>
<li><a href="./${ZIP_NAME}">${ZIP_NAME}</a> — herunterladen, entpacken, in Brave/Chrome/Edge unter
<code>chrome://extensions</code> → Entwicklermodus → „Entpackte Erweiterung laden" auswählen.</li>
<li><a href="./unpacked/">unpacked/</a> — dieselbe Version bereits entpackt, falls direkt auf die
Dateien zugegriffen werden soll (z. B. zum Nachladen auf einem anderen Gerät ohne erneutes Entzippen).</li>
<li>Windows: <code>windows-updater/</code> im Git-Repo (bzw. als Teil jedes GitHub-Release-ZIPs)
enthält <code>update.bat</code> — lädt automatisch diese aktuelle Version herunter und
überschreibt den lokal installierten Erweiterungs-Ordner, damit der „Aktualisieren"-Button
unter <code>chrome://extensions</code> wirklich die neue Version lädt.</li>
</ul>
</body>
</html>
EOF

# ── Upload ─────────────────────────────────────────────────
log "Lege Zielverzeichnis auf dem Server an..."
$SSH "mkdir -p ${REMOTE_BASE}/unpacked"

log "Lade ZIP + Landing-Page hoch..."
$SCP "$LOCAL_TMP/$ZIP_NAME" "$LOCAL_TMP/passvault-next-browser-extension-latest.zip" "$LOCAL_TMP/index.html" "${SERVER_USER}@${SERVER_IP}:${REMOTE_BASE}/"

log "Synchronisiere entpackten Ordner (löscht dort veraltete Dateien aus einer Vorversion mit)..."
sshpass -p "${SERVER_PASSWORD}" rsync -az --delete -e "$RSYNC_SSH" \
  "$EXT_DIR/dist/" "${SERVER_USER}@${SERVER_IP}:${REMOTE_BASE}/unpacked/"

log "Setze Rechte..."
$SSH "chmod -R a+rX ${REMOTE_BASE} && find ${REMOTE_BASE} -type f -exec chmod 644 {} \;"

# ── Aufräumen ──────────────────────────────────────────────
rm -rf "$LOCAL_TMP"

log "🎉 Fertig."
log "   ZIP:      ${SITE_URL}/${ZIP_NAME}"
log "   Entpackt: ${SITE_URL}/unpacked/"
log "   Übersicht: ${SITE_URL}/"
