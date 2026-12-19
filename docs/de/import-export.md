# Import und Export { #import-export }

Öffnen Sie **Einstellungen → Import und Export**, um Agora-Daten zu verschieben oder zu sichern.

## Agora Archive { #agora-archives }

Eine `.agora`-Datei ist ein versioniertes ZIP-Archiv (derzeit Format 4). Abhängig von den ausgewählten Kategorien kann es enthalten:

- Konversationen, Läufe, Nachrichten, Aufgaben, Schleifen und zugehörige Graphdaten;
- Anhänge, Werkzeugmedien und Entwurfsmedien;
- aktives Gedächtnis, gespeicherte Erinnerungen und Fähigkeiten;
- Systemaufforderungen;
- Anwendungseinstellungen und eine importierte benutzerdefinierte Schriftart;
- Provider-API-Schlüssel und andere Geheimnisse, nur wenn explizit ausgewählt.

!!! warning "Schützen Sie Archive, die Geheimnisse enthalten"
    Enthaltene Geheimnisse werden unverschlüsselt im Archiv gespeichert. Speichern und übertragen Sie diese Datei so sorgfältig wie die ursprünglichen Anmeldeinformationen.

Vor einem nativen Import lädt Agora eine Vorschau und listet die vorhandenen Kategorien auf. Wählen Sie **Zusammenführen**, **Ersetzen** oder **Überspringen** unabhängig für Gespräche, Speicher, Systemansagen, Einstellungen und API-Schlüssel. Eine Archivversion, die die installierte App nicht unterstützt, zeigt einen Fehler an und deaktiviert die Importbestätigung.

Native Vorschau-Laden, -Import und -Export Verwenden Sie Dialoge mit den Namen **Wird geladen…**, **Importieren…** und **Exportieren…**.

## ChatGPT und Claude Importe { #chatgpt-and-claude-imports }

ChatGPT und Claude Export-ZIP-Dateien können direkt importiert werden. Vorschau des Exports und wählen Sie die zu importierenden Konversationen aus.

- **Zusammenführen** Hält andere vorhandene Gespräche und importiert die ausgewählten Konversationen.
- **Ersetzen** Löscht alle vorhandenen Konversationen und behält nur die ausgewählten importierten Konversationen bei. Agora zeigt eine zweite destruktive Bestätigung, bevor sie beginnt.

Diese Importe verwenden einen nicht stornierbaren prozentualen, prozentualen linearen Fortschrittsdialog. Claude-Anhangsdatensätze können abhängig vom Quellexport Metadaten ohne die ursprünglichen Anhangsbytes enthalten.

## Automatische Sicherung { #automatic-backup }

WorkManager kann regelmäßige Sicherungen mit einem ausgewählten Ziel, Zeitplan, Kategoriensatz und Aufbewahrungsrichtlinie erstellen. Android-Hintergrundplanung ist die beste Leistung; Batterierichtlinien und Speicherzugriff können das Timing beeinflussen.

Siehe [Datenschutz und Sicherheit](privacy.md).
