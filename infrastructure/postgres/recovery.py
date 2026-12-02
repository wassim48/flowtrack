"""Export FlowTrack and Keycloak, or verify a backup in an isolated PostgreSQL container."""

import argparse
from contextlib import contextmanager
from datetime import datetime, timezone
from hashlib import sha256
import json
from pathlib import Path
import subprocess
from time import monotonic, sleep
from uuid import uuid4

DATABASES = {
    "flowtrack": ("users", "projects", "issues", "sprints", "notifications"),
    "keycloak": ("realm", "user_entity"),
}
IMAGE = "postgres:16-alpine"


def docker(*args, **kwargs):
    return subprocess.run(["docker", *args], check=True, **kwargs)


def digest(path):
    with path.open("rb") as stream:
        value = sha256()
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(block)
        return value.hexdigest()


def backup(source, destination):
    # Exclusive creation prevents replacing a previous backup.
    destination.mkdir()
    manifest = {}
    try:
        for database in DATABASES:
            archive = destination / f"{database}.dump"
            with archive.open("xb") as stream:
                docker("exec", "--", source, "pg_dump", "-U", "flowtrack", "-d", database,
                       "--format=custom", stdout=stream)
            manifest[archive.name] = digest(archive)
        (destination / "manifest.json").write_text(
            json.dumps({"format": 1, "createdAt": datetime.now(timezone.utc).isoformat(),
                        "sha256": manifest}, indent=2) + "\n", encoding="utf-8")
    except BaseException:
        # This directory was just created by us. Remove only our known files.
        for name in ("manifest.json", *(f"{database}.dump" for database in DATABASES)):
            (destination / name).unlink(missing_ok=True)
        destination.rmdir()
        raise


@contextmanager
def isolated_postgres():
    name = "flowtrack-recovery-" + uuid4().hex
    created = docker("create", "--name", name, "--network", "none",
                     "-e", "POSTGRES_USER=flowtrack", "-e", "POSTGRES_DB=postgres",
                     "-e", "POSTGRES_HOST_AUTH_METHOD=trust", IMAGE,
                     capture_output=True, text=True)
    container = created.stdout.strip()
    try:
        docker("start", container, stdout=subprocess.DEVNULL)
        deadline = monotonic() + 75
        while monotonic() < deadline:
            # The temporary server used during init listens only on a Unix socket.
            ready = subprocess.run(
                ["docker", "exec", container, "pg_isready", "-h", "127.0.0.1", "-U", "flowtrack"],
                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            if ready.returncode == 0:
                break
            sleep(1)
        else:
            docker("logs", "--tail", "20", container)
            raise RuntimeError("The isolated PostgreSQL server did not become ready")
        yield container
    finally:
        docker("rm", "--force", "--volumes", container, stdout=subprocess.DEVNULL)


def verify(source):
    manifest = json.loads((source / "manifest.json").read_text(encoding="utf-8"))
    if manifest.get("format") != 1:
        raise ValueError("Unsupported backup format")
    for database in DATABASES:
        archive = source / f"{database}.dump"
        if digest(archive) != manifest["sha256"].get(archive.name):
            raise ValueError(f"Checksum mismatch for {archive.name}")

    summary = {}
    with isolated_postgres() as target:
        for database, tables in DATABASES.items():
            docker("exec", target, "createdb", "-U", "flowtrack", "--template=template0", database)
            # Preserve binary data on Windows by connecting Docker directly to the file.
            with (source / f"{database}.dump").open("rb") as stream:
                docker("exec", "-i", target, "pg_restore", "-U", "flowtrack", "-d", database,
                       "--single-transaction", "--no-owner", "--no-privileges", stdin=stream)
            sql = "; ".join(f"SELECT count(*) FROM public.{table}" for table in tables)
            result = docker("exec", target, "psql", "-X", "-U", "flowtrack", "-d", database,
                            "-v", "ON_ERROR_STOP=1", "-Atc", sql, capture_output=True, text=True)
            summary[database] = dict(zip(tables, map(int, result.stdout.split()), strict=True))
    return summary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    actions = parser.add_subparsers(dest="action", required=True)
    export = actions.add_parser("backup", help="create a new local backup directory")
    export.add_argument("--container", required=True, help="source Compose PostgreSQL container")
    export.add_argument("directory", type=Path)
    restore = actions.add_parser("verify", help="verify checksums and restore on temporary PostgreSQL")
    restore.add_argument("directory", type=Path)
    args = parser.parse_args()
    try:
        if args.action == "backup":
            backup(args.container, args.directory)
            print(f"Backup completed in {args.directory}")
        else:
            print(json.dumps(verify(args.directory), indent=2))
    except (OSError, ValueError, RuntimeError, KeyError, subprocess.CalledProcessError) as error:
        parser.exit(1, f"Recovery command failed: {error}\n")


if __name__ == "__main__":
    main()
