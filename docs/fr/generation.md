# Paramètres de génération { #generation }

Ouvrez **Paramètres → Génération** pour configurer les paramètres de demande par défaut. Les remplacements spécifiques à la conversation peuvent remplacer ces valeurs.

## Paramètres communs { #common-parameters }

- Contrôle de la température aléatoire.
- Top P limite la masse de probabilité cumulée.
- Top K limite les jetons de candidats lorsqu'ils sont pris en charge.
- Les jetons de sortie maximums limitent la réponse générée.
- Pénalités de fréquence et de présence décourager la répétition lorsqu'elle est prise en charge.

Agora Envoie uniquement les paramètres pris en charge par le protocole de fournisseur sélectionné.

## Raisonnement { #thinking }

Activez un budget de réflexion et choisissez un budget de jetons ou un niveau de raisonnement pris en charge : **Très faible**, **Faible**, **Moyenne**, **Élevée**, **Très élevé** ou **Max.**. Le support du fournisseur et du modèle varie; Les contrôles non pris en charge peuvent être ignorés ou traduits par cet adaptateur de fournisseur.

## Niveau de service compatible OpenAI { #openai-compatible-service-tier }

Pour les points de terminaison compatibles, le niveau de service peut être **Désactivé**, **Automatique**, **Par défaut**, **Flexible** ou **Rapide**. La disponibilité, la latence et la facturation sont contrôlées par le fournisseur.

## Qualité d'image { #image-quality }

La qualité des images s'applique aux nouvelles images Agora Prépare la saisie du modèle, y compris les pièces jointes, les images d'outils, les images générées, les captures d'écran du téléphone, les pages PDF et les images vidéo. Choisissez Light (1024 px / JPEG 75), équilibré (2048 px / JPEG 80, par défaut), élevé (4096 px / JPEG 95) ou personnalisé. Custom prend en charge un bord le plus long de 128 à 8192 px et la qualité JPEG de 1 à 100. Paramètres Enregistrer immédiatement ; Les valeurs personnalisées restent disponibles lors de la commutation de préréglages. Les images avec transparence utilisent png. Les images raster existantes ne sont jamais agrandies.

L'évolution de la qualité affecte le traitement ultérieur. Les pièces jointes terminées, l'historique et les demandes en file d'attente ou à nouveau conservent leurs octets d'image existants. Les lots PDF et vidéo conservent la qualité sélectionnée au début du traitement. Les images de session à distance conservent leurs octets d'origine reçus.

## Paramètres associés { #related-settings }

La budgétisation contextuelle et Compact sont configurées séparément sous [Contexte](context.md). Les titres automatiques utilisent [Génération de titres](title-generation.md) et les valeurs par défaut spécifiques à l'image utilisent [Génération d’images](image-generation.md).
