# Unterhaltungen durchsuchen { #conversation-search }

Öffnen Sie **Einstellungen → Unterhaltungssuche**, um das Keyword und den semantischen Zugriff auf frühere Gespräche zu konfigurieren.

## Zugang { #access }

**Auf frühere Unterhaltungen zugreifen** ist standardmäßig aktiviert. Deaktivieren Sie es, um zu verhindern, dass das Konversations-Suchwerkzeug des Modells den Inhalt der vorherigen Konversation abruft. Active-Memory und Saved-Memory-Berechtigungen werden separat konfiguriert.

## Caching { #caching }

**Neue Nachrichten automatisch zwischenspeichern** ist standardmäßig aktiviert. Mit einem aktiven Einbettungsmodell indiziert Agora neu permanente durchsuchbare Nachrichten. Wenn Sie das Modell der aktiven Einbettung umschalten, füllt es auch die fehlenden Einbettungen des Modells aus, während der Auto-Cache aktiviert ist.

Wenn das automatische Caching ausgeschaltet ist, bleiben neue Nachrichten bis zum manuellen Zwischenspeichern nicht zwischengespeichert. **Benachrichtigung für nicht zwischengespeicherte Nachrichten anzeigen** ist nur in diesem Zustand sichtbar und steuert Erinnerungen, die eine **Jetzt zwischenspeichern** Aktion anbieten können.

## Suchmethoden { #search-methods }

Wählen Sie **Stichwort** oder **Semantisch (RAG)** unabhängig für:

- **Suchmethode des Modells**, verwendet von Modell-Werkzeugaufrufen;
- **Manuelle Suchmethode**, verwendet von der Suchleiste in der Konversationsschublade.

Die Semantische Suche kann erst ausgewählt werden, wenn mindestens ein Einbettungsmodell konfiguriert ist. Die Keyword-Suche erfordert keinen Einbettungs-Cache.

## Einbetten von Modellen { #embedding-models }

Fügen Sie Remote-Einbettungs-Endpunkte hinzu oder importieren Sie lokale GGUF-Einbettungsmodelle. Ein Modell ist gleichzeitig aktiv. Jede Zeile zeigt an, ob das Modell lokal oder entfernt ist und wie viele durchsuchbare Nachrichten dafür zwischengespeichert werden.

Für die lokale Textsuche bietet **Empfohlene Modelle** EmbeddingGemma 300M, EmbeddingGemma 2 und Qwen3 Embedding 0.6b. Laden Sie ein Modell in seiner Zeile herunter, speichern Sie den Entwurf und wählen Sie das aktive Modell.

Verwenden Sie **Cache**, um fehlende Einbettungen zu füllen. Ein in der Warteschlange befindlicher Cache ohne vertrauenswürdige Summe zeigt **Wird geladen**. Sobald die Arbeit beginnt, zeigt die Zeile den verbleibenden Zählwert einer Generation an und bestimmt den Fortschritt, bis die endgültige Zählung und die Aktualisierung des Hauptbuchs abgeschlossen sind. Ein gescheiterter Mitarbeiter behält seine letzte zuverlässige Restzählung und bietet **Wiederholen** an. Der erfolgreiche Abschluss wird direkt auf **Neu zwischenspeichern** abgewickelt, der um eine Bestätigung bittet, bevor der Cache des Modells neu erstellt wird. Das Ändern des aktiven Modells kann auch fehlende Einträge füllen, wenn der Auto-Cache aktiviert ist.

Um die Indizierung anzuhalten, wählen Sie **Stoppen** aus dem Dreipunkt-Menü des Modells oder im Cache-Bereich. Dies hält vorhandene Vektoren und pausiert die automatische Arbeit für dieses Modell auf diesem Gerät. Andere Modelle und die globale Auto-Cache-Präferenz bleiben unverändert. Verwenden Sie **Cache**, um fortzufahren, oder **Neu zwischenspeichern** zum Wiederaufbau.

Remote-Einbettungsmodelle erhalten den Text, der eingebettet werden muss. Die Index- und Cache-Metadaten werden lokal gespeichert.

## Erweitertes Abrufen { #advanced-retrieval }

Konfigurieren:

- Ein Kontext reicht von 4 bis 32 Konversationsschritten;
- 5–30 zurückgegebene Ergebnisse;
- Ein Ähnlichkeitsschwellenwert von 0–1 (Standard 0,5).

Siehe [Embeddings und RAG](embedding.md), [Gedächtnis und Cache](memory.md) und [Datenschutz und Sicherheit](privacy.md).
