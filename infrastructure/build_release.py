"""Build the self-contained FlowTrack Docker demo for GitHub Releases."""

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import tempfile
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile


ROOT = Path(__file__).resolve().parent
PLATFORM = "linux/amd64"
SERVICES = ("api", "web", "kafka", "redis", "postgres", "mailpit")
CONFIGURATION = (
    "docker-compose.yml", "compose.app.yml",
    "demo/flowtrack-realm.json", "postgres/init/01-create-keycloak-db.sql",
)


def compose_overlay(images, install=False):
    lines = ["name: flowtrack-release", "services:"]
    for service in (*SERVICES, "kafka-volume-init"):
        image = images["kafka" if service == "kafka-volume-init" else service]
        lines.extend((f"  {service}:", f"    image: {image}"))
        if install and service in SERVICES:
            lines.append("    build: !reset null")
        if install and service == "api":
            lines.extend(("    environment:", "      SPRING_FLYWAY_LOCATIONS: classpath:db/migration,classpath:db/demo"))
    return "\n".join(lines) + "\n"


def build(version, output):
    images = {service: f"flowtrack-release/{service}:{version}" for service in SERVICES}
    env = {**os.environ, "DOCKER_DEFAULT_PLATFORM": PLATFORM}
    output.mkdir(parents=True, exist_ok=True)
    archive = output / f"flowtrack-demo-{version}-linux-amd64.zip"
    with tempfile.TemporaryDirectory(prefix="flowtrack-release-") as directory:
        staging = Path(directory)
        build_override = staging / "compose.build.yml"
        build_override.write_text(compose_overlay(images), encoding="utf-8")
        base = ["docker", "compose", "-f", "docker-compose.yml", "-f", "compose.app.yml", "-f", str(build_override)]
        subprocess.run([*base, "build", "--pull", *SERVICES], cwd=ROOT, env=env, check=True)
        model = json.loads(subprocess.check_output([*base, "config", "--format", "json"], cwd=ROOT, text=True))
        keycloak = model["services"]["keycloak"]["image"]
        subprocess.run(["docker", "pull", "--platform", PLATFORM, keycloak], env=env, check=True)
        tar = staging / "images.tar"
        subprocess.run(["docker", "image", "save", "-o", str(tar), *images.values(), keycloak], env=env, check=True)
        packed = staging / archive.name
        with ZipFile(packed, "w", compression=ZIP_DEFLATED, compresslevel=4) as release:
            for path in CONFIGURATION:
                release.write(ROOT / path, path)
            release.writestr("compose.release.yml", compose_overlay(images, install=True))
            release.write(tar, tar.name)
        shutil.move(packed, archive)
    with archive.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()
    archive.with_suffix(".zip.sha256").write_text(f"{digest}  {archive.name}\n", encoding="ascii")
    print(archive)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("version")
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    if not re.fullmatch(r"v\d+\.\d+\.\d+", args.version):
        parser.error("Use a release version such as v1.0.0.")
    build(args.version, args.output.resolve())
