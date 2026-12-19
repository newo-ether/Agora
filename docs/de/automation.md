# Automatisierung { #automation }

Agora bietet gespeicherte **Aufgaben** und gesprächsbezogene **Schleife**. Öffnen Sie **Einstellungen → Automatisierung**, um den Modellzugriff und die Ausführung des Android-Hintergrunds zu steuern.

## Aufgaben { #tasks }

Öffnen Sie **Aufgaben** in der App-Navigation, um gespeicherte Eingabeaufforderungen zu erstellen und zu verwalten. Eine Aufgabe enthält einen Namen und eine Eingabeaufforderung, eine optionale Modellüberschreibung und einen manuellen, einmaligen, täglichen, wöchentlichen, monatlichen, jährlichen oder benutzerdefinierten Zeitplan für fünf Felder.

Verwenden Sie **Jetzt ausführen**, um eine Aufgabe auszuführen, ohne auf ihren Zeitplan zu warten. Jede Ausführung erstellt einen Verlauf mit seinem Status und der generierten Konversation. Durch Deaktivieren der geplanten Ausführung wird die Aufgabe für manuelle Ausführungen verfügbar. Ein einmaliger Zeitplan muss in der Zukunft liegen.

## Konversationsschleifen { #conversation-loops }

Eine Schleife gehört zu einer Konversation und startet eine weitere Generation nach einem konfigurierten Intervall. Es kann bei jedem Zyklus eine Eingabeaufforderung einfügen und hat eine maximale Sicherheitsgrenze. Nur eine aktive Schleife kann zu einem Gespräch gehören.

## Werkzeuge { #tools }

**Auf Aufgaben und Schleifen zugreifen** ist standardmäßig deaktiviert. Wenn aktiviert, kann das Modell Aufgaben erstellen, auflisten und löschen und die Schleife der aktuellen Konversation starten oder stoppen. Die Berechtigung wird erneut überprüft, wenn ein Tool ausgeführt wird, und das Ausschalten blockiert einen zuvor vorgeschlagenen Aufruf aus dem Ändern des Automatisierungszustands.

!!! warning "Warnung"
    Aktivieren Sie den Automatisierungszugriff nur, wenn das Modell dauerhafte Zeitpläne ändern soll. Eine geplante Eingabeaufforderung kann Anbieter und aktivierte Tools im Hintergrund anrufen.

## Hintergrundausführung { #background-execution }

Agora verwendet normalerweise batteriefreundliche ungenaue Alarme, sodass Android einen Lauf verzögern kann.

**Genaue Ausführung** Fordert genaue Alarme für Aufgaben und Schleifen an. Unter Android 12 und neuer wird das System **Alarme & Erinnerungen** geöffnet, wenn dies erforderlich ist. Wenn der Zugriff verweigert oder später widerrufen wird, schaltet Agora die exakte Ausführung aus und fällt auf eine ungenaue Planung zurück.

**Akkuoptimierung** berichtet, ob Android derzeit Agora optimiert. Tippen Sie auf die Zeile, um die allgemeinen Einstellungen für die Batterieoptimierung von Android zu öffnen. Agora aktualisiert den Status, wenn die Seite geöffnet oder wieder aufgenommen wird. Es fordert nicht direkt eine Befreiung für sich.

Exakte Alarme und eine Batterieoptimierungsbefreiung können die Zuverlässigkeit des Hintergrunds verbessern, überschreiben jedoch nicht das Netzwerk, den Gerätehersteller oder andere Android-Hintergrundbeschränkungen.

## Zuverlässigkeit { #reliability }

Aufgaben und Schleifen verwenden die normale Unterhaltungsgenerierungspipeline und erstellen keinen zweiten Writer, wenn eine Konversation beschäftigt ist. Die Ausführung von Automatisierung zeigt eine laufende Benachrichtigung an. Wenn bereits eine Zielkonversation generiert wird, meldet die Automatisierung ein geschäftiges Ergebnis, anstatt einen konkurrierenden Lauf zu erstellen.
