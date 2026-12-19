# Kontext { #context }

Kontexteinstellungen steuern, wie viel Konversationsverlauf für jede Generation verfügbar ist und was Agora tut, wenn sich dieser Verlauf dem konfigurierten Token-Budget nähert.

## Kontextfenster { #context-window }

**Standard-Kontextfenster** ist ein Token-Budget, keine Nachrichtenanzahl. Die verfügbaren Presets reichen von **4K** bis **1M** Token; Der Standardwert ist **32K**.

Das Budget enthält die vom Anbieter sichtbare Anfrage: Systemanweisungen, aktivierte Werkzeugdefinitionen, Anhangstext oder gespeicherte Bildtranskription und den ausgewählten Konversationszweig. Agora schätzt diese Kosten lokal und hält dann die neuesten vollständigen Nachrichten, die passen. Eine vollständige Tool-Call-Runde wird niemals aufgeteilt.

Die Kontextanzeige in der unteren Leiste des Chats zeigt die geschätzte Nutzung an. Die Schätzung kann von der endgültigen Token-Buchhaltung des Anbieters abweichen, da Tokenizer und anbieterseitige Formatierungen unterschiedlich sind.

Eine Konversation kann das Standardkontextfenster aus den erweiterten Einstellungen überschreiben.

## Visualisieren Sie den Kontext-Roll-out { #visualize-context-roll-out }

Aktivieren Sie **Kontext-Roll-out visualisieren**, um Nachrichten außerhalb des aktuellen Anbieters sichtbar zu dimmen. Die Nachrichten bleiben im Gespräch und können nach dem Wechseln oder der Erhöhung des Budgets wieder für das Modell sichtbar werden.

## Kontext Compact { #context-compact }

Kontext Compact fasst ältere Kontexte in einer dauerhaften Compact Kapsel zusammen, während die aktuellen Nachrichten wörtlich gehalten werden. Originalnachrichten werden nicht gelöscht.

- **Automatische Komprimierung** beginnt, bevor ein Senden das aktive Budget überschreitet.
- **Komprimierungsmodell** Wählt ein dediziertes aktiviertes Modell. Lassen Sie es auf dem aktuellen Modell, um das Gespräch zu verfolgen.
- **Zu behaltende letzte Nachrichten** Bewahrt 0–20 aktuelle Nachrichten wörtlich nach der Compact Grenze.
- **Komprimierungsanweisung** Steuert die zusammenfassenden Anweisungen.

Sie können auch die Kontextanzeige in der unteren Leiste des Chats öffnen und **Kontext komprimieren** auswählen. Wenn Sie Compact manuell ausführen, können Sie die normalen Antwortsteuerelemente verwenden. Wenn das Nachrichtenfeld leer ist, wird die Schaltfläche Stopp angezeigt. Sie können Text und Anhänge nach kompakten Fertigstellungen versenden.

## Compact-Kapseln { #compact-capsules }

Tippen Sie auf eine Compact-Kapsel, um ihre Zusammenfassung zu lesen. Das Überlaufmenü kann die Kapsel neu verdichten oder löschen.

Das Löschen einer Compact-Kapsel entfernt nur diese Zusammenfassungsgrenze und verbindet den umgebenden Zweig erneut. Es werden die ursprünglichen Gesprächsnachrichten nicht gelöscht.

!!! tip "Tipp"
    Verwenden Sie ein kleineres Budget, um die Anforderungsgröße zu reduzieren, oder verwenden Sie Compact, wenn eine lange Unterhaltung einen wichtigen früheren Zustand beibehalten muss, ohne jede alte Nachricht wörtlich zu senden.

!!! note "Hinweis"
    Compact ist eine generierte Zusammenfassung. Überprüfen Sie wichtige Fakten in der Kapsel, bevor Sie sich für die lange Arbeit darauf verlassen.
