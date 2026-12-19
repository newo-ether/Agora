# Bac à sable { #local-sandbox }

L'environnement intégré PRoot exécute des commandes Linux sur votre appareil. Choisissez Alpin, Debian ou Ubuntu ; Chaque distribution conserve son propre système Linux et des packages installés.

## Disponibilité { #availability }

La version sur F-Droid prend en charge le bac à sable local. Les générations Google Play ne fournissent pas d'exécution locale de bac à sable.

## Choisissez et installez une distribution { #choose-and-install-a-distribution }

Ouvrez **Paramètres → Terminal → Gérer le bac à sable local**. Si le système sélectionné n'est pas installé, ouvrez **Environnement → Distribution** et choisissez Alpine, Debian ou Ubuntu. La sélection s'applique immédiatement et est mémorisée sur cet appareil. Alpine est la valeur par défaut.

Le choix d'une distribution ne le télécharge pas. Appuyez sur la ligne **Installer** pour télécharger et installer le système Linux sélectionné. Si l'installation échoue, un message temporaire explique pourquoi ; Utilisez à nouveau **Installer** pour réessayer. Une fois que le système sélectionné est prêt, les lignes de configuration disparaissent et le tableau de bord affiche le système installé. Pour choisir une distribution différente à partir d'un système installé, réinitialisez d'abord l'environnement actuel ; La réinitialisation supprime ce système et ses packages.

## Paquets et fichiers { #packages-and-files }

Le tableau de bord affiche la distribution et la version sélectionnées. Installez, supprimez ou mettez à niveau des packages via les contrôles existants. Suggestions d'installation rapide Utilisez les noms de package de cette distribution : Alpine utilise `apk` et `build-base`, tandis que Debian et Ubuntu utilisent `apt` et `build-essential`. Les packages installés restent avec leur distribution.

Toutes les distributions partagent `/home/agora`, y compris les pièces jointes et vos fichiers de travail. Changer de distribution ne copie ni ne supprime ces fichiers. Les programmes installés dans une distribution, y compris les environnements virtuels et les fichiers binaires compilés, peuvent dépendre de cette distribution et doivent être réinstallés pour un autre.

Le tableau de bord affiche une utilisation approximative des fichiers privés pour le système Linux sélectionné et le répertoire personnel partagé, y compris les pièces jointes. Le stockage partagé est exclu. Il n'y a pas de quota de sandbox de 2 Go appliqué ; L'espace disponible dépend du stockage restant de l'appareil.

**Parcourir les fichiers** Ouvre le bac à sable dans le gestionnaire de fichiers système. L'accès **Stockage partagé** facultatif expose les fichiers partagés de l'appareil sur `/mnt/shared` ; Les commandes Sandbox peuvent lire et modifier ce contenu une fois l'accès accordé.

## Réinitialiser un environnement { #reset-an-environment }

**Réinitialiser l'environnement** Supprime uniquement le système Linux de la distribution sélectionnée et ses packages installés. Les fichiers d'accueil partagés et d'autres distributions restent intacts. Le système supprimé ne peut pas être récupéré via Annuler ; Utilisez **Installer** si vous voulez un nouveau système pour cette distribution.

## Limite de sécurité { #security-boundary }

PRoot exécute un Userland Linux ; Il ne fournit pas de noyau séparé ou de machine virtuelle matérielle et n'accorde pas Android root. Les commandes s'exécutent avec l'accès accordé par l'application. Le VPN, le DNS privé, les portails captifs ou la politique d'arrière-plan Android peuvent affecter les téléchargements et la mise en réseau du sandbox.

Voir [Appels d’outils](tools.md) et [Confidentialité et sécurité](privacy.md).
