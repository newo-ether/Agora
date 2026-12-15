# MCP { #model-context-protocol-mcp }

Agora kann eine Verbindung zu Remote-MCP-Servern herstellen und ihre Tools für unterstützte Chat-Modelle aussetzen.

## Fügen Sie einen Server hinzu { #add-a-server }

1. Öffnen Sie **Einstellungen → MCP**.
2. Tippen Sie auf **MCP-Server hinzufügen**.
3. Wählen Sie **Streamable HTTP** oder **SSE**.
4. Geben Sie einen Anzeigenamen und eine http:// oder https:// Server-URL ein.
5. Fügen Sie nur die vom Server benötigten benutzerdefinierten HTTP-Header hinzu, und speichern Sie dann.

Streamable HTTP ist der aktuelle Transport. SSE ist für ältere MCP-Server verfügbar.

Benutzerdefinierte Header-Werte verwenden den gleichen geheimen Einstellungsspeicher wie API-Schlüssel: Normalerweise ein Android Keystore AES-GCM-Umschlag mit Legacy- / Verschlüsselungsfehler-Plantext-Fallback. Sie können Autorisierungstoken enthalten, schützen also das Gerät und exportieren und fügen keine Header hinzu, die der Server nicht benötigt.

## Verbindungs- und Werkzeugerkennung { #connection-and-tool-discovery }

Ein aktivierter Server verbindet sich im Hintergrund. Sein Status wird als **Bereit**, **Verbindung wird hergestellt**, **Verbunden** oder **Verbindungsfehler** angezeigt. Verwenden Sie **Neu verbinden** über das Server-Menü oder den Editor, um die Erkennung zu wiederholen.

Nach einer erfolgreichen Verbindung listet Agora die Tools des Servers auf. Jedes entdeckte Werkzeug ist standardmäßig aktiviert. Öffnen Sie den Server-Editor, um einzelne Tools zu deaktivieren. Das Deaktivieren des Servers macht alle Tools nicht verfügbar, ohne die Konfiguration zu löschen.

Modelle erhalten drei feste MCP-Einträge. `mcp_list_servers` Listet aktivierte Server mit stabilen IDs, lokalem Verbindungsstatus und verfügbaren Werkzeugzahlen auf, einschließlich nicht verfügbarer Server und Server ohne Tools. Es verbindet oder aktualisiert nicht und lässt Endpunkt-URLs, Header und Fehlerdetails aus. `mcp_search_tools` entdeckt verfügbare Tools und gibt ihre vollständigen Eingabeschemas zurück; `mcp_call_tool` Ruft eine exakt entdeckte `tool_id` mit einem `arguments` Objekt auf. Der Server validiert werkzeugspezifische Argumente.

Die Suche ist standardmäßig global; Die erste Auflistung ist optional. Die Suche unterstützt Keywords, Leer-Query-Browsing, exakte `server_id`-Filterung und Paginierung. Unbekannte oder deaktivierte Server-IDs return `invalid_server`; Aktivierte Server, die derzeit nicht verbunden sind, geben `server_unavailable` zurück. Ein gültiger verbundener Server ohne übereinstimmende Tools gibt eine leere Seite zurück. Eine Suchfunktion wird nie stillschweigend auf die globale Suche zurückgeführt. Nur verbundene, aktivierte Tools können entdeckt oder aufgerufen werden.

Verzeichnis-Lese-, Such- und Anrufe verwenden die normale Tool-Pipeline von Agora und ihre Ergebnisse bleiben im Konversationsverlauf. Das Ändern von Servern oder deren Werkzeuglisten schreibt die drei Eintragsdefinitionen oder früheren Ergebnisse nicht um, so dass die Wiederverwendungsberechtigung für die Eingabeaufforderungscache beibehalten wird. Das Hinzufügen des Listeneintrags ändert dieses Präfix einmal; Die tatsächlichen Treffer sind immer noch abhängig von Anbieter, Modell, Systemaufforderung, Kontextfenster und Cache-Lebensdauer.

## Bearbeiten oder entfernen Sie einen Server { #edit-or-remove-a-server }

Tippen Sie auf einen Server, um seinen Transport, Namen, URL, benutzerdefinierte Header, Verbindungsstatus und aktivierte Tools zu bearbeiten. Verwenden Sie das Überlaufmenü des Servers, um es erneut zu verbinden oder zu löschen.

Das Löschen eines Servers entfernt seine Konfiguration und macht die Tools nicht verfügbar. Der vorhandene Gesprächsverlauf wird beibehalten.

## Sicherheit { #security }

Ein MCP-Server kann durch seine Tools externe Nebenwirkungen verursachen. Verbinden Sie nur Server, denen Sie vertrauen, überprüfen Sie deren Werkzeugliste und gewähren Sie die engsten Anmeldeinformationen. Bevorzugen Sie HTTPS außerhalb eines vertrauenswürdigen lokalen Netzwerks.

## Störungssuche { #troubleshooting }

### Verbindungsfehler { #connection-error }

- Bestätigen Sie, dass die URL vom Android-Gerät aus erreichbar ist.
- Stellen Sie sicher, dass der ausgewählte Transport mit dem Server übereinstimmt.
- Überprüfen Sie die Authentifizierungsheader und Serverprotokolle.
- Verwenden Sie **Neu verbinden** nach dem Wechsel des Servers.

### Es werden keine Werkzeuge angezeigt { #no-tools-appear }

- Bestätigen Sie, dass der Server aktiviert ist und meldet **Verbunden**.
- Verbinden, um die Erkennung zu aktualisieren.
- Öffnen Sie den Editor und stellen Sie sicher, dass die einzelnen Tools aktiviert sind.

### Ein Werkzeug wird dem Modell nicht angeboten { #a-tool-is-not-offered-to-the-model }

Der aktive Modell/Provider muss das Aufrufen von Tools unterstützen. Stellen Sie außerdem sicher, dass der Server und das spezifische Tool beide aktiviert sind.
