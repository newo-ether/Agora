# Bildtranskription { #image-transcription }

Öffnen Sie **Einstellungen → Bildtranskription**, um die automatische Bildbeschreibung / -transskription für Modelle zu konfigurieren, die sie benötigen.

## Steuerung { #controls }

- Aktivieren oder deaktivieren Sie die Bildtranskription.
- Wählen Sie das Transkriptionsmodell aus.
- Bearbeiten Sie die Transkriptionsaufforderung.
- Wählen Sie die Ziel-Chat-Modelle aus, die die Transkription verwenden sollen.
- Stellen Sie die Chargengröße von 1–10 (Standard 3) ein.

Das ausgewählte Transkriptionsmodell verwendet den API-Schlüssel und die Basis-URL des konfigurierten Anbieters. Bilder und die Eingabeaufforderung werden an diesen Anbieter gesendet, wenn die Transkription ausgeführt wird. Standardmäßig sind keine Zielmodelle aktiviert, obwohl die Einstellung für die Masterfunktion möglicherweise aktiviert ist.

Anbietergrenzen, Bildgröße und Chargengröße wirken sich auf die Latenz und Zuverlässigkeit aus. Für eine kleinere Charge gibt es keine universelle Genauigkeitsgarantie.

Siehe [Modelle](models.md) und [Datenschutz und Sicherheit](privacy.md).
