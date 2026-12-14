"""Verify committed-offset lag with an isolated Kafka broker and Kafka Exporter."""

import subprocess
import tempfile
import time
import uuid
from pathlib import Path


INFRASTRUCTURE = Path(__file__).resolve().parents[1]
TOPIC = "flowtrack.issue.events"
GROUP = "flowtrack-notifications-v1"


def kafka(compose, tool, *args, messages=None):
    return subprocess.run(
        [*compose, "exec", "-T", "kafka", f"/opt/kafka/bin/{tool}.sh",
         "--bootstrap-server", "kafka:9092", *args],
        input=messages, text=True, timeout=45, check=True,
    )


def expect_lag(compose, expected):
    deadline = time.monotonic() + 45
    observed = None
    while time.monotonic() < deadline:
        response = subprocess.run(
            [*compose, "exec", "-T", "kafka", "wget", "-q", "-T", "4", "-O", "-",
             "http://kafka-exporter:9308/metrics"],
            capture_output=True, text=True, timeout=15,
        )
        if response.returncode == 0:
            for line in response.stdout.splitlines():
                if (line.startswith("kafka_consumergroup_lag{")
                        and f'consumergroup="{GROUP}"' in line
                        and f'topic="{TOPIC}"' in line
                        and 'partition="0"' in line):
                    observed = float(line.split()[-1])
                    if observed == expected:
                        print(f"{GROUP} lag is {expected} records", flush=True)
                        return
        time.sleep(1)
    raise AssertionError(f"Expected Kafka consumer lag {expected}, last sample was {observed}")


def main():
    with tempfile.TemporaryDirectory(prefix="flowtrack-kafka-lag-") as directory:
        override = Path(directory) / "no-host-ports.yml"
        override.write_text("services:\n  kafka:\n    ports: !reset []\n", encoding="utf-8")
        project = "flowtrack-lag-" + uuid.uuid4().hex[:10]
        compose = [
            "docker", "compose", "-p", project,
            "-f", str(INFRASTRUCTURE / "docker-compose.yml"),
            "-f", str(INFRASTRUCTURE / "compose.monitoring.yml"),
            "-f", str(override),
        ]
        try:
            subprocess.run(
                [*compose, "up", "--build", "--wait", "--wait-timeout", "90", "kafka"],
                timeout=170, check=True,
            )
            kafka(compose, "kafka-topics", "--create", "--topic", TOPIC,
                  "--partitions", "1", "--replication-factor", "1")
            kafka(compose, "kafka-console-producer", "--topic", TOPIC, messages="fixture\n" * 5)
            kafka(compose, "kafka-console-consumer", "--topic", TOPIC, "--group", GROUP,
                  "--from-beginning", "--max-messages", "1", "--timeout-ms", "15000")

            subprocess.run([*compose, "up", "-d", "kafka-exporter"], timeout=100, check=True)
            expect_lag(compose, 4)
            kafka(compose, "kafka-console-consumer", "--topic", TOPIC, "--group", GROUP,
                  "--from-beginning", "--max-messages", "4", "--timeout-ms", "15000")
            expect_lag(compose, 0)
        except Exception:
            subprocess.run([*compose, "logs", "--tail", "25"], timeout=20, check=False)
            raise
        finally:
            subprocess.run([*compose, "down", "--volumes"], timeout=55, check=True)


if __name__ == "__main__":
    main()
