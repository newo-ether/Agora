# Remote-Shell (Conch) { #remote-shell }

Öffnen Sie **Einstellungen → Terminal**, um die von Agentic Tools verwendeten Conch- oder SSH-Geräte zu konfigurieren. Geben Sie jedem Gerät einen eindeutigen Namen und wählen Sie Speichern, um es zu erstellen. Namen ignorieren den umgebenden Leerraum und Fall; `Local Sandbox` ist für die Sandbox auf dem Gerät reserviert. Doppelte Namen können nicht gespeichert werden. Wenn Sie einen neuen Editor ohne Speichern verlassen, wird kein Gerät erstellt.

## Conch { #conch }

Konfigurieren Sie die Server-URL, den optionalen API-Schlüssel und die Befehlsbestätigungsrichtlinie. Mit einem API-Schlüssel ruft Agora den signierten öffentlichen Schlüssel des Servers ab, leitet einen kurzlebigen gemeinsam genutzten Schlüssel ab und sendet authentifizierte AES-GCM-Anfragen. Mit einem leeren Schlüssel ist die Nutzlast der Anwendung einfach JSON und die Vertraulichkeit des Transports hängt von HTTPS ab.

Vordergrundbefehle werden als dauerhafte Serverjobs erstellt und für einen begrenzten Zeitraum gewartet. Wenn das Warten abläuft, wird der Befehl nicht beendet oder wiederholt: Agora gibt einen `job_id` zurück, der überprüft, gewartet, gestoppt und später bestätigt werden kann. Conch-Tools unterstützen auch Remote-Lesen, Schreiben, Bearbeiten, Glob, grep und Bildanzeige.

## Dateiübertragungen { #file-transfers }

`file_transfer` Kopiert eine reguläre Binär- oder Textdatei zwischen lokalen Sandbox- und Conch-Geräten, zwischen zwei Conch-Geräten oder zu einem anderen Pfad auf demselben Gerät. Geben Sie `source_server`, `source_path`, `destination_server` und `destination_path` explizit an. SSH-Geräte werden nicht unterstützt. Die Quelle wird beibehalten, das Zielelternteil muss bereits vorhanden sein und die Dateien sind auf 1 GiB begrenzt.

Überschreiben wird standardmäßig false. Agora überprüft die Quelle vor dem Hochladen und dann die private Ziel-Staging-Datei, bevor sie atomar veröffentlicht wird. Dateisysteme ohne den erforderlichen atomaren No-Replace- oder Austauschvorgang fehlen explizit. Das Ergebnis enthält Servernamen, Pfade, Byteanzahl und beide SHA-256-Hashes; Dateibytes geben keinen Modellkontext ein. Es gelten die bestehenden Zielbestätigungsregeln.

Conch-Geräte benötigen die Übertragungsendpunkte; Ein älterer Server gibt einen update-erforderlichen Fehler zurück. Verlorene Upload- oder Commit-Antworten werden durch den Übertragungsstatus überprüft und niemals blind wiederholt. Wenn der Status nicht verfügbar ist, überprüfen Sie das Ziel, bevor Sie es erneut versuchen. Stornierung entfernt unveröffentlichte Stadien, wenn erreichbar; Eine ausgefüllte Veröffentlichung bleibt eine vollständige Datei. Die Conch verfällt nach 15 Minuten im Leerlauf abgebrochene Staging und bereinigt die aufgezeichnete Staging nach dem Neustart. Der Tod des App-Prozesses kann lokale temporäre Dateien hinterlassen. Übertragungen werden nicht über Neustarts fortgesetzt.

## SSH { #ssh }

Konfigurieren Sie den Host, den Port und den Benutzernamen, wählen Sie dann die Kennwortauthentifizierung oder wählen Sie **Privater Schlüssel** und **Privaten Schlüssel importieren**, um eine Datei zu importieren, die nicht größer als 256 KiB ist. Geben Sie für einen verschlüsselten Schlüssel die Passphrase ein. Verwenden Sie **Hostschlüssel prüfen und anheften**, um den Server-Fingerabdruck zu überprüfen, und wählen Sie dann **Speichern**, um das Gerät und die Anmeldeinformationen zu speichern. Nach dem Anheften müssen spätere Verbindungen mit dem Host-Schlüssel übereinstimmen. Anmeldeinformationen werden verschlüsselt auf dem Gerät gespeichert. Strukturelle Einstellungen Exporte schließen Passwörter, private Schlüssel und Schlüsselkennwörter aus. Native `.agora` Backups enthalten sie nur mit der Option Explicit include-secrets. Der direkte SSH-Transport ist vom gemeinsamen HTTP-Proxy von Agora getrennt.

## Bestätigung { #confirmation }

Befehle können eine Bestätigung erfordern oder sind pro konfiguriertem Server immer zulässig. Behandeln Sie beide Shell-Typen als High-Trust-Funktionen: Die Berechtigungen des Remote-Kontos definieren, was das Modell ändern kann.

Siehe [Werkzeugaufrufe](tools.md), [Netzwerkproxy](proxy.md) und [Datenschutz und Sicherheit](privacy.md).
