# Install the FlowTrack demo

The release bundle contains the versioned Docker images, Compose files and demo fixtures for Linux/amd64 containers. Use Docker with Compose 2.24.4 or later. Download and extract the ZIP asset from the release. Its accompanying SHA-256 file allows an integrity check.

Open a terminal in the extracted directory and run:

```sh
docker load --input images.tar
docker compose -f docker-compose.yml -f compose.app.yml -f compose.release.yml up --no-build --pull never --wait
```

Open [FlowTrack](http://localhost:8088) and sign in as `alice`, `bob` or `carol` with the demo password `flowtrack-demo`. A fresh installation opens **Portail partenaires** with four sample tickets. Alice is the administrator, Bob is a member and Carol can view the board. Open DEMO-1 as Alice and assign it to Bob. Bob can open it from his notification and move it to **En cours**.

The demo uses a separate Compose project and loopback ports. It is intended for local evaluation. To stop the release and retain its data, run:

```sh
docker compose -f docker-compose.yml -f compose.app.yml -f compose.release.yml down
```

The tag workflow builds the archive, checks its checksum, loads the distributed images and runs the Alice/Bob browser scenario before publication. The [source-built demo](demo.md) supports development and the longer collaboration test.
