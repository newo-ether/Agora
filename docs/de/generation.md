# Generierungsparameter { #generation }

Öffnen Sie **Einstellungen → Generierung**, um Standardanforderungsparameter zu konfigurieren. Konversationsspezifische Überschreibungen können diese Werte ersetzen.

## Gemeinsame Parameter { #common-parameters }

- Temperaturregelung Zufälligkeit.
- Top P Limits kumulative Wahrscheinlichkeitsmasse.
- Top K Limits Kandidaten-Tokens wurden unterstützt.
- Maximale Ausgabe-Tokens begrenzt die generierte Antwort.
- Häufigkeits- und Präsenzstrafen entmutigen die Wiederholung, wo unterstützt.

Agora sendet nur Parameter, die vom ausgewählten Anbieterprotokoll unterstützt werden.

## Denken { #thinking }

Aktivieren Sie ein Denkbudget und wählen Sie entweder ein Token-Budget oder eine unterstützte Argumentationsebene: **Sehr niedrig**, **Niedrig**, **Mittel**, **Hoch**, **Sehr hoch** oder **Maximum**. Anbieter- und Modellunterstützung variiert; Nicht unterstützte Steuerelemente werden möglicherweise von diesem Anbieteradapter ignoriert oder übersetzt.

## OpenAI-kompatible Servicestufe { #openai-compatible-service-tier }

Bei kompatiblen Endpunkten kann die Serviceebene **Aus**, **Automatisch**, **Standard**, **Flexibel** oder **Schnell** sein. Verfügbarkeit, Latenz und Abrechnung werden vom Anbieter gesteuert.

## Bildqualität { #image-quality }

Die Bildqualität gilt für neue Bilder Agora bereitet die Modelleingabe vor, einschließlich Anhänge, Werkzeugbilder, generierte Bilder, Telefon-Screenshots, PDF-Seiten und Video-Frames. Wählen Sie Licht (1024 px / JPEG 75), ausgeglichen (2048 px / JPEG 80, Standard), hoch (4096 px / JPEG 95) oder benutzerdefinierte. Custom unterstützt eine längste Kante von 128 bis 8192 px und JPEG-Qualität von 1 bis 100. Einstellungen sofort speichern; Benutzerdefinierte Werte bleiben beim Umschalten von Presets verfügbar. Bilder mit Transparenz Verwenden Sie PNG. Vorhandene Rasterbilder werden nie vergrößert.

Die Änderung der Qualität wirkt sich auf die nachfolgende Verarbeitung aus. Abgeschlossene Anhänge, Verlaufs- und Warteschlangenanfragen behalten ihre vorhandenen Bildbytes. PDF- und Video-Batches behalten die ausgewählte Qualität bei der Bearbeitung bei. Remote-Session-Bilder behalten ihre ursprünglich empfangenen Bytes bei.

## Zugehörige Einstellungen { #related-settings }

Context Budgeting und Compact werden unter [Kontext](context.md) separat konfiguriert. Automatische Titel verwenden [Titelgenerierung](title-generation.md) und bildspezifische Standardeinstellungen [Bildgenerierung](image-generation.md).
