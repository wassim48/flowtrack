# Kanban et Redis (phase 3)

Depuis `infrastructure`, lancer `docker compose up -d redis`. L’API utilise
`localhost:16379` par défaut. Les variables `REDIS_HOST` et `REDIS_PORT`
permettent de changer cette adresse.

- `GET /api/projects/{projectId}/board` renvoie les tickets groupés par statut.
- `GET /api/projects/{projectId}/board/counters` renvoie les quatre effectifs,
  y compris les statuts vides. Une lecture à froid utilise un GROUP BY PostgreSQL.
- Chaque requête vérifie en base l’appartenance au projet avant de lire Redis.
  Un trigger change la révision du tableau dans la transaction d’écriture.
  Les nouvelles lectures utilisent cette révision dans leur clé. Les anciennes
  entrées expirent après 60 secondes. Un rollback conserve la révision précédente.
- En cas d’indisponibilité de Redis, le tableau et les compteurs sont lus en
  PostgreSQL. Les compteurs Micrometer `flowtrack.board.cache` utilisent le tag
  `result` (hit, miss, unavailable, write_error ou invalid).
- La création est limitée à 30 requêtes par utilisateur sur une fenêtre de
  60 secondes ouverte par sa première tentative autorisée. La propriété
  `flowtrack.issue-creates-per-minute` règle ce seuil. Un dépassement renvoie
  HTTP 429. Si Redis est indisponible, la création reste possible et la métrique
  `flowtrack.issue.create.limit.unavailable` enregistre le contournement.

La suppression est réservée à l’administrateur du projet et exige la version
affichée du ticket. Une version périmée renvoie HTTP 409.

Les tests de `IssueControllerIntegrationTest` lancent PostgreSQL et Redis
avec Testcontainers, puis vérifient notamment la réutilisation d’une entrée,
le contrôle d’accès, les changements de révision et le dépassement de la limite.

## Comparer les temps de lecture

Depuis `backend/flowtrack-api`, avec Docker et Java 21, lancez le benchmark à la demande.

```sh
bash mvnw '-Dtest=IssueControllerIntegrationTest#measureBoardReadsAcrossRedisModes' -Dflowtrack.board.benchmark=true test
```

Sous PowerShell, utilisez `.\mvnw.cmd` à la place de `bash mvnw`.

Le test charge 1 000 tickets synthétiques répartis entre les quatre colonnes
et effectue 60 lectures en série par scénario après échauffement. Les temps
mesurent la requête MVC et la sérialisation de la réponse, sans transport HTTP
ni navigateur. La suppression de la clé avant chaque lecture à froid se fait
en dehors du chronométrage. Pour le scénario d’indisponibilité, le test met en
pause son conteneur Redis et le réactive à la fin.

Les compteurs Micrometer confirment le chemin suivi pour chaque lecture.
Toutes les réponses doivent avoir le statut 200 et le même contenu.
Les percentiles décrivent cette exécution locale sur données synthétiques.

### Mesure locale du 14 décembre 2026

Windows avec Docker Desktop, Intel Core i7-10610U, Java 21, PostgreSQL 16 et
Redis 7. La réponse complète faisait 529 868 octets.

| État de Redis | Lectures | p50 (ms) | p95 (ms) |
| --- | ---: | ---: | ---: |
| Cache chaud | 60 | 50,084 | 59,970 |
| Cache froid | 60 | 93,547 | 115,432 |
| Conteneur en pause | 60 | 595,281 | 626,897 |

Le délai à l’arrêt simulé inclut l’attente du timeout Redis de 500 ms et la
lecture PostgreSQL. Les 180 réponses mesurées correspondent au même tableau.
