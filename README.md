# WA Gruppen-Saver

Kleine Android-App, die Bilder und Videos aus einer oder mehreren WhatsApp-Gruppen in die Galerie kopiert,
pro Gruppe in ein eigenes Album („WhatsApp <Gruppenname>“), auch wenn bei der Gruppe die Medien-Sichtbarkeit aus ist.

## So funktioniert es

1. WhatsApp lädt Medien wie gewohnt herunter und legt sie in seinem eigenen, für die Galerie versteckten Ordner ab
   (`Android/media/com.whatsapp/WhatsApp/Media/…`). Dieser Ordner trennt die Dateien **nicht** nach Chats.
2. Ein winziger Benachrichtigungs-Dienst merkt sich nur „Nachricht aus Gruppe X um Uhrzeit Y“. Er kopiert nichts,
   läuft nicht dauerhaft (Android weckt ihn nur kurz, wenn eine Benachrichtigung erscheint) und hat kein Internet.
3. **Erst wenn du die App öffnest**, sucht sie die Dateien, die bis zu 2 Minuten nach einer Gruppen-Nachricht
   gespeichert wurden, und zeigt sie als Raster nach Tagen sortiert. Antippen wählt aus (oder „Alle“ pro Tag bzw.
   „Alle auswählen“), lange drücken zeigt das Bild/Video groß. „X speichern“ kopiert die Auswahl ins Album der
   jeweiligen Gruppe und zeigt eine Zusammenfassung. Schon gespeicherte sind mit ✔ markiert.
   In den Einstellungen lässt sich stattdessen „automatisch alles Neue speichern“ einschalten.
4. Kopiert wird Byte für Byte, also ohne Qualitätsverlust. Als Dokument gesendete Bilder/Videos (unkomprimierte
   Originale) werden auf Wunsch ebenfalls gespeichert.

Drei Ansichten, wählbar in den Einstellungen: **Klar & ruhig** (großes Raster), **Nach Tagen** (Gruppen-Chips,
Tage mit „Alle ✓“) und **Wischen** (ein Bild groß, rechts = speichern, links = überspringen).
Beim ersten Start führt ein Assistent in 3 Schritten durch die Einrichtung; oben zeigt eine Ampel, ob alles passt,
mit „Beheben“-Knopf direkt zur richtigen Systemeinstellung. Nach dem Speichern erscheint unten „Rückgängig“.
Dunkelmodus und große Systemschrift werden automatisch übernommen.

**Sammel-Modus** für Gruppen mit erweitertem Chat-Datenschutz (dort lädt WhatsApp nichts automatisch):
„📥 Bilder sammeln“ tippen, WhatsApp öffnet sich, in der Gruppe die gewünschten Bilder/Videos antippen, zurück
in die App: alles, was in der Zwischenzeit heruntergeladen wurde, ist der Gruppe zugeordnet und schon ausgewählt.
Funktioniert auch für alte Bilder und unabhängig von Datei-Zeitstempeln (Vorher/Nachher-Vergleich der Dateien).

Weitere Funktionen: Verlauf mit „Rückgängig“, Filter (Bilder, Videos, GIFs, Mindestgröße gegen Sticker),
doppelte Dateien werden am Inhalt erkannt (auch mit anderem Namen, weitergeleitet oder schon in der Galerie) und ausgeblendet, ähnliche Bilder (neu komprimiert) werden markiert, Status-Check mit Warnungen.

Die App entschlüsselt nichts und umgeht nichts: sie kopiert nur Dateien, die WhatsApp schon als normale Datei
gespeichert hat. „Einmal ansehen“-Medien werden nicht erfasst.

## Installation (ohne Programmierkenntnisse)

1. Auf dem Handy in GitHub anmelden und im Repo rechts auf **Releases › Neueste Version** gehen.
   Die Datei `WA-Gruppen-Saver.apk` herunterladen.
2. Die APK öffnen. Android fragt, ob der Browser/Dateimanager Apps installieren darf: erlauben, dann **Installieren**.
   Falls Google Play Protect warnt („unbekannte App“): **Trotzdem installieren**.
3. App öffnen und **Dateizugriff erteilen** antippen, dann „Zugriff auf alle Dateien erlauben“ einschalten.
4. **Benachrichtigungszugriff erteilen** antippen und „WA Gruppen-Saver“ einschalten.
   - Ist der Schalter grau oder kommt „Eingeschränkte Einstellung“ (Android 13 und neuer):
     Einstellungen › Apps › WA Gruppen-Saver › oben rechts **⋮ › Eingeschränkte Einstellungen zulassen**,
     danach nochmal versuchen.
5. Den Gruppennamen genau so eintragen, wie er in WhatsApp steht, und **Gruppe hinzufügen**.
   Der Status zeigt, ob schon eine Nachricht aus der Gruppe erkannt wurde; so merkt man Tippfehler.

## Wichtig zu wissen

- **Gruppe nicht stummschalten.** Bei stummgeschalteten Chats zeigt WhatsApp keine Benachrichtigung, dann sieht
  die App nichts. Wer keinen Ton will: in WhatsApp › Gruppe › Benachrichtigungen den Ton auf „Lautlos“ stellen.
- **Automatischer Download muss an sein** (WhatsApp › Einstellungen › Speicher und Daten). Nicht heruntergeladene
  Medien gibt es noch nicht als Datei. Hat die Gruppe den **erweiterten Chat-Datenschutz** an, lädt WhatsApp nichts
  automatisch; dann hilft nur Antippen in WhatsApp plus die „Private“-Option (oder „Private-Ordner jetzt kopieren“).
  Der erweiterte Chat-Datenschutz ist ein Wunsch der Gruppe, Medien nicht automatisch zu speichern; bitte respektieren.
- Die beste Qualität bestimmt der Absender: WhatsApp komprimiert beim Senden, außer bei „HD“ oder Versand als Dokument.
- Kommen genau in denselben 2 Minuten Medien aus einem anderen Chat, kann eine fremde Datei mitkopiert werden.
- Medien, die erst lange nach der Nachricht heruntergeladen werden (Antippen Stunden später), kann die App keiner
  Gruppe zuordnen. Dafür gibt es die „Private“-Option.

## Bauen

Jeder Push baut über GitHub Actions eine Debug-APK und veröffentlicht sie als Release „Neueste Version“.
Lokal: `./gradlew assembleDebug` (Android SDK 34 nötig).
