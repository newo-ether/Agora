# Import und Export { #import-export }

Öffne **Einstellungen → Datenkontrolle**, um deine Daten zu übertragen oder zu sichern.

## Agora-Archive { #agora-archives }

Eine `.agora`-Datei ist ein versioniertes ZIP-Archiv (derzeit Format 6). Du entscheidest, welche Daten das Archiv enthalten soll.

- Unterhaltungen, Ausführungen, Nachrichten, Aufgaben, Schleifen und ihre Verknüpfungen
- Anhänge und Medien aus Werkzeugaufrufen und Entwürfen
- Aktives Gedächtnis, gespeicherte Erinnerungen und Fähigkeiten
- System-Prompts
- App-Einstellungen und eine selbst importierte Schriftart
- API-Schlüssel der Anbieter und andere Zugangsdaten, wenn du sie ausdrücklich auswählst

!!! warning "Schütze Archive mit Zugangsdaten"
    Zugangsdaten stehen unverschlüsselt im Archiv. Bewahre die Datei genauso sicher auf wie deine Zugangsdaten und schütze sie bei der Übertragung.

Vor dem Import zeigt Agora die enthaltenen Kategorien in einer Vorschau. Für Unterhaltungen, Gedächtnis, System-Prompts, Einstellungen und API-Schlüssel kannst du jeweils **Zusammenführen**, **Ersetzen** oder **Überspringen** wählen. Unterstützt deine App die Archivversion nicht, erscheint eine Fehlermeldung und du kannst den Import nicht bestätigen.

Beim Öffnen der Vorschau, beim Import und beim Export zeigt Agora jeweils einen Fortschrittsdialog an.

## Importe aus ChatGPT und Claude { #chatgpt-and-claude-imports }

Du kannst die ZIP-Dateien aus ChatGPT und Claude direkt importieren. Wähle in der Vorschau die gewünschten Unterhaltungen aus.

- Mit **Zusammenführen** fügst du die ausgewählten Unterhaltungen hinzu und behältst die anderen vorhandenen Unterhaltungen.
- Mit **Ersetzen** löschst du alle vorhandenen Unterhaltungen. Nur die ausgewählten importierten Unterhaltungen bleiben erhalten. Agora bittet dich vorher um eine zweite Bestätigung.

Ein Balken zeigt den Fortschritt in Prozent. Ein laufender Import lässt sich nicht abbrechen. Bei Anhängen aus Claude enthält der Export manchmal nur die Metadaten, ohne die eigentlichen Dateien.

## Automatische Sicherung { #automatic-backup }

Für automatische Sicherungen wählst du Ziel, Zeitplan, Kategorien und Aufbewahrungsdauer. Android plant die Sicherungen mit WorkManager. Je nach Energiespareinstellungen und Speicherzugriff kann sich der Zeitpunkt verschieben.

Siehe [Datenschutz und Sicherheit](privacy.md).
