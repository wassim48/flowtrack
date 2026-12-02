# PostgreSQL backup and restore drill

FlowTrack uses two PostgreSQL databases. `flowtrack` contains the application data, Flyway history and outbox. `keycloak` contains the identity realm and users. Back up and restore the pair so the application can still match Keycloak subject IDs to its users.

Run from the repository root with Docker and Python 3.10 or later. For the local Docker demo:

```powershell
python infrastructure/postgres/recovery.py backup --container flowtrack-demo-postgres-1 flowtrack-backups/demo-2026-12-02
python infrastructure/postgres/recovery.py verify flowtrack-backups/demo-2026-12-02
```

Create the parent directory `flowtrack-backups` before running the commands. Choose a new destination for each backup. In the host development setup the PostgreSQL container is named `flowtrack-postgres`. Use either environment's container name explicitly. Look it up with `docker compose ps` if you changed the Compose project name. The commands use the local Compose database role `flowtrack`.

The backup directory contains two compressed custom-format dumps and a SHA-256 manifest. The verifier checks both hashes, restores the archives into a new PostgreSQL 16 container with no network or published ports, and queries the restored tables. It removes only the temporary container and its anonymous volume. A hash check detects accidental file corruption. Restore trusted archives.

`pg_dump` obtains a consistent snapshot per database. For a recovery point that spans the application and identity store, pause writers to both databases before taking the pair of dumps. The logical archives cover database contents and schema. Kafka offsets and its message log, Redis cache, roles and other cluster-level settings are covered by separate recovery decisions. Plan Kafka and outbox recovery together before starting consumers in a restored environment. The drill verifies a database restore and leaves the running application database untouched. [PostgreSQL backup documentation](https://www.postgresql.org/docs/16/backup-dump.html)

Keep backups outside Git. The default folder above is ignored. The dumps contain user identities and may contain credentials, so restrict who can read them and use protected storage for a shared environment.

GitHub Actions runs the drill against a synthetic project, ticket and matching identity fixture. It also checks that an existing backup is preserved and that verification rejects a corrupted archive. Run the same check locally with `python infrastructure/postgres/test_recovery.py -v`.
