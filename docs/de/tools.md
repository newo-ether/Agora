# Werkzeugaufrufe { #agentic-tools }

Agora kann ein Modell über mehrere Generationsdurchgänge hinweg Tools aufrufen.

## Verfügbare Funktionen { #available-capabilities }

Abhängig von Einstellungen, Build und Anbieterunterstützung umfassen die Tools:

- Websuche
- Bildgenerierung
- Aktiver und gespeicherter Speicher
- Suche in der Vergangenheit
- MCP Server
- Tasks und Loops Automatisierung
- Remote-Conch-/SSH-Befehle, dauerhafte Auftragsverwaltung, Dateioperationen und `file_view_image`
- Die F-Droid Alpine Sandbox

## Telefonverwendung { #phone-use }

Unter Einstellungen → Extras → Telefonverwendung wird **Maximale Screenshots** standardmäßig auf 5 gesetzt. Der Slider bietet 1 bis 16 Bilder, mit **Unbegrenzt** rechts von 16. Eine numerische Grenze sendet nur die neuesten Bilder von integrierten Telefontools. Unbegrenzt entfernt diese Zählgrenze. Änderungen gelten für neue Generationen. Keine der Optionen löscht Screenshots aus der Konversation oder wirkt sich auf Benutzeranhänge, generierte Bilder oder Bilder von anderen Tools aus.

## Fragen Sie Benutzer { #ask-user }

Interaktionseinstellungen steuern, ob das Modell Ihnen eine Frage stellen kann. Fragen blockieren Warten Sie standardmäßig fünf Minuten lang auf Ihre Antwort. Der Timeout-Slider verfügt über sieben Presets: 1, 2, 5, 10, 15, 30 und 60 Minuten und speichert, wenn Sie ihn freigeben. Ein Fragesatz teilt eine Zeitüberschreitung. Wenn es abläuft, werden die eingereichten Antworten aufbewahrt und die anderen Fragen werden unbeantwortet zurückgegeben. Nicht blockierende Fragen bleiben verfügbar, während das Modell weiter funktioniert. Änderungen gelten für neue Generationen.

## Berechtigungen und Standardeinstellungen { #permissions-and-defaults }

Die Websuche, der aktive Speicher, der gespeicherte Speicher, der Zugriff auf die Vergangenheit und die Berechtigung für die globale Shell sind standardmäßig aktiviert. Shell-Aufrufe erfordern weiterhin ein konfiguriertes Gerät, und die Bestätigungsrichtlinie bleibt maßgeblich. Automatisierungstools sind standardmäßig deaktiviert. Die MCP-Verfügbarkeit wird pro Server und pro Tool gesteuert.

Werkzeugaufrufe und Ergebnisse werden Teil des Gesprächsprotokolls und können bei nachfolgenden Durchgängen an das ausgewählte Modell gesendet werden. Externe Tools erhalten die für ihren Aufruf erforderlichen Argumente. Überprüfen Sie jeden Server und jede Berechtigung, bevor Sie ihn aktivieren.

Bildgenerierungs- und Einbettungsnachweise stammen von ausgewählten Anbietern. Sie sind keine separaten universellen Werkzeuggeheimnisse. Siehe [MCP](mcp.md), [Automatisierung](automation.md), [Remote-Shell (Conch)](shell.md) und [Datenschutz und Sicherheit](privacy.md).
