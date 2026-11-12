# Sprints

Depuis le tableau du projet, cliquer sur Sprints. Un administrateur peut créer
un sprint avec un nom, un objectif et des dates prévues, puis y ajouter les
tickets inachevés du backlog. Les membres et lecteurs peuvent consulter les sprints.

Les états sont PLANNED, ACTIVE et COMPLETED. Chaque projet accepte un seul
sprint actif. Les changements utilisent une version attendue et un verrou
transactionnel du projet. Une demande sur une version périmée renvoie HTTP 409.

À la clôture, choisir explicitement le backlog ou un autre sprint planifié
du même projet pour les tickets inachevés. Le bilan conserve les clés, titres
et statuts des tickets à cet instant, même après leur modification ou suppression.
Les tickets terminés ne retournent pas dans le backlog à planifier.

L’API est accessible sous /api/projects/{project}/sprints :
GET/POST pour la liste et la création, GET /backlog, GET /{id}/issues,
PUT/DELETE /{id}/issues/{number}, POST /{id}/start et POST /{id}/complete.
La clôture attend expectedVersion, destination (BACKLOG ou SPRINT) et,
pour un transfert, targetSprintId.

Les événements SPRINT_CREATED, SPRINT_STARTED, SPRINT_COMPLETED,
ISSUE_ADDED_TO_SPRINT et ISSUE_REMOVED_FROM_SPRINT passent par
l’outbox vers flowtrack.sprint.events. Le flux projet les utilise pour
actualiser les vues ouvertes dans les autres sessions.

SprintIntegrationTest couvre le cycle, les accès, les dates, les versions,
les transferts et les démarrages concurrents. Le test navigateur vérifie
la planification par Alice et la consultation par Bob.

## Estimations

Les tickets acceptent une échéance facultative (date locale, sans heure) et
des points d’effort facultatifs, entiers de 0 à 1000. Une valeur vide signifie
non estimé. Les nombres décimaux sont refusés, sans arrondi implicite.

La création utilise dueDate et storyPoints. Pour PATCH, fournir
planning: { dueDate, storyPoints }. Omettre planning conserve les champs
existants ; des valeurs nulles dans planning les effacent. Les changements
exigent toujours expectedVersion.

Le contenu des sprints inclut les points. À la clôture, leur valeur est copiée
dans le bilan avec le titre et le statut. Les anciens bilans ne disposant pas
d’estimations restent signalés comme non estimés.

## Étiquettes

Une fiche peut contenir jusqu’à dix étiquettes de quarante caractères chacune.
Dans le formulaire, les séparer par des virgules. Elles sont stockées en minuscules
après retrait des espaces de début et de fin. Chaque projet possède ses propres
étiquettes : deux projets peuvent avoir chacun une étiquette backend.

L’API de création accepte labels: ["backend", "sécurité"].
En modification, omettre labels conserve les associations ; labels: [] les retire.
La version du ticket change lors d’un changement des associations. Ces modifications
produisent ISSUE_UPDATED et invalident la lecture du tableau comme les autres champs.

Les contraintes de la table issue_labels vérifient le projet du ticket et de
l’étiquette. Le filtre Étiquette utilise les associations visibles sur le tableau,
et peut être combiné avec Mes tickets, le statut, la priorité et la recherche.
