# Sandbox { #local-sandbox }

Die integrierte PRoot-Umgebung führt Linux-Befehle auf Ihrem Gerät aus. Wählen Sie Alpine, Debian oder Ubuntu. Jede Distribution behält ihr eigenes Linux-System und installierte Pakete.

## Lieferbarkeit { #availability }

Die Version auf F-Droid unterstützt die lokale Sandbox. Google Play-Builds bieten keine lokale Sandbox-Ausführung.

## Wählen und installieren Sie eine Distribution { #choose-and-install-a-distribution }

Öffnen Sie **Einstellungen → Terminal → Lokale Sandbox verwalten**. Wenn das ausgewählte System nicht installiert ist, öffnen Sie **Umgebung → Distribution** und wählen Sie Alpine, Debian oder Ubuntu. Die Auswahl gilt sofort und wird auf diesem Gerät gespeichert. Alpine ist die Standardeinstellung.

Die Auswahl einer Distribution lädt sie nicht herunter. Tippen Sie auf die Zeile **Installieren**, um das ausgewählte Linux-System herunterzuladen und zu installieren. Wenn die Installation fehlschlägt, erklärt eine temporäre Nachricht warum; Verwenden Sie **Installieren** erneut, um es erneut zu versuchen. Sobald das ausgewählte System fertig ist, verschwinden die Setup-Zeilen und das Dashboard zeigt das installierte System an. Um eine andere Verteilung aus einem installierten System auszuwählen, setzen Sie zuerst die aktuelle Umgebung zurück; Durch das Zurücksetzen wird das System und seine Pakete gelöscht.

## Pakete und Dateien { #packages-and-files }

Das Dashboard zeigt die ausgewählte Verteilung und Version an. Installieren, entfernen oder aktualisieren Sie Pakete über die vorhandenen Steuerelemente. Vorschläge zur Schnellinstallation Verwenden Sie die Paketnamen der Distribution: Alpine verwendet `apk` und `build-base`, während Debian und Ubuntu `apt` und `build-essential` verwenden. Installierte Pakete bleiben bei ihrer Verteilung.

Alle Distributionen teilen sich `/home/agora`, einschließlich Anhänge und Ihre Arbeitsdateien. Beim Umschalten von Distributionen werden diese Dateien nicht kopiert oder entfernt. Programme, die in einer Distribution installiert sind, einschließlich virtueller Umgebungen und kompilierter Binärdateien, können von dieser Verteilung abhängen und müssen möglicherweise für eine andere erneut installiert werden.

Das Dashboard zeigt die ungefähre private Dateinutzung für das ausgewählte Linux-System und das gemeinsam genutzte Home-Verzeichnis einschließlich Anhänge. Geteilte Speicherung ist ausgeschlossen. Es gibt kein erzwungenes 2-GB-Sandbox-Kontingent. Der verfügbare Speicherplatz hängt vom verbleibenden Speicher des Geräts ab.

**Dateien durchsuchen** Öffnet die Sandbox im Systemdatei-Manager. Optional **Gemeinsamer Speicher** Access stellt freigegebene Gerätedateien bei `/mnt/shared` bereit; Sandbox-Befehle können diesen Inhalt lesen und ändern, sobald der Zugriff gewährt wurde.

## Eine Umgebung zurücksetzen { #reset-an-environment }

**Umgebung zurücksetzen** Löscht nur das Linux-System der ausgewählten Distribution und die installierten Pakete. Shared Home-Dateien und andere Verteilungen bleiben intakt. Das gelöschte System kann durch Rückgängig nicht wiederhergestellt werden; Verwenden Sie **Installieren**, wenn Sie ein neues System für diese Verteilung wünschen.

## Sicherheitsgrenze { #security-boundary }

PRoot betreibt ein Linux-Userland; Es stellt keinen separaten Kernel oder eine virtuelle Hardwaremaschine bereit und gewährt keine Android root. Befehle werden mit dem gewährten Zugriff der App ausgeführt. VPN-, private DNS-, Captive-Portale oder Android-Hintergrundrichtlinien können sich auf Downloads und Sandbox-Netzwerke auswirken.

Siehe [Werkzeugaufrufe](tools.md) und [Datenschutz und Sicherheit](privacy.md).
