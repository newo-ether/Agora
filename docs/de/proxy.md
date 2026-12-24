# Netzwerkproxy { #network-proxy }

Öffnen Sie **Einstellungen → Netzwerkproxy**, um den gemeinsam genutzten HTTP-Client-Datenverkehr von Agora über einen konfigurierten Proxy zu leiten.

## Umfang { #scope }

Der Proxy kann sich auf Anbieteranforderungen, Modellsynchronisierung, Websuche, MCP über HTTP, Aktualisierungsprüfungen und explizit übermittelte Bewertungs- / Absturzberichte auswirken, wenn diese Pfade den freigegebenen Client verwenden. Es ist nicht transparent proxy:

- Direkte SSH-Verbindungen
- Lokale Lama.cpp-Inferenz
- Prozesse und Vernetzung innerhalb der Alpine Sandbox

Das Ziel sieht möglicherweise immer noch Datenverkehrsmetadaten, und der Proxy-Operator kann den Verkehr gemäß der Verschlüsselung des Transports beobachten.

## Authentifizierung und Umgehung { #authentication-and-bypass }

Konfigurieren Sie den Proxy-Typ, den Host, den Port, den optionalen Benutzernamen / das Passwort und die von der Benutzeroberfläche akzeptierten Umgehungsregeln. Testen Sie die Route, bevor Sie sich darauf verlassen. Ein Proxy-Passwort wird nur dann in einen Agora-Export aufgenommen, wenn die Kategorie Secrets/API-Key explizit ausgewählt ist.

Siehe [Datenschutz und Sicherheit](privacy.md).
