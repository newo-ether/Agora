# Kontext { #context }

In den Kontexteinstellungen legst du fest, wie viel vom Gesprächsverlauf das Modell bei jeder Antwort sieht und was passiert, wenn das Token-Budget knapp wird.

## Kontextfenster { #context-window }

Das globale Token-Budget reicht in voreingestellten Schritten von **4K** bis **1M**. Bei einer Neuinstallation sind **256K** voreingestellt.

Zum Budget zählt alles, was beim Anbieter ankommt. Dazu gehören Systemanweisungen, Definitionen der aktivierten Werkzeuge, Texte aus Anhängen, gespeicherte Bildbeschreibungen und der ausgewählte Gesprächszweig. Agora schätzt den Umfang lokal und nimmt so viele der neuesten vollständigen Nachrichten auf, wie ins Budget passen. Werkzeugaufrufe und die zugehörigen Ergebnisse bleiben zusammen.

Die Kontextanzeige unten im Chat zeigt die geschätzte Auslastung an. Der Anbieter kann durch eine andere Formatierung oder Zählweise auf eine andere Anzahl von Tokens kommen.

Wenn du in den erweiterten Einstellungen der Unterhaltung ein Kontextfenster festlegst, hat dieser Wert Vorrang. Ansonsten gilt der Wert aus dem Modelleditor. Leere dort das Feld, um die automatische Erkennung wiederherzustellen. Erkennt Agora das Modell des Anbieters nicht, gilt der aktuelle globale Wert. Lokale Modelle verwenden ihre eigene Kontextgröße.

## Nachrichten außerhalb des Kontextfensters { #visualize-context-roll-out }

Aktiviere **Kontext-Roll-out visualisieren**, damit Nachrichten außerhalb des aktuellen Kontextfensters blasser erscheinen. Diese Nachrichten bleiben in der Unterhaltung. Wenn du das Modell wechselst oder das Budget erhöhst, kann das Modell sie wieder sehen.

## Kontextkomprimierung { #context-compact }

Agora speichert eine Zusammenfassung älterer Nachrichten. Die jüngsten Nachrichten bleiben im Wortlaut erhalten. Die Originalnachrichten werden dabei nicht gelöscht.

- Die **automatische Komprimierung** startet, wenn die geschätzte Auslastung den eingestellten Schwellenwert erreicht (standardmäßig 90 %).
- Als **Komprimierungsmodell** kannst du ein aktiviertes Modell für Zusammenfassungen auswählen. Ist **Kontext beibehalten** aktiviert, verwendet Agora das Modell der Unterhaltung.
- Mit **Zu behaltende letzte Nachrichten** legst du fest, wie viele der jüngsten Nachrichten im Wortlaut erhalten bleiben (0–20).
- Mit der **Komprimierungsanweisung** bestimmst du, wie das Modell die Zusammenfassung schreibt.

Tippe zum manuellen Start auf die Kontextanzeige unten im Chat und wähle **Kontext komprimieren**. Wie bei einer normalen Antwort siehst du bei leerem Eingabefeld die Stopp-Schaltfläche. Sendest du währenddessen Text oder Anhänge, kommen sie in die Warteschlange und werden nach der Komprimierung verarbeitet.

## Gespeicherte Zusammenfassungen { #compact-capsules }

Tippe auf die Komprimierungsnachricht, um die Zusammenfassung zu lesen. Im Menü kannst du sie neu erstellen oder löschen.

Wenn du die Zusammenfassung löschst, verbindet Agora die Teile des Gesprächszweigs wieder. Die ursprünglichen Nachrichten bleiben erhalten.

!!! tip "Tipp"
    Mit einem kleineren Budget verringerst du den Umfang der Anfragen. Wenn in einer langen Unterhaltung wichtige frühe Informationen erhalten bleiben sollen, kannst du sie komprimieren.

!!! note "Hinweis"
    Das Modell erstellt die Zusammenfassung automatisch. Prüfe wichtige Fakten, bevor du dich darauf verlässt.
