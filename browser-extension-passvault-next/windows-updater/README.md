# PassVault Next – Windows-Updater für die Browser-Erweiterung

Brave/Chrome/Edge aktualisieren eine per „Entpackte Erweiterung laden" installierte
Erweiterung nie automatisch aus dem Internet – der „Aktualisieren"-Button unter
`chrome://extensions` lädt nur die Dateien erneut aus dem lokalen Ordner ein, den du
beim Installieren ausgewählt hast. Dieses Skript lädt die aktuelle Version von
`fdroid.letheapp.de` herunter und überschreibt genau diesen lokalen Ordner – danach
reicht ein Klick auf „Aktualisieren", ohne neu zu installieren oder Zugangsdaten/
Master-Passwort erneut einzugeben.

## Einmalige Einrichtung

1. `update.bat` und `update.ps1` in einen beliebigen Ordner auf deinem PC legen
   (z. B. neben den Erweiterungs-Ordner, muss aber nicht).
2. `update.bat` doppelklicken.
3. Beim ersten Start fragt es nach dem Pfad zu deinem Erweiterungs-Ordner – das ist
   genau der Ordner, den du damals in `chrome://extensions` → „Entpackte Erweiterung
   laden" ausgewählt hast (z. B. `C:\Users\<du>\passvault-next-browser-extension`).
4. Der Pfad wird in `update-target.txt` neben dem Skript gemerkt. Bei künftigen
   Starts wird nicht mehr gefragt.

## Benutzung

Einfach `update.bat` doppelklicken, wenn eine neue Version verfügbar ist (die
Erweiterung zeigt das selbst per Update-Hinweis im Popup an). Das Skript lädt die
neue Version herunter, überschreibt den gemerkten Ordner und sagt dir danach, dass du
in `chrome://extensions` bei PassVault Next auf „Aktualisieren" tippen sollst.

## Alternative: anderen Ordner verwenden / Pfad ändern

```
powershell -ExecutionPolicy Bypass -File update.ps1 -TargetFolder "C:\anderer\Pfad"
```

Das überschreibt auch `update-target.txt` mit dem neuen Pfad.
