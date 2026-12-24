# Instructions système { #system-prompts }

Ouvrez **Paramètres → Instructions système** pour gérer les configurations d'invites réutilisables.

## Créer et modifier { #create-and-edit }

Les nouvelles invites commencent à partir de **Vide** ou **Par défaut**. L'éditeur a trois modèles commandés :

- **Système** Définit le message complet du système visible par le fournisseur.
- **Utilisateur** Définit les messages d'utilisateur ordinaires.
- **Assistant** Définit les messages d'assistant ordinaires.

Utilisez **Ajouter une variable** pour insérer une étiquette arrondie sur le curseur. **Texte brut** Affiche le même modèle avec des accolades doubles. **Message utilisateur** et **Réponse de l’assistant** Marquez où va le texte original. Chacun de ces deux modèles nécessite exactement un `{{prompt}}` pour enregistrer.

La copie ou la découpe d'une étiquette place sa source, par exemple `{{date}}`, sur le presse-papiers. Lorsque vous collez, l'éditeur riche transforme les variables reconnues en étiquettes. Le texte brut garde les accolades visibles. Pour afficher un nom de variable littéral, collez `\{{date}}`.

`{{memory_catalog}}` Répertorie les noms et descriptions de mémoire lorsque l'accès à la mémoire et les outils de mémoire sont activés.

Les variables de contexte comprennent `{{time}}`, `{{date}}`, `{{sent_time}}`, `{{sent_date}}`, `{{active_memory}}`, `{{skill_catalog}}`, `{{current_model_id}}` et `{{message_model_id}}`. `{{current_model_id}}` est le modèle sélectionné pour la requête sortante. `{{message_model_id}}` est résolu séparément pour chaque message historique ordinaire du modèle qui l'a créé et est vide lorsque ce message n'a pas d'identité de modèle. L'héritage `{{model_id}}` reste lisible comme un alias de `{{current_model_id}}` mais n'est plus proposé pour les nouveaux modèles.

Les anciennes variables d'orientation des outils enregistrées ne sont plus proposées. Si un modèle personnalisé en contient encore un, il apparaît comme un élément inconnu amovible et ne contribue aucun texte aux aperçus ou demandes. L'ouverture de l'éditeur ne réécrit pas le modèle enregistré.

Les variables se résolvent immédiatement avant chaque demande de fournisseur sortant, y compris la demande initiale, la poursuite de l'outil et les tentatives de transport. `{{active_memory}}` et `{{skill_catalog}}` sont capturés une fois lorsqu'une réponse démarre et reste fixe pour chaque demande de cette réponse afin de préserver la stabilité du cache-invite. Les modifications de mi-réponse s'appliquent à la réponse suivante ; La mémoire active actuelle peut être lue avec `active_memory_read`. Les aperçus de l'éditeur utilisent des exemples de valeurs sans geler les futures valeurs de requête.

Le modèle de système structuré sélectionné possède entièrement l'invite système ordinaire. Agora N'ajoute pas de mémoire cachée, de compétence, d'exécution ou de texte de guidage d'outils. Le modèle par défaut commence par un élément de texte modifiable contenant des réponses, des outils, de la mémoire, des compétences, des conversations passées, du Web, des périphériques, des sous-agents et de l'automatisation, et la demande à l'utilisateur. Ces sections restent présentes quels que soient les outils activés. Le catalogue de mémoire et le catalogue de compétences suivent, avec la dernière mémoire active. Access settings control tool availability; La suppression d'une variable supprime son contenu de l'invite.

Les modèles d'utilisateurs et d'assistants s'appliquent uniquement aux messages de conversation ordinaires. Les messages d'outils, le compactage du contexte, la génération de titres et d'autres chemins de génération spéciaux conservent leurs formats dédiés. L'enregistrement est explicite. Laisser un éditeur modifié demande s'il faut supprimer son brouillon.

## Gérer et sélectionner { #manage-and-select }

Les invites peuvent être modifiées, dupliquées, supprimées et marquées comme la valeur par défaut globale. Une conversation peut hériter de cette valeur par défaut ou sélectionner une autre invite enregistrée.

Seules les copies exactes et non modifiées des anciennes valeurs par défaut intégrées sont automatiquement mises à niveau. Les encapsuleurs de texte et de message du système personnalisé sont conservés. La valeur par défaut intégrée est définie par l'application et peut changer avec le comportement du produit.
