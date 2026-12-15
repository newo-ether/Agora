# Modèles { #models }

Ouvrez **Paramètres → Modèles** pour choisir le modèle par défaut et définir les modèles configurés qu’Agora peut utiliser.

## Modèle par défaut { #default-model }

Choisissez la valeur par défaut globale utilisée lorsqu'une conversation n'a pas de remplacement de modèle. Seuls les modèles activés apparaissent dans ce sélecteur et dans le sélecteur de modèle de chat.

## Modèles personnalisés { #custom-models }

Si le fournisseur ne renvoie pas l'ID dont vous avez besoin, ajoutez le modèle manuellement. Chaque entrée stocke un fournisseur, l'ID de modèle brut du fournisseur et un alias d'affichage optionnel. L'éditeur garde le fournisseur et l'identifiant brut séparés ; Lorsqu'aucun alias explicite n'est stocké, Agora peut afficher un alias amical inféré.

Les modèles personnalisés sont regroupés par fournisseur. Activez ou désactivez-les avec leurs cases à cocher, ou ouvrez une entrée pour la modifier ou la supprimer.

## Modèles récupérés { #fetched-models }

**Synchroniser depuis tous les fournisseurs** Récupère les catalogues de modèles à partir de fournisseurs configurés. Les fournisseurs non configurés sont ignorés et la prise en charge de la synchronisation dépend du fournisseur.

Lorsque la page s'ouvre, Agora démarre une synchronisation uniquement si l'empreinte digitale actuelle de la configuration du fournisseur diffère de la dernière tentative de synchronisation complète. Une tentative terminée enregistre qui a capturé l'empreinte digitale même lorsqu'un ou plusieurs fournisseurs échouent ; L'annulation ne l'enregistre pas. Utilisez la ligne de synchronisation pour réessayer manuellement sans modifier la configuration du fournisseur.

Lors de la synchronisation, la ligne est enchaînée de plus de 250 ms à **Synchronisation...** avec un indicateur circulaire de 24 DP. Agora n'affiche pas de snack-bar Start ; Il signale le résultat terminé par la suite.

Les modèles récupérés sont regroupés par fournisseur et peuvent être recherchés par fournisseur, ID de modèle brut, alias stocké ou alias inféré. La ligne présente le nom convivial séparément de son identité fournisseur/API. Utilisez la case à cocher pour rendre un modèle disponible et ouvrez son action d'alias pour renommer l'étiquette d'affichage.

La désactivation de n'importe quel modèle le supprime de la sélection. La suppression d'un modèle ajouté manuellement supprime cette entrée de configuration locale ; Aucune des deux actions ne supprime les données du fournisseur distant. Les fichiers GGUF de chat importés sont gérés sous le fournisseur local dans [Fournisseurs d’API](provider.md).

## Nom du fournisseur dans les étiquettes du modèle { #provider-name-in-model-labels }

La boîte de dialogue Renommer et l'éditeur de modèles personnalisés incluent **Afficher le nom du fournisseur** sous le champ d'alias. Lorsqu'il est activé, les étiquettes de modèle complètes affichent `Model name (Provider)` ; Lorsqu'ils sont désactivés, ils n'affichent que le nom du modèle. La modification ou la suppression de l'alias ne modifie pas ce commutateur. Les listes de paramètres regroupés par les fournisseurs conservent leurs étiquettes de fournisseur distinctes.

Cliquez sur **Enregistrer** pour enregistrer à la fois l'alias et le commutateur. Annuler, reculer ou rejeter la boîte de dialogue ignore les deux modifications. Les nouveaux modèles montrent le fournisseur par défaut. Lors de la mise à niveau, Agora initialise le commutateur une fois pour conserver la présentation précédente de chaque modèle existant. Le choix est inclus dans les sauvegardes des paramètres.

Voir [Fournisseurs d’API](provider.md) et [Paramètres de génération](generation.md).
