# Terminal distant (Conch) { #remote-shell }

Ouvrez **Paramètres → Terminal** pour configurer les périphériques Conch ou SSH utilisés par Agentic Tools. Donnez un nom unique à chaque appareil et sélectionnez Enregistrer pour le créer. Names ignore surrounding whitespace and case; `Local Sandbox` est réservé au bac à sable sur l'appareil. Les noms en double ne peuvent pas être enregistrés. Laisser un nouvel éditeur sans enregistrer ne crée aucun périphérique.

## Conch { #conch }

Configurez l'URL du serveur, la clé API facultative et la politique de confirmation de commande. Avec une clé API, Agora récupère la clé publique signée du serveur, dérive une clé partagée éphémère et envoie des requêtes AES-GCM authentifiées. Avec une clé vierge, la charge utile de l'application est simple et la confidentialité des transports dépend de HTTPS.

Les commandes de premier plan sont créées en tant que tâches de serveur durables et attendues pendant une période limitée. Si l'attente expire, la commande n'est pas tuée ou relue : Agora renvoie un `job_id` qui peut être inspecté, attendu, arrêté et reconnu ultérieurement. Les outils Conch prennent également en charge la lecture à distance, l'écriture, l'édition, le Glob, le grep et la visualisation d'images.

## Transferts de fichiers { #file-transfers }

`file_transfer` Copie un fichier binaire ou texte régulier entre les périphériques Sandbox et Conch, entre deux périphériques Conch ou un autre chemin sur le même périphérique. Spécifiez explicitement `source_server`, `source_path`, `destination_server` et `destination_path`. Les périphériques SSH ne sont pas pris en charge. La source est conservée, le parent de destination doit déjà exister et les fichiers sont limités à 1 Gio.

Écraser les valeurs par défaut de False. Agora Vérifie la source avant le téléchargement, puis vérifie le fichier de transfert de destination privé avant de le publier de manière atomique. Les systèmes de fichiers sans l'opération de remplacement ou de remplacement atomique requise échouent explicitement. Le résultat contient des noms de serveurs, des chemins d'accès, un nombre d'octets et les deux hachages SHA-256 ; Les octets de fichiers n'entrent pas dans le contexte du modèle. Les règles de confirmation de destination existantes sont applicables.

Conch Les appareils ont besoin des points de terminaison de transfert ; Un ancien serveur renvoie une erreur de mise à jour requise. Les réponses de téléchargement ou de validation perdues sont vérifiées via le statut de transfert et ne sont jamais rejouées aveuglément. Si le statut n'est pas disponible, inspectez la destination avant de réessayer. L'annulation supprime la mise en scène non publiée lorsqu'elle est joignable ; Une publication terminée reste un dossier complet. Conch expire la mise en scène abandonnée après 15 minutes d'inactivité et nettoie la mise en scène enregistrée après le redémarrage. La mort de l'application peut laisser des fichiers temporaires locaux ; Les transferts ne reprennent pas lors des redémarrages.

## SSH { #ssh }

Configurez l'hôte, le port et le nom d'utilisateur, puis choisissez l'authentification par mot de passe ou sélectionnez **Clé privée** et **Importer une clé privée** pour importer un fichier ne dépassant pas 256 ko. Pour une clé cryptée, entrez sa phrase de passe. Utilisez **Vérifier et épingler la clé d'hôte** pour consulter l'empreinte digitale du serveur, puis sélectionnez **Enregistrer** pour stocker le périphérique et les informations d'identification. Une fois épinglé, les connexions ultérieures doivent correspondre à cette clé hôte. Les informations d'identification sont stockées cryptées sur l'appareil. Les exportations de paramètres structurels excluent les mots de passe, les clés privées et les mots de passe clés ; Les sauvegardes natives `.agora` les incluent uniquement avec l'option explicite include-secrets. Le transport SSH direct est distinct du proxy HTTP partagé d'Agora.

## Confirmation { #confirmation }

Les commandes peuvent nécessiter une confirmation ou être toujours autorisées par serveur configuré. Traitez les deux types de shell comme des capacités de confiance élevées : les autorisations du compte distant définissent ce que le modèle peut modifier.

Voir [Appels d’outils](tools.md), [Proxy réseau](proxy.md) et [Confidentialité et sécurité](privacy.md).
