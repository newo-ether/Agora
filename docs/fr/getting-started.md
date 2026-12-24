# Premiers pas { #getting-started }

Agora nécessite Android 8.0 ou une version ultérieure. Choisissez un fournisseur hébergé ou un modèle local lors de la configuration.

## Installer { #install }

Installez Agora à partir de F-Droid, Google Play ou la page des versions sur GitHub. Les fonctionnalités varient selon la distribution. La version F-Droid inclut le bac à sable Alpine.

## Configuration initiale { #first-setup }

1. Ouvrez le tiroir de conversation et sélectionnez **Paramètres**.
2. Ouvrez **Fournisseurs**. Connectez-vous avec **Compte ChatGPT** ou **Compte DeepSeek**, entrez les informations d'identification d'un fournisseur d'API ou configurez un modèle local. Voir [Modèles locaux](local-model.md). La connexion au compte est également disponible sur l'écran de bienvenue.
3. Ouvrez **Modèles**, synchronisez les modèles de fournisseur et activez les modèles que vous souhaitez utiliser.
4. Revenez à une conversation et sélectionnez un modèle dans la barre inférieure.
5. Envoyez un message.

Les demandes vont directement au point de terminaison configuré pour le fournisseur sélectionné. Révisez [Fournisseurs d’API](provider.md), [Modèles](models.md) et [Confidentialité et sécurité](privacy.md).

## Construire à partir de la source { #build-from-source }

Le projet actuel cible Android SDK 36 et utilise le workflow de génération de référentiel avec JDK 21. Android Studio et les composants Android SDK/NDK requis doivent être installés. Suivez les instructions du référentiel et utilisez les scripts de construction racine plutôt que d'assumer une ancienne ligne de base SDK/JDK.

## Configuration optionnelle { #optional-setup }

- Configurez le contexte et Compact sous [Contexte](context.md).
- Activez les outils externes sous [Appels d’outils](tools.md).
- Importez un modèle GGUF sous [Modèles locaux](local-model.md).
- Configurez la langue et l'apparence sous [Apparence](appearance.md) et [Langue](language.md).
