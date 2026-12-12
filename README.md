# WA Gruppen-Saver

Kleine Android-App, die Bilder und Videos aus **einer** WhatsApp-Gruppe automatisch in die Galerie kopiert
(Album „WhatsApp Gruppe“), auch wenn bei dieser Gruppe die Medien-Sichtbarkeit ausgeschaltet ist.

## So funktioniert es

1. WhatsApp lädt Medien wie gewohnt herunter und legt sie in seinem eigenen Ordner ab
   (`Android/media/com.whatsapp/WhatsApp/Media/…`). Dieser Ordner ist für die Galerie versteckt und
   trennt die Dateien **nicht** nach Chats.
2. Die App liest die WhatsApp-Benachrichtigungen mit. Kommt eine Nachricht aus der eingestellten Gruppe,
   schaut sie in den nächsten 2 Minuten nach neu heruntergeladenen Bildern/Videos und kopiert diese in die Galerie.
3. Optional: Alles aus den „Private“-Ordnern kopieren. Dort legt WhatsApp Medien von Chats mit
   ausgeschalteter Medien-Sichtbarkeit ab. Das ist genau die eine Gruppe, wenn sie der einzige Chat mit dieser
   Einstellung ist, und erfasst dann auch Medien, die man später von Hand antippt.

Die App entschlüsselt nichts und umgeht nichts: sie kopiert nur Dateien, die WhatsApp schon als normale Datei
gespeichert hat. „Einmal ansehen“-Medien werden von WhatsApp nicht so abgelegt und werden daher nicht erfasst.
Die App hat keine Internet-Berechtigung, es verlässt also nichts das Handy.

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
5. Den Gruppennamen genau so eintragen, wie er in WhatsApp steht, und **Speichern**.
   Unter dem Feld zeigt die App die zuletzt gesehenen Chat-Namen an, damit man die Schreibweise abgleichen kann.

## Wichtig zu wissen

- **Gruppe nicht stummschalten.** Bei stummgeschalteten Chats zeigt WhatsApp keine Benachrichtigung, dann sieht
  die App nichts. Wer keinen Ton will: in WhatsApp › Gruppe › Benachrichtigungen den Ton auf „Lautlos“ stellen.
- **Automatischer Download muss an sein** (WhatsApp › Einstellungen › Speicher und Daten). Nicht heruntergeladene
  Medien gibt es noch nicht als Datei. Hat die Gruppe den **erweiterten Chat-Datenschutz** an, lädt WhatsApp nichts
  automatisch; dann hilft nur Antippen in WhatsApp plus die „Private“-Option (oder „Private-Ordner jetzt kopieren“).
  Der erweiterte Chat-Datenschutz ist ein Wunsch der Gruppe, Medien nicht automatisch zu speichern; bitte respektieren.
- Kommen genau in denselben 2 Minuten Medien aus einem anderen Chat, kann eine fremde Datei mitkopiert werden.
- Manche Hersteller (Xiaomi, Huawei, Samsung mit Energiesparen) beenden Hintergrund-Apps. Falls nichts mehr ankommt:
  Akku-Optimierung für die App ausschalten.

## Bauen

Jeder Push baut über GitHub Actions eine Debug-APK und veröffentlicht sie als Release „Neueste Version“.
Lokal: `./gradlew assembleDebug` (Android SDK 34 nötig).
