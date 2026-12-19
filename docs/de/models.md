# Modelle { #models }

Öffnen Sie **Einstellungen → Modelle**, um das Standardmodell auszuwählen und festzulegen, welche der eingerichteten Modelle Agora verwenden darf.

## Standardmodell { #default-model }

Wählen Sie das Modell aus, das für Unterhaltungen ohne eigene Modellauswahl verwendet wird. Hier und in der Modellauswahl im Chat erscheinen nur aktivierte Modelle.

## Benutzerdefinierte Modelle { #custom-models }

Wenn der Anbieter die benötigte ID nicht zurückgibt, fügen Sie das Modell manuell hinzu. Jeder Eintrag speichert einen Anbieter, die RAW-Modell-ID des Anbieters und einen optionalen Anzeigealias. Der Editor hält den Anbieter und die RAW-ID getrennt; Wenn kein expliziter Alias gespeichert ist, kann Agora einen abgeleiteten freundlichen Alias anzeigen.

Benutzerdefinierte Modelle werden nach Anbieter gruppiert. Aktivieren oder deaktivieren Sie sie mit ihren Kontrollkästchen oder öffnen Sie einen Eintrag, um ihn zu bearbeiten oder zu löschen.

## Abgerufene Modelle { #fetched-models }

**Von allen Anbietern synchronisieren** Ruft Modellkataloge von konfigurierten Anbietern ab. Nicht konfigurierte Anbieter werden übersprungen, und die Synchronisierungsunterstützung hängt vom Anbieter ab.

Wenn die Seite geöffnet wird, startet Agora eine Synchronisierung nur, wenn sich der aktuelle Fingerabdruck der Anbieterkonfiguration von der letzten vollständigen Synchronisierung unterscheidet. Ein abgeschlossener Versuch, der den Fingerabdruck erfasst hat, auch wenn ein oder mehrere Anbieter ausfallen; Stornierung zeichnet es nicht auf. Verwenden Sie die Synchronisierungszeile, um es manuell zu wiederholen, ohne die Anbieterkonfiguration zu ändern.

Während der Synchronisation überblendet die Zeile über 250 ms bis **Synchronisierung...** mit einem 24-dp-Zirkelindikator. Agora zeigt keine Start-Snackbar; Es meldet anschließend das fertige Ergebnis.

Abgerufene Modelle werden nach Anbieter gruppiert und können nach Anbietern, Rohmodell-ID, gespeichertem Alias oder abgeleitetem Alias gesucht werden. Die Zeile zeigt den freundlichen Namen getrennt von der Provider-/API-Identität an. Verwenden Sie das Kontrollkästchen, um ein Modell zur Verfügung zu stellen, und öffnen Sie seine Alias-Aktion, um das Anzeigelabel umzubenennen.

Das Deaktivieren eines Modells entfernt es aus der Auswahl. Durch das Löschen eines manuell hinzugefügten Modells wird dieser lokale Konfigurationseintrag entfernt. Keine Aktion löscht Daten von Remote-Anbietern. Importierte Chat-GGUF-Dateien werden unter dem lokalen Anbieter in [API-Anbieter](provider.md) verwaltet.

## Anbietername in Modellbeschriftungen { #provider-name-in-model-labels }

Das Dialogfeld "Umbenennen" und "Custom Model Editor" umfassen **Anbieternamen anzeigen** unterhalb des Alias-Feldes. Wenn aktiviert, zeigen die kompletten Modellbeschriftungen `Model name (Provider)` an; Wenn sie deaktiviert sind, zeigen sie nur den Modellnamen an. Das Ändern oder Löschen des Alias ändert diesen Schalter nicht. Von Anbietern gruppierte Einstellungslisten behalten ihre separaten Anbieteretiketten.

Klicken Sie auf **Speichern**, um sowohl den Alias als auch den Switch zu speichern. Abbrechen, Zurück oder Verlassen des Dialogfelds werden beide Bearbeitungen verworfen. Neue Modelle zeigen den Anbieter standardmäßig an. Beim Upgrade initialisiert Agora den Switch einmal, um die vorherige Präsentation jedes vorhandenen Modells beizubehalten. Die Auswahl ist in den Einstellungen-Backups enthalten.

Siehe [API-Anbieter](provider.md) und [Generierungsparameter](generation.md).
