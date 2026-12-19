# API-Anbieter { #api-providers }

Öffnen Sie **Einstellungen → Anbieter** und wählen Sie dann einen Anbieter aus, um seinen Endpunkt, Protokoll, Anmeldeinformationen oder lokale Modelle zu bearbeiten.

## Eingebaute Anbieter { #built-in-providers }

Agora enthält Konfigurationen für OpenAI, Anthropic, Google Gemini, DeepSeek, DashScope/Qwen, OpenRouter, OpenCode GO, Command Code, Groq, Ollama und lokale Modelle. Anbieterkataloge und Endpunktverhalten können sich unabhängig von der App ändern.

Für einen Remote-Anbieter zeigt das Feld Basis-URL seine effektive integrierte Standardeinstellung an, wenn keine Überschreibung gespeichert wird. Anbieter ohne integrierten Endpunkt können stattdessen einen Platzhalter anzeigen. Eine leere Override wird wieder auf den Standard des Anbieters aufgelöst, in dem eine vorhanden ist. Basis-URL-Bearbeitungen werden nach einer Pause von 500 ms automatisch gespeichert. Es gibt keine separate Speicheraktion.

### Kontoanmeldung { #account-sign-in }

Wählen Sie **ChatGPT-Konto** oder **DeepSeek-Konto**, um sich mit dem entsprechenden Service anzumelden. Das ChatGPT-Konto verwendet immer die Antwort-API. Verfügbare Modelle, Denkstufen und Serviceebenen hängen vom Anbieter und Modell ab. **Schnell** Ändert die Servicestufe getrennt vom Denkaufwand.

## Benutzerdefinierte Anbieter { #custom-providers }

Ein benutzerdefinierter Endpunkt kann ein OpenAI-kompatibles, Google- oder Anthropic-Protokoll verwenden. Konfigurieren Sie die Basis-URL und das Protokoll so, dass sie zum Server passen. Die Modellsynchronisierung folgt dem ausgewählten Protokoll, und Modelle können weiterhin manuell hinzugefügt werden, wenn die Erkennung nicht verfügbar ist.

**Responses API** Wechselt vom Chat-Abschluss zum `/responses` Endpunkt des Anbieters. Es ist für den integrierten OpenAI-Anbieter und benutzerdefinierte Anbieter verfügbar, die das OpenAI-kompatible Protokoll verwenden.

## API-Schlüssel { #api-keys }

Ein Anbieter kann mehrere benannte API-Schlüssel speichern. Wählen Sie das Optionsfeld neben einer Taste aus, um es für diesen Anbieter zu aktivieren. Tasten können unabhängig hinzugefügt, bearbeitet oder gelöscht werden.

API-Schlüssel werden in den Einstellungen und nicht in der Raumkonversationsdatenbank gespeichert. `SecretCrypto` Wendet normalerweise einen Android Keystore-AES-256-GCM-Umschlag an, aber der Legacy-Klartext bleibt lesbar und der Verschlüsselungsfehler wird eher in den Klartext zurückgesetzt, als der Wert zu verlieren. Requests senden die aktiven Anmeldeinformationen nur bei Bedarf an das konfigurierte Ziel. Da die Basis-URL den kontaktierten Server bestimmt, überprüfen Sie benutzerdefinierte Endpunkte sorgfältig.

## OpenAI-Eingabeaufforderung zwischendurch { #openai-prompt-caching }

OpenAI und ChatGPT-Konto senden dieselbe Konversations-ID wie `prompt_cache_key` über gewöhnliche Runden und Tool-Aufrufe. Verwenden Sie auf einem benutzerdefinierten OpenAI-kompatiblen Endpunkt **Erweitert → Cache**, um diesen Schlüssel zu steuern. Wenn Sie es ausschalten, wird der Schlüssel weggelassen und das übliche Systemnachrichtenformat des Endpunkts beibehalten.

Für GPT-6.2 und höher platziert Agora am Anfang wiederverwendbare Anleitung als Entwicklerbotschaft. OpenAI- und Cache-fähige benutzerdefinierte Endpunkte verwenden dieses Layout für beide APIs. Der Dienst entscheidet, wie viele Token er wiederverwenden kann. Änderungen am Modell, Werkzeugen oder frühen Anweisungen können Cache-Reads reduzieren. Siehe [OpenAI-Eingabeaufforderung zwischendurch](https://developers.openai.com/api/docs/guides/prompt-caching).

## Anthropic Cache { #anthropic-cache }

Für den integrierten Anthropic-Provider und benutzerdefinierten Anbieter, die das Anthropic-Protokoll verwenden, wird **Erweitert** unterhalb der API-Schlüssel angezeigt. **Cache** ist standardmäßig aktiviert. Während aktiviert, bietet **Cache-Dauer** **5m** und **1h** an, wobei **1h** standardmäßig ausgewählt ist. Jeder Anbieter speichert Änderungen sofort.

Wenn Sie den Cache ausschalten, wird die Anforderungsmarkierung der obersten Ebene `cache_control` von Agora weggelassen und die ausgewählte Dauer für später beibehalten. Es deaktiviert das Caching, das von einem Relais hinzugefügt wurde. Passen Sie die Dauer an Ihre Relay-Richtlinie an oder deaktivieren Sie die Markierung von Agora, wenn das Relais das Caching verwaltet. Das Ändern eines benutzerdefinierten Anbieters in ein anderes Protokoll blendet diese Steuerelemente aus, ohne ihre Werte zu löschen.

## Lokale Modelle { #local-models }

Der **Lokal**-Anbieter importiert Chat-Modelle aus GGUF-Dateien. Jeder Eintrag hat eine Modell-ID und einen Alias, Kontextgröße, Temperatur, Top P und maximale Ausgabe-Token-Einstellung. Ein optionaler Vision-Projektor (`.mmproj`) fügt Sehunterstützung hinzu und wird in der Modellreihe angezeigt.

Verwenden Sie **Leerlaufzeit des Modells** unter Advanced, um auszuwählen, wie lange ein nicht verwendetes lokales Modell geladen bleibt, bevor Agora es entlädt. Durch das Löschen eines lokalen Eintrags werden das app-eigene Modell und die Projektorkopien entfernt. Wenn eine Bearbeitung einen Projektor ersetzt oder entfernt, entfernt Agora die alte Projektorkopie.

Optionale Exporte können Anbietergeheimnisse enthalten, diese Geheimnisse sind jedoch im Archiv unverschlüsselt. Siehe [Modelle](models.md), [Lokale Modelle](local-model.md), [Import und Export](import-export.md) und [Datenschutz und Sicherheit](privacy.md).
