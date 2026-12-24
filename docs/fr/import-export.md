# Importation et exportation { #import-export }

Ouvrez **Paramètres → Importation et exportation** pour déplacer ou sauvegarder des données Agora.

## Agora Archives { #agora-archives }

Un fichier `.agora` est une archive zip versionnée (actuellement formater la version 4). Selon les catégories sélectionnées, il peut contenir :

- conversations, exécutions, messages, tâches, boucles et données de graphes associées ;
- pièces jointes, médias d'outils et brouillon de médias ;
- mémoire active, mémoires et compétences enregistrées;
- Invites système ;
- paramètres d'application et une police personnalisée importée ;
- Clés API du fournisseur et autres secrets, uniquement lorsqu'ils sont explicitement sélectionnés.

!!! warning "Protégez les archives contenant des secrets"
    Les secrets inclus sont stockés non cryptés dans l'archive. Stockez et transférez ce fichier aussi soigneusement que les informations d'identification d'origine.

Avant une importation native, Agora charge un aperçu et répertorie les catégories présentes. Choisissez **Fusionner**, **Remplacer** ou **Ignorer** indépendamment pour les conversations, les mémoires, les invites système, les paramètres et les clés API. Une version d'archive L'application installée ne prend pas en charge affiche une erreur et désactive la confirmation d'importation.

Aperçu natif Chargement, importation et exportation, utilisez des boîtes de dialogue de progression circulaire non annulables étiquetées respectivement **Chargement…**, **Importation…** et **Exportation…**.

## ChatGPT et Claude Importations { #chatgpt-and-claude-imports }

ChatGPT et Claude Les fichiers ZIP d'exportation peuvent être importés directement. Prévisualisez l'exportation et choisissez les conversations à importer.

- **Fusionner** Conserve les autres conversations existantes et importe les conversations sélectionnées.
- **Remplacer** Supprime toutes les conversations existantes et conserve uniquement les conversations importées sélectionnées. Agora montre une deuxième confirmation destructrice avant qu'elle ne commence.

Ces importations utilisent une boîte de dialogue de progression linéaire non annulable basée sur des pourcentages. Les enregistrements de la pièce jointe Claude peuvent contenir des métadonnées sans les octets de pièce jointe d'origine, selon l'exportation source.

## Sauvegarde automatique { #automatic-backup }

WorkManager peut créer des sauvegardes périodiques avec une destination, une planification, un ensemble de catégories et une politique de rétention sélectionnées. La planification en arrière-plan d'Android est le meilleur effort ; La politique de la batterie et l'accès au stockage peuvent affecter la synchronisation.

Voir [Confidentialité et sécurité](privacy.md).
