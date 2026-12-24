# Systemanweisungen { #system-prompts }

Öffnen Sie **Einstellungen → System-Prompts**, um wiederverwendbare Eingabeaufforderungskonfigurationen zu verwalten.

## Erstellen und bearbeiten { #create-and-edit }

Neue Eingabeaufforderungen beginnen entweder mit **Leer** oder **Standard**. Der Herausgeber hat drei geordnete Vorlagen:

- **System** Definiert die komplette Systemmeldung des Anbieters.
- **Benutzer** Definiert gewöhnliche Benutzernachrichten.
- **Assistent** Definiert gewöhnliche Assistentennachrichten.

Verwenden Sie **Variable hinzufügen**, um eine abgerundete Beschriftung am Cursor einzusetzen. **Klartext** Zeigt die gleiche Vorlage mit doppelten Klammern. **Benutzernachricht** und **Assistentenantwort** Markieren Sie, wohin der Originaltext geht. Jede dieser beiden Vorlagen benötigt zum Speichern genau ein `{{prompt}}`.

Das Kopieren oder Ausschneiden eines Etiketts legt seine Quelle, wie z. B. `{{date}}`, in die Zwischenablage. Beim Einfügen wandelt der Rich-Editor erkannte Variablen in Beschriftungen um. Klartext hält die Klammern sichtbar. Um einen wörtlichen Variablennamen anzuzeigen, fügen Sie `\{{date}}` ein.

`{{memory_catalog}}` Listet Speichernamen und Beschreibungen auf, wenn der Speicherzugriff gespeichert ist und die Speichertools aktiviert sind.

Zu den Kontextvariablen gehören `{{time}}`, `{{date}}`, `{{sent_time}}`, `{{sent_date}}`, `{{active_memory}}`, `{{skill_catalog}}`, `{{current_model_id}}` und `{{message_model_id}}`. `{{current_model_id}}` ist das für die Outbound-Anfrage ausgewählte Modell. `{{message_model_id}}` wird für jede gewöhnliche historische Nachricht aus dem Modell, das sie erstellt hat, separat aufgelöst und ist leer, wenn diese Nachricht keine Modellidentität hat. Das Legacy `{{model_id}}` bleibt als Alias von `{{current_model_id}}` lesbar, wird aber für neue Vorlagen nicht mehr angeboten.

Ältere gespeicherte Tool-Guidance-Variablen werden nicht mehr angeboten. Wenn eine benutzerdefinierte Vorlage noch eine enthält, wird sie als austauschbare unbekannte Position angezeigt und trägt keinen Text zu Vorschauen oder Anfragen bei. Durch das Öffnen des Editors wird die gespeicherte Vorlage nicht neu geschrieben.

Variablen werden unmittelbar vor jeder ausgehenden Anbieteranforderung aufgelöst, einschließlich der anfänglichen Anforderung, der Fortsetzung des Werkzeugs und der Transportwiederholungen. `{{active_memory}}` und `{{skill_catalog}}` werden einmal erfasst, wenn eine Antwort beginnt, und bleiben für jede Anforderung dieser Antwort fixiert, um die Stabilität des Prompt-Cache zu erhalten. Die Änderungen in der Mitte der Antwort gelten für die nächste Antwort. Der aktuelle aktive Speicher kann mit `active_memory_read` gelesen werden. Editor-Vorschauen verwenden Beispielwerte, ohne zukünftige Anfragewerte einzufrieren.

Die ausgewählte strukturierte Systemvorlage besitzt vollständig die gewöhnliche Systemaufforderung. Agora fügt keinen versteckten Speicher, Geschicklichkeits-, Laufzeit- oder Tool-Guidance-Text an. Die Standardvorlage beginnt mit einem bearbeitbaren Textelement, das Antworten, Werkzeuge, Arbeitsspeicher, Fähigkeiten, vergangene Gespräche, Web, Geräte, Subagenten und Automatisierung enthält und den Benutzer fragt. Diese Abschnitte bleiben unabhängig von aktivierten Tools vorhanden. Der Speicherkatalog und der Skill-Katalog folgen mit zuletzt aktivem Speicher. Zugriffseinstellungen-Steuerungstool Verfügbarkeit; Das Entfernen einer Variablen entfernt ihren Inhalt aus der Eingabeaufforderung.

Benutzer- und Assistentenvorlagen gelten nur für gewöhnliche Gesprächsnachrichten. Werkzeugnachrichten, Kontextverdichtung, Titelgenerierung und andere spezielle Generationspfade behalten ihre dedizierten Formate. Speichern ist explizit. Das Verlassen eines geänderten Editors fragt, ob er seinen Entwurf verwerfen soll.

## Verwalten und auswählen { #manage-and-select }

Eingabeaufforderungen können als globale Standardeinstellung bearbeitet, dupliziert, gelöscht und markiert werden. Eine Konversation kann diesen Standard erben oder eine andere gespeicherte Eingabeaufforderung auswählen.

Nur exakte, unveränderte Kopien bekannter älterer integrierter Standardeinstellungen werden automatisch aktualisiert. Benutzerdefinierte Systemtext- und Nachrichtenverpackungen bleiben erhalten. Der integrierte Standard wird von der App definiert und kann sich mit dem Produktverhalten ändern.
