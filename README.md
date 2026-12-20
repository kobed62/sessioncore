# SessionCore

Server-side session management for creator SMPs.

## Setup

For setup instructions, please see the [Fabric Documentation page](https://docs.fabricmc.net/develop/getting-started/creating-a-project#setting-up) related to the IDE that you are using.

## Developer workflow

Use the Gradle wrapper from the repository root:

```sh
./gradlew clean test build
```

JUnit tests live under `src/test/java`, mirroring the production package layout. Run `./gradlew test` for a quick test-only pass. Gradle writes test reports to `build/reports/tests/test/index.html` and XML results to `build/test-results/test/`.

The dedicated development server uses `run/` as its working directory. Its disposable world is `run/world`, its local configuration is `run/server.properties`, and logs are under `run/logs/`. The dev server is offline mode and bound to `127.0.0.1`; do not put production worlds or credentials there. Start it with `./gradlew runServer`, then stop it with `stop` in the server console.

The existing client configurations launch Alice and Bob in separate directories with `./gradlew runClient1` and `./gradlew runClient2`. Connect both to `localhost:25565` while the development server is running. Their client logs are under `run/client1/logs/` and `run/client2/logs/`.

No architecture import check is configured yet: there are no domain or application packages to check. Add that check when those boundaries are introduced, so it enforces real dependencies rather than passing vacuously.

## License

This template is available under the CC0 license. Feel free to learn from it and incorporate it in your own projects.
