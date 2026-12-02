"""Exercise the two-database backup and restore with runnable FlowTrack migrations."""

from pathlib import Path
import tempfile
import unittest

from recovery import backup, docker, isolated_postgres, verify

ROOT = Path(__file__).resolve().parents[2]
MIGRATIONS = ROOT / "backend/flowtrack-api/src/main/resources/db/migration"
SUBJECT = "11223344-1111-2222-3333-1234567890ab"


def sql(target, database, statement):
    result = docker("exec", target, "psql", "-X", "-U", "flowtrack", "-d", database,
                    "-v", "ON_ERROR_STOP=1", "-Atc", statement, capture_output=True, text=True)
    return result.stdout.strip()


class RecoveryTest(unittest.TestCase):
    def test_restores_both_archives_and_rejects_corruption(self):
        with tempfile.TemporaryDirectory(prefix="flowtrack-recovery-test-") as directory:
            archive = Path(directory) / "backup"
            with isolated_postgres() as source:
                for database in ("flowtrack", "keycloak"):
                    docker("exec", source, "createdb", "-U", "flowtrack", database)
                for migration in sorted(MIGRATIONS.glob("V*__*.sql"),
                                        key=lambda path: int(path.name.split("__")[0][1:])):
                    with migration.open("rb") as stream:
                        docker("exec", "-i", source, "psql", "-qX", "-U", "flowtrack",
                               "-d", "flowtrack", "-v", "ON_ERROR_STOP=1", stdin=stream)
                sql(source, "flowtrack", f"""
                    INSERT INTO users(keycloak_id,email,display_name)
                        VALUES ('{SUBJECT}','recovery@example.test','Recovery Demo');
                    INSERT INTO projects(project_key,name,created_by) VALUES ('DR','Recovery',1);
                    INSERT INTO project_members(project_id,user_id,project_role) VALUES (1,1,'PROJECT_ADMIN');
                    INSERT INTO issues(project_id,issue_number,title,reporter_id)
                        VALUES (1,1,'Restore this ticket',1);
                """)
                # Minimal identity fixture. The separate local drill uses the actual Keycloak database.
                sql(source, "keycloak", f"""
                    CREATE TABLE realm(id text PRIMARY KEY);
                    CREATE TABLE user_entity(id text PRIMARY KEY, realm_id text REFERENCES realm(id));
                    INSERT INTO realm VALUES ('flowtrack');
                    INSERT INTO user_entity VALUES ('{SUBJECT}','flowtrack');
                """)
                backup(source, archive)
                with self.assertRaises(FileExistsError):
                    backup(source, archive)

            restored = verify(archive)
            self.assertEqual({"users": 1, "projects": 1, "issues": 1,
                              "sprints": 0, "notifications": 0}, restored["flowtrack"])
            self.assertEqual({"realm": 1, "user_entity": 1}, restored["keycloak"])

            with (archive / "keycloak.dump").open("ab") as stream:
                stream.write(b"corrupt")
            with self.assertRaisesRegex(ValueError, "Checksum mismatch for keycloak.dump"):
                verify(archive)


if __name__ == "__main__":
    unittest.main()
