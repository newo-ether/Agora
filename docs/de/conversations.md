# Unterhaltungen { #conversations }

Agora speichert Gespräche als Nachrichtenbäume. Das Bearbeiten einer früheren Nachricht oder das Neugenerieren einer Antwort erstellt einen anderen Zweig, ohne den anderen Zweig zu löschen.

## Erstellen und navigieren { #create-and-navigate }

Verwenden Sie die Konversationsschublade, um Gespräche zu erstellen, umzubenennen, zu suchen, anzuheften, zu archivieren oder zu löschen. In einem Chat können Sie mit den Verzweigungssteuerelementen zwischen Geschwisterantworten wechseln, wo Alternativen vorhanden sind.

Scrollen Sie, um die Schaltflächen auf der rechten Seite anzuzeigen. Die mittleren Pfeile springen zwischen Ihren eigenen Nachrichten. Öffnen Sie **Mehr → Nachrichtennavigation**, um zu jeder Nachricht zu springen, einschließlich einer Antwort. Das Ziel leuchtet kurz auf.

Für eine ungewöhnlich lange Nachricht öffnet **Ganze Nachricht lesen** das gleiche Panel wie das lange Drücken der Blase und die Wahl von **Text auswählen**. Verwenden Sie dort kopieren, um die gesamte Nachricht zu kopieren.

## Senden und generieren { #send-and-generate }

Die untere Leiste wählt das Modell aus und zeigt die geschätzte Kontextbelegung an. Während einer normalen Generierung – einschließlich Compact – folgt die Sendesteuerung dem gleichen Generationszustand: Es wird **Stoppen**, wenn kein Entwurf oder Anhang wartet, und bleibt **Senden**, wenn Inhalte in die Warteschlange gestellt werden können. Der in der Warteschlange gestellte Inhalt wird automatisch gesendet, nachdem die aktive Generierung abgeschlossen ist.

Lange Gespräche nutzen das in **Einstellungen → Kontext** konfigurierte Budget und Compact Verhalten. Siehe [Kontext](context.md).

## Titel und Eingabeaufforderungen { #titles-and-prompts }

Gesprächstitel können automatisch mit [Titelgenerierung](title-generation.md) generiert werden. Eine Konversation kann die Standardeinstellung [Systemanweisungen](system-prompts.md) erben oder eine andere auswählen.

## Zubehör { #attachments }

Im Nachrichtenfeld können Sie unterstützte Bilder, Videos, PDFs und Dateien anhängen. Anbieterfunktionen und aktivierte Transkriptions- / Generierungsmodelle bestimmen, wie jeder Anhang verarbeitet wird.

## Sprachanrufe { #voice-calls }

Verwenden Sie die Taste „Sprachanruf“ für ein Hin- und Her-Gespräch. Während der Transkription können Sie weiter sprechen. Wenn die Anerkennung noch anhängig ist, schließt sich Agora der Fortsetzung in denselben Zug an. Wenn der Assistent vorliest, prüft Agora auf eine Unterbrechung, bevor er eine weitere Runde sendet. Kopfhörer können Lautsprecher-Echo reduzieren.

## Remotesitzungen { #remote }

Stellen Sie eine Verbindung zu einem Computer her, auf dem [Filo](https://github.com/newo-ether/filo) ausgeführt wird, um eine unterstützte Codex- oder Claude-Sitzung zu öffnen. **Online** Zeigt an, dass Agora den Service erreichen kann. Wenn eine Sitzung nur den Zugriff auf den Verlauf zulässt, können Sie ihn lesen, während der ursprüngliche Client die Kontrolle behält.

- **Benutzer Fragen** Erscheint über dem Nachrichtenfeld. Wählen Sie eine Option oder geben Sie eine Antwort ein. **Senden** gibt die Antwort ein und **Überspringen** lässt die Fragen unbeantwortet. Die ausgewählte Schaltfläche dreht sich während der Einreichung. Eine Antwort im Verlauf ist schreibgeschützt.
- **Aufgaben** Zeigt den strukturierten Plan der aktuellen Runde an. **Ziel** Zeigt das Thread-Objektiv an. Tippen Sie auf eine der Kapsel, um Details anzuzeigen. Das Ziel alleine zu sehen ist normal, wenn der Agent keinen Plan geliefert hat. Eine Checkliste im Klartext bleibt im Gespräch.
- Wenn Uploads unterstützt werden, wählen Sie ein Foto oder eine Datei aus oder fügen Sie ein Bild in das Nachrichtenfeld ein. Überprüfen Sie die Vorschau vor dem Senden. Die Originaldatei geht an den Computer.
- Verwenden Sie für Codex-generierte Bildkarten Filo 0.5.1 oder höher und behalten Sie das gespeicherte Bild auf dem Computer. Tippen Sie auf das Bild, um es zu vergrößern. Die Details des Claude PowerShell-Tools zeigen den Befehl als Code mit seiner Ausgabe unten an.
