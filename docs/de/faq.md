# Häufige Fragen { #frequently-asked-questions }

## Leitet Agora Chat-Anfragen über einen eigenen Server weiter? { #does-agora-operate-a-chat-relay }

Nein Konversationen werden lokal gespeichert und Chat-Anfragen gehen vom Gerät zum von Ihnen konfigurierten Anbieter oder Endpunkt. Agora führt weitere optionale Netzwerkzugriffe aus, etwa für Updateprüfungen, ausdrücklich übermittelte Bewertungen oder Absturzberichte, die Websuche, MCP, Embeddings, Bilddienste und die Remote-Shell. Siehe [Datenschutz und Sicherheit](privacy.md).

## Wo werden API-Schlüssel gespeichert? { #where-are-api-keys-stored }

Geheime Einstellungen verwenden normalerweise einen AES-256-GCM-Umschlag, der vom Android-Keystore unterstützt wird. Legacy-Werte werden als Klartext akzeptiert, und Verschlüsselungsfehler greifen absichtlich wieder in den Klartext zurück, anstatt den Wert zu verlieren. Wenn Sie Geheimnisse in ein Backup aufnehmen, sind sie auch in diesem Archiv unverschlüsselt. Schützen Sie das Gerät und die Datei entsprechend.

## Welche Schnittstellensprachen sind verfügbar? { #which-interface-languages-are-available }

Systemstandard plus Englisch, Arabisch, Deutsch, Spanisch, Französisch, Japanisch, Koreanisch, brasilianisches Portugiesisch, Russisch, Vietnamesisch, vereinfachtes Chinesisch und traditionelles Chinesisch. Das Webhandbuch kann auf Englisch zurückgreifen, wenn eine gepflegte Übersetzung nicht verfügbar ist.

## Warum wird ein Modell nicht angezeigt? { #why-is-a-model-missing }

Öffnen Sie **Einstellungen → Modelle**, synchronisieren Sie Anbieter und aktivieren Sie das Modell. Benutzerdefinierte Modelle können auch manuell hinzugefügt werden. Anmeldeinformationen und Basis-URLs müssen gültig sein.

## Wie wirkt sich Compact auf den Gesprächsverlauf aus? { #how-does-compact-affect-my-history }

Compact markiert, bis wohin die Unterhaltung zusammengefasst wurde. Die ursprünglichen Nachrichten bleiben erhalten. Während der Erstellung landen neue Nachrichten wie bei jeder anderen Generierung in der Warteschlange. Wenn Sie die Kapsel löschen, wird die vorherige Grenze wiederhergestellt und der Gesprächsinhalt bleibt erhalten. Siehe [Kontext](context.md).

## Nutzt Conch immer eine Ende-zu-Ende-Verschlüsselung? { #is-conch-always-end-to-end-encrypted }

Nur wenn das Conch-Gerät einen API-Schlüssel hat. Authentifizierte Conch-Anforderungen verwenden den signierten Schlüsselaustausch und das verschlüsselte Anforderungsprotokoll. Ein leerer Schlüsselserver akzeptiert Plain JSON auf der Anwendungsebene und stützt sich nur auf HTTPS, wenn seine URL HTTPS verwendet. Siehe [Remote-Shell (Conch)](shell.md).

## Ist die Alpine-Sandbox in allen Versionen verfügbar? { #are-local-models-available-in-every-build }

Die Verfügbarkeit der Alpine Sandbox hängt von der Version der App ab. Die über F-Droid verteilte Version enthält die Sandbox-Funktionen in diesem Handbuch. Die Google Play-Version enthält sie nicht.

## Wie sichere ich Daten? { #how-do-i-back-up-data }

Verwenden Sie **Einstellungen → Import und Export**. Die `.agora`-Datei ist ein Zip-Archiv mit auswählbaren Kategorien und optionalen Geheimnissen. Siehe [Import und Export](import-export.md).
