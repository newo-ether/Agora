# Proxy réseau { #network-proxy }

Ouvrez **Paramètres → Proxy réseau** pour acheminer le trafic HTTP partagé d'Agora via un proxy configuré.

## Portée { #scope }

Le proxy peut affecter les demandes de fournisseurs, la synchronisation de modèles, la recherche sur le Web, le MCP sur HTTP, les vérifications de mise à jour et les rapports de notation/crash soumis explicitement lorsque ces chemins utilisent le client partagé. Il n'est pas proxy transparent :

- Connexions directes SSH
- Inférence locale de lama.cpp
- Processus et mise en réseau à l'intérieur du bac à sable Alpine

La destination peut encore voir des métadonnées du trafic et l'opérateur de proxy peut observer le trafic en fonction du cryptage du transport.

## Authentification et contournement { #authentication-and-bypass }

Configurez le type de proxy, l'hôte, le port, le nom d'utilisateur/mot de passe et les règles de contournement acceptés par l'interface utilisateur. Testez l'itinéraire avant de vous y fier. Un mot de passe proxy est inclus dans une exportation Agora uniquement si la catégorie Secrets/Api-Key est explicitement sélectionnée.

Voir [Confidentialité et sécurité](privacy.md).
