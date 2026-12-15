# Lokale Modelle { #local-models }

Agora kann GGUF-Sprachmodelle für die Inferenz von Lama.cpp auf dem Gerät importieren.

## Import { #import }

Öffnen Sie **Einstellungen → Anbieter → Lokal** und importieren Sie eine GGUF-Datei. Agora kopiert das Modell in den von App verwalteten Speicher; Eine optionale multimodale Projektionsdatei kann bei Unterstützung zugeordnet werden. Importierte Modelle werden automatisch aktiviert und können aus **Einstellungen → Modelle** oder der Chat-Modellauswahl ausgewählt werden.

Wählen Sie **Empfohlene Modelle** im lokalen Modell-Editor oder während der Einrichtung. Tippen Sie auf das Download-Symbol, um zu starten. Tippen Sie auf den Ring, um anzuhalten, und setzen Sie dann das Wiedergabesymbol fort oder entfernen Sie den teilweisen Download mit ×.

Wählen Sie zwischen QWEN3.5 (0.8B, 2B, 4B), Gemma 4 (E2B IT, E4B IT) und MiniCPM5 (1B, 2B). Versuchen Sie auf Geräten mit begrenztem Speicher zuerst QWEN3.5 0.8B oder MiniCPM5 1B. Wählen Sie für Qwen3.5 und Gemma 4 **mmproj** vor dem Download aus, um den passenden Vision-Projektor für die Bildeingabe einzuschließen. Die Größe und der Fortschritt decken dann beide Dateien ab. Lassen Sie es nur für Text deaktivieren.

## Konfigurieren und verwenden { #configure-and-use }

Modellspezifische Kontext- und Generierungsfähigkeit hängen vom GGUF und dem verfügbaren Gerätespeicher ab. Große Kontextgrößen und -modelle erfordern mehr RAM und können bei eingeschränkten Geräten langsam oder fehlschlagen.

## Löschen { #delete }

Durch das Löschen eines importierten lokalen Modells werden die verwaltete GGUF von Agora und die zugehörige Projektionsdatei entfernt. Es löscht keine nicht verwandte Quelldatei außerhalb des verwalteten Speichers von Agora.

Überprüfen Sie [Modelle](models.md), [Generierungsparameter](generation.md) und [Datenschutz und Sicherheit](privacy.md). Nur die F-Droid-Version enthält die separate Alpen-Sandbox. Sie brauchen es nicht, um Modelle mit llama.cpp auszuführen.
