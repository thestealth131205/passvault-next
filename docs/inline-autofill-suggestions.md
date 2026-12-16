# Feature: Inline Autofill Suggestions (für DriftLock-Tastatur)

**Kontext:** DriftLock (eigene Tastatur-App, Fork von FlorisBoard) soll Passwort-Vorschläge
direkt als Chips in der eigenen Vorschlagsleiste anzeigen können (wie Gboard/1Password das
machen), statt nur als separates Android-Autofill-Dropdown über der Tastatur.

**Status quo:** `PassVaultAutofillService.kt` liefert im `FillResponse` aktuell nur
`RemoteViews`-Datasets (siehe `onFillRequest()`, `buildUnlockRequiredResponse()`) — das
erzeugt ausschließlich die klassische Overlay-Liste des Systems, keine Inline-Chips. Dafür ist
das offizielle Android-Feature "Inline Autofill Suggestions" (`InlinePresentation`,
API 30+) nötig. Das ist eine zweiseitige Angelegenheit: DriftLock muss
`onCreateInlineSuggestionsRequest()` implementieren und die Vorschläge in der eigenen
Kandidaten-Leiste rendern (wird dort separat umgesetzt) — PassVault Next muss im
`FillResponse` zusätzlich `InlinePresentation`-Objekte mitliefern.

## Prompt für die Umsetzung in PassVault Next

```
Baue Unterstützung für Android Inline Autofill Suggestions in den bestehenden
AutofillService unter
android-passvault-next/app/src/main/java/de/letheapp/passvaultnext/autofill/PassVaultAutofillService.kt.

Ziel: Wenn die anfragende Tastatur-App (DriftLock) eine InlineSuggestionsRequest
mitschickt, soll PassVault Next zusätzlich zu den bestehenden RemoteViews-Datasets
InlinePresentation-Objekte pro Dataset anhängen, damit die Vorschläge als Chips in
der Tastatur-Vorschlagsleiste erscheinen (nicht nur als Overlay-Dropdown).

Konkret:
1. In onFillRequest(): request.fillContexts... bzw. request.inlineSuggestionsRequest
   (API 30+, FillRequest.getInlineSuggestionsRequest()) auslesen. Nur wenn vorhanden
   und Build.VERSION.SDK_INT >= 30, Inline-Branch aktivieren — sonst bestehendes
   RemoteViews-Verhalten unverändert beibehalten (Abwärtskompatibilität zu anderen
   Tastaturen/älteren Android-Versionen).
2. Pro Dataset (siehe bestehende Schleife mit datasetBuilder in onFillRequest(),
   ca. Zeile 84-103) zusätzlich ein InlinePresentation bauen:
   - InlineSuggestionUi.newContentBuilder(pendingIntent) mit Titel (z.B. Login-Name/
     Website wie in der bestehenden RemoteViews-Presentation) und einem Icon
     (App-Launcher-Icon oder ein generisches Schlüssel-Icon aus den Ressourcen).
   - Passende InlinePresentationSpec aus der InlineSuggestionsRequest übernehmen
     (request.inlinePresentationSpecs, erste passende Spec nehmen; Validierung:
     respektiere die dort vorgegebenen Style/Size-Grenzen, nicht selbst erfinden).
   - datasetBuilder.setInlinePresentation(inlinePresentation) zusätzlich zur
     bestehenden setPresentation(remoteViews)-Zeile aufrufen.
3. Gleiches für buildUnlockRequiredResponse() (Zeile ~171-187): auch das
   "Entsperren"-Dataset soll ein InlinePresentation bekommen, damit der Chip
   "PassVault entsperren" in der Tastaturleiste erscheint, wenn der Tresor
   gesperrt ist.
4. PendingIntents, die die bestehenden RemoteViews-Datasets schon nutzen (Öffnen
   von MainActivity / Entsperr-Dialog), für die Inline-Presentations wiederverwenden
   — kein neues Intent-Handling nötig, nur die Presentation-Schicht ist neu.
5. Fallback: Wenn kein passender Spec-Typ in inlinePresentationSpecs existiert
   oder der Aufbau der InlinePresentation fehlschlägt (z.B. ältere Android-Version,
   fehlende Berechtigung), NUR das RemoteViews-Dataset ohne Inline-Presentation
   zurückgeben — nie den ganzen FillResponse verwerfen.

Nicht angehen: Kein neues UI-Layout, keine Änderung an AutofillStructureParser.kt
(Feld-Erkennung bleibt wie bisher), keine Änderung an der Verschlüsselungs-/
Entsperrlogik. Reine Erweiterung der Presentation-Schicht im bestehenden
FillResponse-Aufbau.

Vor dem Schreiben: lies den kompletten aktuellen Inhalt von
PassVaultAutofillService.kt, um die exakte Struktur von onFillRequest() und
buildUnlockRequiredResponse() zu verstehen, statt zu raten. Nicht bauen/deployen
ohne explizite Anweisung (Projektregel).
```

## Gegenstück (separat, in DriftLock)

Damit die Chips überhaupt sichtbar werden, muss DriftLock (`ime/keyboard3/`)
`InlineSuggestionsRequest` beim System anfordern (`onCreateInlineSuggestionsRequest()`
im IME-Service-Lifecycle) und empfangene `InlineSuggestion`-Views in der bestehenden
Kandidaten-/Vorschlagsleiste rendern. Das ist eigenständige Arbeit auf DriftLock-Seite,
nicht Teil dieses Prompts.
