# Automatisation { #automation }

Agora Fournit **Tâches** sauvegardé et par conversation **Boucle**. Ouvrez **Paramètres → Automatisation** pour contrôler l'accès au modèle et l'exécution en arrière-plan Android.

## Tâches { #tasks }

Ouvrez **Tâches** à partir de la navigation de l'application pour créer et gérer les invites enregistrées. Une tâche contient un nom et une invite, un remplacement de modèle facultatif et un programme de cron à cinq champs manuel, unique, quotidien, hebdomadaire, mensuel, annuel ou personnalisé.

Utilisez **Exécuter maintenant** pour exécuter une tâche sans attendre sa planification. Chaque exécution crée l'historique avec son statut et la conversation générée. La désactivation de l'exécution planifiée conserve la tâche disponible pour les exécutions manuelles. Un calendrier unique doit être à l'avenir.

## Boucles de conversation { #conversation-loops }

Une boucle appartient à une conversation et démarre une autre génération après un intervalle configuré. Il peut injecter une invite à chaque cycle et a une limite de sécurité maximale du cycle. Une seule boucle active peut appartenir à une conversation.

## Outils { #tools }

**Accéder aux tâches et aux boucles** est désactivé par défaut. Lorsqu'il est activé, le modèle peut créer, lister et supprimer des tâches et peut démarrer ou arrêter la boucle de la conversation en cours. L'autorisation est à nouveau vérifiée lorsqu'un outil s'exécute, ce qui fait que la désactiver bloque un appel déjà proposé de la modification de l'état d'automatisation.

!!! warning "Attention"
    Activez l'accès à l'automatisation uniquement lorsque vous souhaitez que le modèle modifie les planifications persistantes. Une invite planifiée peut appeler des fournisseurs et des outils activés en arrière-plan.

## Exécution de fond { #background-execution }

Agora utilise normalement des alarmes inexactes compatibles avec la batterie, donc Android peut retarder une course.

**Exécution exacte** Demande des alarmes exactes pour les tâches et les boucles. Sur Android 12 et plus récent, l'activer ouvre le flux d'accès au système **Alarmes et rappels** en cas de besoin. Si l'accès est refusé ou révoqué, Agora désactive l'exécution exacte et retombe sur une planification inexacte.

**Optimisation de la batterie** Indique si Android optimise actuellement Agora. Appuyez sur la ligne pour ouvrir les paramètres généraux d'optimisation de la batterie d'Android. Agora actualise le statut lorsque la page s'ouvre ou reprend ; Il ne demande pas directement une exemption pour lui-même.

Les alarmes exactes et une exemption d'optimisation de la batterie peuvent améliorer la fiabilité en arrière-plan, mais elles ne remplacent pas le réseau, le fournisseur de périphériques ou d'autres restrictions en arrière-plan Android.

## Fiabilité { #reliability }

Les tâches et les boucles utilisent le pipeline de génération de conversations normales et ne créent pas de deuxième écrivain lorsqu'une conversation est occupée. L'exécution de l'automatisation affiche une notification continue. Si une conversation cible est déjà générée, l'automatisation signale un résultat chargé au lieu de créer une exécution concurrente.
