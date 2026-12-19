# Modèles locaux { #local-models }

Agora peut importer des modèles de langage GGUF pour l'inférence sur l'appareil lama.cpp.

## Importer { #import }

Ouvrez **Paramètres → Fournisseurs → Local** et importez un fichier GGUF. Agora copie le modèle dans un stockage géré par l'application ; Un fichier de projection multimodal facultatif peut être associé lorsqu'il est pris en charge. Les modèles importés sont activés automatiquement et peuvent être sélectionnés à partir de **Paramètres → Modèles** ou du sélecteur de modèle de chat.

Choisissez **Modèles recommandés** dans l'éditeur de modèles locaux ou lors de la configuration. Appuyez sur l'icône de téléchargement pour commencer. Appuyez sur la sonnerie pour faire une pause, puis recommencez avec l'icône de lecture ou supprimez le téléchargement partiel avec ×.

Choisissez parmi Qwen3.5 (0.8b, 2b, 4b), Gemma 4 (E2B IT, E4B IT) et MiniCPM5 (1B, 2B). Sur les appareils avec une mémoire limitée, essayez d'abord QWEN3.5 0.8b ou MiniCPM5 1b. Pour QWEN3.5 et Gemma 4, sélectionnez **mmproj** avant de télécharger pour inclure le projecteur de vision correspondant pour l'entrée d'image. La taille et la progression couvrent les deux fichiers. Laissez-le non coché pour le texte uniquement.

## Configurer et utiliser { #configure-and-use }

Le contexte et la capacité de génération spécifiques au modèle dépendent du GGUF et de la mémoire de l'appareil disponible. Les grandes tailles de contexte et les modèles nécessitent plus de RAM et peuvent être lents ou échouer sur les appareils contraints.

## Supprimer { #delete }

La suppression d'un modèle local importé supprime le GGUF géré par Agora et le fichier de projection associé. Il ne supprime pas un fichier source non lié en dehors du stockage géré d'Agora.

Révisez [Modèles](models.md), [Paramètres de génération](generation.md) et [Confidentialité et sécurité](privacy.md). Seule la version F-Droid inclut le bac à sable Alpine séparé. Vous n'en avez pas besoin pour exécuter des modèles avec lama.cpp.
