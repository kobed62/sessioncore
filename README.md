# SessionCore

SessionCore is a server-authoritative Fabric mod for Life Series style sessions. It provides duo clocks, shared vitals and lives, secret tasks and roles, and optional client-side presentation. Vanilla clients can play; the companion mod adds the task reveal animation and audio.

## Quick start

- Java 25 and the Minecraft/Fabric versions pinned in Gradle are required.
- Build and run tests: `./gradlew test build`
- Start local development server: `./gradlew runServer`
- Start local test harness: `python3 scripts/launch-test.py --clients 4` (Windows: `python scripts/launch-test.py --clients 4`)

## Documentation

- [Concise architecture](docs/architecture_concise.md) — short map of components and action flow.
- [Testing guide](docs/testing.md) — test launcher options and available in-game commands.
