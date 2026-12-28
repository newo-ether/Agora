# Websuche { #web-search }

Unter **Einstellungen → Websuche** wählst du den Suchdienst und die Anzahl der Ergebnisse aus.

Einige Anbieter bieten eine eigene Suche an, die du im Eingabefeld aktivieren kannst. **OpenAI-Suche** verwendet die Responses API und funktioniert auch mit einem ChatGPT-Konto. **DeepSeek-Suche** steht für DeepSeek und DeepSeek Account zur Verfügung. **Google-Suche** nutzt die Google-Suche von Gemini. Die Schalter wirken unabhängig voneinander und vom allgemeinen Werkzeug **Websuche**.

## Anbieter { #providers }

Agora unterstützt Brave, Kagi, Serper, Tavily, Exa, DeepSeek, SearXNG und DuckDuckGo. Die meisten Dienste benötigen Zugangsdaten. Für SearXNG gibst du die URL der Instanz an. DuckDuckGo und Exa funktionieren auch ohne API-Schlüssel. Standardmäßig liest Agora die Ergebnisse von DuckDuckGo aus, soweit sie verfügbar sind. Exa bietet einen öffentlichen MCP-Endpunkt ohne Schlüssel an.

Die Websuche ist standardmäßig aktiviert. Du kannst 1 bis 10 Ergebnisse auswählen. Voreingestellt sind 5.

## DeepSeek { #deepseek }

Die eigenständige DeepSeek-Suche benötigt einen [API-Schlüssel](https://platform.deepseek.com/api_keys). Gib einen eigenen Suchschlüssel ein oder aktiviere **Gespeicherten DeepSeek-Schlüssel verwenden**, um den aktiven Schlüssel des DeepSeek-Anbieters zu nutzen. Der eigene Suchschlüssel bleibt gespeichert. Ist der Anbieterschlüssel nicht verfügbar, schalte die Wiederverwendung aus, um den Suchschlüssel zu nutzen. Eine Anmeldung bei DeepSeek Account ersetzt den API-Schlüssel nicht.

## Exa { #exa }

Exa ist eine neuronale Such-API, die Seiten-Highlights anstelle von einfachen Snippets zurückgibt. Die Abfrage wird sowohl als Suchtext als auch als Zielobjekt gesendet, und die Highlights jedes Ergebnisses werden zur Beschreibung, die das Modell sieht.

- **Ohne Schlüssel** sendet Agora die Anfrage als Werkzeugaufruf `web_search_exa` an den öffentlichen MCP-Endpunkt von Exa (`https://mcp.exa.ai/mcp`). Der Endpunkt liefert einen Ereignisstrom. Im Textblock stehen für jedes Ergebnis `Title:`, `URL:`, `Published:`, `Author:` und `Highlights:`. Die Ergebnisse sind durch `---` getrennt.
- **Mit Schlüssel** von [dashboard.exa.ai](https://dashboard.exa.ai) nutzt Agora den kostenpflichtigen REST-Endpunkt (`https://api.exa.ai/search`). Die Anfrage enthält den Schlüssel im Header `x-api-key` und fordert `highlights` direkt als JSON an.

In beiden Fällen begrenzt Agora die Anzahl der Ergebnisse lokal auf den eingestellten Wert.

## Datenfluss { #data-flow }

Abfragen werden direkt an den ausgewählten Suchanbieter gesendet. Zurückgegebene Snippets und Links können in der Konversation als Werkzeugdaten gespeichert und während der Agentic-Schleife an das Chat-Modell gesendet werden. Anbieterrichtlinien, Kontingente und Verfügbarkeit liegen außerhalb von Agora und können sich ändern.

Siehe [Werkzeugaufrufe](tools.md) und [Datenschutz und Sicherheit](privacy.md).
