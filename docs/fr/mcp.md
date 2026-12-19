# MCP { #model-context-protocol-mcp }

Agora peut se connecter à des serveurs MCP distants et exposer leurs outils aux modèles de chat pris en charge.

## Ajouter un serveur { #add-a-server }

1. Ouvrez **Paramètres → MCP**.
2. Appuyez sur **Ajouter un serveur MCP**.
3. Choisissez **Streamable HTTP** ou **SSE**.
4. Entrez un nom d'affichage et une URL de serveur http:// ou https://.
5. Ajoutez uniquement les en-têtes HTTP personnalisés requis par le serveur, puis enregistrez.

Streamable HTTP est le transport actuel. SSE est disponible pour les serveurs MCP existants.

Les valeurs d'en-tête personnalisées utilisent le même stockage de paramétrage de secrets que les clés d'API : normalement une enveloppe AES-GCM d'Android Keystore, avec un retour en clair de texte brut d'héritage/de cryptage. Ils peuvent contenir des jetons d'autorisation, donc protégez le périphérique et les exportations et n'ajoutez pas d'en-têtes dont le serveur n'a pas besoin.

## Découverte de connexion et d'outil { #connection-and-tool-discovery }

Un serveur activé se connecte en arrière-plan. Son statut est indiqué comme **Inactif**, **Connexion**, **Connecté** ou **Erreur de connexion**. Utilisez **Reconnecter** du menu du serveur ou de l'éditeur pour réessayer la découverte.

Après une connexion réussie, Agora répertorie les outils du serveur. Chaque outil découvert est activé par défaut ; Ouvrez l'éditeur de serveurs pour désactiver les outils individuels. La désactivation du serveur rend tous ses outils indisponibles sans supprimer la configuration.

Les modèles reçoivent trois entrées MCP fixes. `mcp_list_servers` Répertorie les serveurs activés avec des ID stables, l'état de la connexion locale et le nombre d'outils disponibles, y compris les serveurs et les serveurs non disponibles sans outils. Il ne se connecte ni ne se rafraîchit, et omet les URL, les en-têtes et les détails des erreurs de point de terminaison. `mcp_search_tools` découvre les outils disponibles et renvoie leurs schémas d'entrée complets ; `mcp_call_tool` Invoque une découverte exacte `tool_id` avec un objet `arguments`. Le serveur valide les arguments spécifiques à l'outil.

La recherche est globale par défaut ; La liste en premier est facultative. La recherche prend en charge les mots-clés, la navigation dans les requêtes vides, le filtrage exact `server_id` et la pagination. Les ID de serveur inconnus ou désactivés renvoient `invalid_server` ; Les serveurs activés qui ne sont pas actuellement connectés renvoient `server_unavailable`. Un serveur connecté valide sans outils correspondant renvoie une page vide. Une recherche étendue ne revient jamais en silence à la recherche globale. Seuls les outils connectés et activés peuvent être découverts ou appelés.

Les lectures, les recherches et les appels d'annuaire utilisent le pipeline normal d'outils d'Agora et leurs résultats restent dans l'historique des conversations. La modification des serveurs ou de leurs listes d'outils ne réécrit pas les trois définitions d'entrée ou les résultats antérieurs, ce qui préserve l'éligibilité à la réutilisation du cache d'invite. L'ajout de l'entrée de liste modifie ce préfixe une fois ; Les résultats réels dépendent toujours du fournisseur, du modèle, de l'invite système, de la fenêtre de contexte et de la durée de vie du cache.

## Modifier ou supprimer un serveur { #edit-or-remove-a-server }

Appuyez sur un serveur pour modifier son transport, son nom, son URL, ses en-têtes personnalisés, son statut de connexion et ses outils activés. Utilisez le menu de débordement du serveur pour le reconnecter ou le supprimer.

La suppression d'un serveur supprime sa configuration et rend ses outils indisponibles. L'historique des conversations existants est conservé.

## La sécurité { #security }

Un serveur MCP peut provoquer des effets secondaires externes grâce à ses outils. Connectez uniquement les serveurs auxquels vous faites confiance, examinez leur liste d'outils et accordez les informations d'identification les plus étroites possibles. Préférez HTTPS en dehors d'un réseau local de confiance.

## Dépannage { #troubleshooting }

### Erreur de connexion { #connection-error }

- Confirmez que l'URL est accessible depuis l'appareil Android.
- Vérifiez que le transport sélectionné correspond au serveur.
- Vérifiez les en-têtes d'authentification et les journaux de serveur.
- Utilisez **Reconnecter** après avoir changé de serveur.

### Aucun outil n'apparaît { #no-tools-appear }

- Confirmez que le serveur est activé et que vous signalez **Connecté**.
- Reconnectez-vous pour actualiser la découverte.
- Ouvrez l'éditeur et assurez-vous que les outils individuels sont activés.

### Un outil n'est pas proposé au modèle { #a-tool-is-not-offered-to-the-model }

Le modèle/fournisseur actif doit prendre en charge l'appel de l'outil. Vérifiez également que le serveur et l'outil spécifique sont tous deux activés.
