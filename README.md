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

The dedicated development server uses `run/` as its working directory. Its disposable world is `run/world`, its local configuration is `run/server.properties`, and logs are under `run/logs/`. SessionCore sets server difficulty to Peaceful on startup. The dev server is offline mode and bound to `127.0.0.1`; do not put production worlds or credentials there. Start it with `./gradlew runServer`, then stop it with `stop` in the server console.

On first server startup, SessionCore copies its validated defaults to `run/config/sessioncore/config.json`. For production, the same config is created under the server's `config/sessioncore/` directory. The file is strict: unknown fields, unsupported schema versions, enum values and invalid numeric settings stop SessionCore initialization and are reported with a field path. Existing invalid files are preserved for correction.

The client configurations launch Alice, Bob, Charlie, and Dana in separate directories with `./gradlew runClient1`, `./gradlew runClient2`, `./gradlew runClient3`, and `./gradlew runClient4`. Connect them to `localhost:25565` while the development server is running. Their client logs are under the matching `run/clientN/logs/` directories. Paired players see their own shared remaining time, derived tier, and session phase in a private ActionBar, colored green/yellow/red/dark gray by tier; unpaired players see only the session phase. With `presentation.useScoreboardTeams=true`, public tier colors appear in vanilla tab/nametag team formatting. SessionCore uses the reserved `sc_green`, `sc_yellow`, `sc_red`, and `sc_dead` teams, and leaves any unmarked team or foreign membership untouched. Set the option to `false` to remove SessionCore-owned tier teams. HUD and scoreboard updates do not change game state. Team colors affect vanilla team formatting; chat color depends on the server's chat formatter.

Persistent game state is world-relative: `<world>/sessioncore/state.json`, with a last-known-good `state.json.bak` and same-directory `state.json.tmp`. State commits force file contents and require an atomic rename; the store never falls back to a non-atomic replacement. Directory sync is attempted after renames. Filesystem/provider support varies, so a failed sync or ambiguous move is reported as uncertain and must not be treated as committed. These files are independent of Minecraft's player/chunk saves: atomic rename does not make the game world and SessionCore state one transaction, and no filesystem API can promise survival of every hardware or power failure. A missing state with backup/temp files is a recovery case, not a new game; the store does not restore backups automatically.

Critical game actions pass through a server-thread-confined `GameService`. It persists each accepted revision before publishing it or calling effect sinks. Storage failure retains the exact candidate and faults further mutations; effect or audit failures are reported after commit without rolling state back. Death notices are private, labeled by session, and retained per player until handed to the server's send operation and acknowledged; a crash before checkpoint may cause a notice to be shown again. The world-scoped JSONL audit log is `<world>/sessioncore/audit.jsonl`, rotates at 16 MiB to one retained `audit.jsonl.1`, and records IDs, revisions, outcomes, death cause/participants, and before/after state.

At startup, SessionCore creates an IDLE state only when the world has no state or recovery artifacts. Invalid configuration or state blocks gameplay and reports a diagnostic; valid backups are reported by revision and never restored automatically. A saved ACTIVE session is committed as PAUSED with the same roster and balances before service starts. Dirty snapshots are checkpointed on a monotonic timer (60 seconds by default) and at clean shutdown. Storage faults freeze mutations; retry first checks uncertain disk outcomes and never replays effects.

Producer commands require OP level 2 or higher; the server console is allowed. Use `/session status`, `/session start`, `/session pause`, `/session resume`, `/session end`, and `/session retry-save`. Status includes storage fault/pending revision, last critical action, last death-effect outcome, and any unresolved death diagnostic. Pair two online players with `/duo pair <playerA> <playerB>`, or set their initial balance with `/duo pair <playerA> <playerB> <seconds>`. Correct balance with `/duo time <player> <add|set|sub> <seconds>` and remove a player's duo with `/duo unpair <player>`. Time and unpair accept an online name or a UUID already in the roster, so known offline players can be targeted safely. Pairing after a round has started requires an explicit balance. Status and action replies are private. Duo clocks advance once per server tick while ACTIVE, according to `tickOfflineDuos` and online partner presence. If offline ticking is enabled on a dedicated server, set `pause-when-empty-seconds=-1` so Minecraft continues invoking ticks with no players; SessionCore warns when this conflicts. Natural death effects and durable notices are implemented. M4 implements shared health, healing, hunger, saturation, and durable offline partner-death reconciliation; tasks and roles remain unimplemented.

If `/session status` reports a storage fault, stop gameplay and inspect the fault before running `/session retry-save`. Retry confirms uncertain disk state before writing and preserves the retained candidate. A committed pending partner-death marker is rechecked against the current duo and target's live state, without applying the shared balance penalty again. A crash can persist Minecraft player/world data and SessionCore JSON independently, so the two systems can still disagree about whether a death completed; reconnect reconciliation treats an already-dead target as complete.

The package boundaries follow the dependency direction in `docs/sessioncore_architecture_v2.md`: Fabric, persistence, configuration, and audit adapters depend inward on application/domain types; application depends on domain and its own ports. An automated source-import boundary check is not configured yet.

## License

This template is available under the CC0 license. Feel free to learn from it and incorporate it in your own projects.
