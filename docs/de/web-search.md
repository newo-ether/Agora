# Websuche { #web-search }

Öffnen Sie **Einstellungen → Websuche**, um ein Such-Back-End und Ergebnisanzahl auszuwählen.

Unterstützt der Provider einen eigenen Suchdienst, können Sie ihn auch über das Feld Message verwenden. **OpenAI-Suche** Verwendet Antworten, einschließlich ChatGPT Konto. **DeepSeek-Suche** steht für DeepSeek und DeepSeek Account zur Verfügung. **Google-Suche** Verwendet Gemini-Erdung. Jeder beschriftete Schalter steuert die Suche dieses Anbieters getrennt vom allgemeinen **Websuche**-Tool.

## Anbieter { #providers }

Agora Unterstützt Brave, Kagi, Serper, Tavily, Exa, SearXNG und DuckDuckGo. Die meisten erfordern Anmeldeinformationen; SearXNG erfordert die Instanz-URL. DuckDuckGo und EXA arbeiten ohne API-Schlüssel. Standardmäßig versucht Agora, Ergebnisse von DuckDuckGo zu extrahieren. EXA bietet einen öffentlichen MCP-Endpunkt, der keinen Schlüssel erfordert.

Die Websuche ist standardmäßig aktiviert. Die Standardergebnisanzahl ist 5 und kann von 1–10 eingestellt werden.

## Exa { #exa }

Exa ist eine neuronale Such-API, die Seiten-Highlights anstelle von einfachen Snippets zurückgibt. Die Abfrage wird sowohl als Suchtext als auch als Zielobjekt gesendet, und die Highlights jedes Ergebnisses werden zur Beschreibung, die das Modell sieht.

- **Ohne Schlüssel.** Suchanfragen gehen zu Exa Public MCP Endpunkt (`https://mcp.exa.ai/mcp`) als `web_search_exa`-Werkzeugaufruf, der keine Anmeldeinformationen benötigt. Der Endpunkt antwortet als Ereignisstream, dessen Textblock `Title:`, `URL:`, `Published:`, `Author:` und `Highlights:` für jedes Ergebnis durch `---` getrennt auflistet.
- **Mit Schlüssel.** Ein Schlüssel von [dashboard.exa.ai](https://dashboard.exa.ai) schaltet diesen Anbieter mit `x-api-key` auf den abgerechneten REST-Endpunkt (`https://api.exa.ai/search`) und fordert `highlights` Inhalte direkt als JSON an.

Beide Pfade begrenzen die Ergebnisse auf die konfigurierte Zählung lokal.

## Datenfluss { #data-flow }

Abfragen werden direkt an den ausgewählten Suchanbieter gesendet. Zurückgegebene Snippets und Links können in der Konversation als Werkzeugdaten gespeichert und während der Agentic-Schleife an das Chat-Modell gesendet werden. Anbieterrichtlinien, Kontingente und Verfügbarkeit liegen außerhalb von Agora und können sich ändern.

Siehe [Werkzeugaufrufe](tools.md) und [Datenschutz und Sicherheit](privacy.md).
