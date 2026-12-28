# Häufige Fragen { #frequently-asked-questions }

## Leitet Agora Chat-Anfragen über einen eigenen Server weiter? { #does-agora-operate-a-chat-relay }

Nein. Agora speichert Unterhaltungen lokal und sendet Chat-Anfragen direkt von deinem Gerät an den gewählten Anbieter oder Endpunkt. Weitere Verbindungen entstehen etwa durch die Updateprüfung, ausdrücklich übermittelte Bewertungen oder Absturzberichte, Websuche, MCP, Embeddings, Bilddienste und die Remote-Shell. Siehe [Datenschutz und Sicherheit](privacy.md).

## Wo werden API-Schlüssel gespeichert? { #where-are-api-keys-stored }

Agora verschlüsselt Zugangsdaten normalerweise mit AES-256-GCM und verwendet dazu den Android Keystore. Die App kann ältere Werte im Klartext lesen. Schlägt die Verschlüsselung fehl, speichert sie den Wert im Klartext, damit er erhalten bleibt. Auch in Sicherungen liegen ausgewählte Zugangsdaten unverschlüsselt vor. Schütze deshalb dein Gerät und die Sicherungsdatei.

## Welche Schnittstellensprachen sind verfügbar? { #which-interface-languages-are-available }

Unter **Einstellungen → Sprache** kannst du die Systemsprache übernehmen oder eine [Sprache auswählen](language.md), darunter auch Polnisch. Fehlt eine Übersetzung im Handbuch, öffnet sich die englische Seite.

## Warum wird ein Modell nicht angezeigt? { #why-is-a-model-missing }

Öffne **Einstellungen → Modelle**, synchronisiere die Anbieter und aktiviere das Modell. Eigene Modelle kannst du auch manuell hinzufügen. Prüfe dabei die Zugangsdaten und die Basis-URL.

## Wie wirkt sich die Komprimierung auf den Verlauf aus? { #how-does-compact-affect-my-history }

Agora markiert, bis wohin die Unterhaltung zusammengefasst wurde. Die ursprünglichen Nachrichten bleiben erhalten. Während der Komprimierung kommen neue Nachrichten in die Warteschlange. Löschst du die Zusammenfassung, gilt wieder die vorherige Grenze. Siehe [Kontext](context.md).

## Nutzt Conch immer eine Ende-zu-Ende-Verschlüsselung? { #is-conch-always-end-to-end-encrypted }

Nur wenn du für das Conch-Gerät einen API-Schlüssel eingerichtet hast. Dann nutzt Conch einen signierten Schlüsselaustausch und verschlüsselt die Anfragen. Ohne API-Schlüssel überträgt Conch die Daten als unverschlüsseltes JSON. Dann schützt nur HTTPS die Übertragung, sofern du eine HTTPS-Adresse verwendest. Siehe [Remote-Shell (Conch)](shell.md).

## Ist die Alpine-Sandbox in allen Versionen verfügbar? { #are-local-models-available-in-every-build }

Ja. Die Versionen von Google Play und F-Droid unterstützen lokale Modelle und die optionale [Linux-Sandbox](sandbox.md). Nur mit der F-Droid-Version kannst du den gemeinsam genutzten Speicher in die Sandbox einbinden.

## Wie sichere ich Daten? { #how-do-i-back-up-data }

Öffne **Einstellungen → Datenkontrolle** und wähle den Export. Du bestimmst, welche Kategorien und Zugangsdaten das ZIP-Archiv mit der Endung `.agora` enthält. Siehe [Import und Export](import-export.md).
