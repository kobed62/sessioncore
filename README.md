# SessionCore

Server-authoritative session management for creator SMPs. One universal Fabric JAR contains dedicated-server gameplay and optional client presentation support; the client side does not start gameplay on singleplayer or unrelated servers.

## Setup

For setup instructions, please see the [Fabric Documentation page](https://docs.fabricmc.net/develop/getting-started/creating-a-project#setting-up) related to the IDE that you are using.

For deployment, install the same universal JAR on the dedicated server and, when custom presentation is available, on participating clients. Server gameplay runs only through the dedicated-server entrypoint. Vanilla clients remain compatible with gameplay and written task books; the companion client is optional and is inactive on singleplayer and unrelated servers. M6.3 establishes the client bootstrap and typed S2C channel; task animation reception and rendering arrive in later M6 subphases.

## Developer workflow

Use the Gradle wrapper from the repository root:

```sh
./gradlew clean test build
```

JUnit tests live under `src/test/java`, mirroring the production package layout. Run `./gradlew test` for a quick test-only pass. Gradle writes test reports to `build/reports/tests/test/index.html` and XML results to `build/test-results/test/`.

The dedicated development server uses `run/` as its working directory. Its disposable world is `run/world`, its local configuration is `run/server.properties`, and logs are under `run/logs/`. The dev server uses normal difficulty, survival mode, and has the whitelist disabled. It is offline mode and bound to `127.0.0.1`; do not put production worlds or credentials there. Start it with `./gradlew runServer`, then stop it with `stop` in the server console.

On first server startup, SessionCore copies its validated defaults to `run/config/sessioncore/config.json` and `tasks.json`. For production, both files are created under the server's `config/sessioncore/` directory. Both are strict: unknown fields, unsupported schema versions, enum values, invalid numeric settings and unknown biome registry keys stop SessionCore initialization and are reported with a field path. Existing invalid files are preserved for correction. `/session reload` validates both files before publishing either. Gameplay rules take effect next session; presentation and checkpoint settings apply immediately; catalog changes affect future task assignments and rerolls. Current assignments keep their saved definition, reward and trigger after edits or deletion from `tasks.json`.

The client run configurations include nine separate offline test profiles (Alice, Bob, Charlie, Dana, Test05–Test09), each with its own `run/clientN` directory. The multi-client harness launches at most the first four as GUI clients; additional test profiles are added as offline roster candidates for role selection. Client logs are under the matching `run/clientN/logs/` directories. Vanilla clients remain compatible with server gameplay and task books. Paired players see their own shared remaining time, derived tier, and session phase in the configured private ActionBar or private Boss Bar, colored by tier; unpaired players see only the session phase. With `presentation.useScoreboardTeams=true`, public tier colors appear in vanilla tab/nametag team formatting. SessionCore uses the reserved `sc_green`, `sc_yellow`, `sc_red`, and `sc_dead` teams, and leaves any unmarked team or foreign membership untouched. Set the option to `false` to remove SessionCore-owned tier teams. HUD and scoreboard updates do not change game state. Team colors affect vanilla team formatting; chat color depends on the server's chat formatter.

### Multi-client testing

Run the harness from the repository root:

```sh
scripts/launch-test.sh --clients 8
```

For an isolated scenario fixture instead, use `scripts/launch-test.sh --scenario clean --clients 4`. See `docs/m8_manual_verification.md` for the supported scenario commands.

`--clients` is the total number of test profiles (1–9). The launcher requires KDE Plasma/KWin, `qdbus6`, and `xterm`. It waits for the server to finish starting before launching at most four GUI clients (Alice–Dana), which quick-connect to localhost and are tiled on screen. The remaining profiles are offline role candidates: `--clients 8` means four GUIs plus four candidates, so run `/duo pair-test-roster 4`; `--clients 9` means four GUIs plus five candidates, so run `/duo pair-test-roster 5`. The development server is offline mode, bound to `127.0.0.1`, and intended only for local testing. Keep Alice OP in `run/ops.json` so the in-game producer commands are available.

As Alice, run `/session reset` to clear SessionCore state to IDLE, Session 0 and zero pairs. This is an in-game command and the server stays up. It removes SessionCore-owned task books; it leaves the world and unrelated inventory items alone. Then run `/duo pair-random` to pair the online GUI clients. Add offline candidates with `/duo pair-test-roster <count>`; for nine total profiles, use `/duo pair-test-roster 5`. These stable `Test05`–`Test09` offline UUIDs are eligible for role selection, but do not log in or appear in the online player list. An odd candidate remains unpaired. After Session 0, pairing requires a balance, for example `/duo pair-random 86400` and `/duo pair-test-roster 5 86400`.

Persistent game state is world-relative: `<world>/sessioncore/state.json`, with a last-known-good `state.json.bak` and same-directory `state.json.tmp`. State commits force file contents and require an atomic rename; the store never falls back to a non-atomic replacement. Directory sync is attempted after renames. Filesystem/provider support varies, so a failed sync or ambiguous move is reported as uncertain and must not be treated as committed. These files are independent of Minecraft's player/chunk saves: atomic rename does not make the game world and SessionCore state one transaction, and no filesystem API can promise survival of every hardware or power failure. A missing state with backup/temp files is a recovery case, not a new game; the store does not restore backups automatically.

Critical game actions pass through a server-thread-confined `GameService`. It persists each accepted revision before publishing it or calling effect sinks. Storage failure retains the exact candidate and faults further mutations; effect or audit failures are reported after commit without rolling state back. Death notices are private, labeled by session, and retained per player until handed to the server's send operation and acknowledged; a crash before checkpoint may cause a notice to be shown again. The world-scoped JSONL audit log is `<world>/sessioncore/audit.jsonl`, rotates at 16 MiB to one retained `audit.jsonl.1`, and records IDs, revisions, outcomes, death cause/participants, and before/after state.

At startup, SessionCore creates an IDLE state only when the world has no state or recovery artifacts. Invalid configuration or state blocks gameplay and reports a diagnostic; valid backups are reported by revision and never restored automatically. A saved ACTIVE session is committed as PAUSED with the same roster and balances before service starts. Dirty snapshots are checkpointed on a monotonic timer (60 seconds by default) and at clean shutdown. Storage faults freeze mutations; retry first checks uncertain disk outcomes and never replays effects.

Producer commands require OP level 2 or higher; the server console is allowed. Use `/session status`, `/session reload`, `/session start`, `/session pause`, `/session resume`, `/session end`, `/session reset`, and `/session retry-save`. Reset immediately clears SessionCore roster, tasks, notices, roles and round number from any phase without restarting the server. Pair online players with `/duo pair <playerA> <playerB>` or `/duo pair-random [seconds]`; random pairing uses currently online unpaired players and leaves one unmatched when the count is odd. After Session 0, the balance argument is required. Correct balance with `/duo time <player> <add|set|sub> <seconds>` and remove a player's duo with `/duo unpair <player>`. Time and unpair accept an online name or a UUID already in the roster, so known offline players can be targeted safely. Status and action replies are private. Duo clocks advance once per server tick while ACTIVE, according to `tickOfflineDuos` and online partner presence. If offline ticking is enabled on a dedicated server, set `pause-when-empty-seconds=-1` so Minecraft continues invoking ticks with no players; SessionCore warns when this conflicts. Tasks support producer-controlled private distribution, manual settlement, verified PvP attribution and sampled biome observations. New assignments are not delivered automatically. OPs run `/task distribute` during an active session to show the private red title `your secret is ...` for two seconds, play the book animation, then add each online assigned player's written book to inventory after the animation finishes. `/task test-animation <player>` sends one cosmetic reveal event to a selected online player for client troubleshooting; it does not create or alter a task or book. Role assignments are not made or revealed at session start. An OP runs `/role distribute` during an active session to select one Boogeyman, two Secret Society members from different duos, and normal roles for the other paired players, then privately reveal each online player's role in a two-stage title. Only Society members get a shared codeword. `/role current` is self-only; `/role clear` removes the distribution. At zero duo time, both members are moved to spectator and stay there through respawn/reconnect; a positive time correction restores survival. Final elimination by natural death produces one visual-only lightning strike at the victim's death location. Shared damage also triggers the partner's hurt animation without dealing extra damage.

If `/session status` reports a storage fault, stop gameplay and inspect the fault before running `/session retry-save`. Retry confirms uncertain disk state before writing and preserves the retained candidate. A committed pending partner-death marker is rechecked against the current duo and target's live state, without applying the shared balance penalty again. A crash can persist Minecraft player/world data and SessionCore JSON independently, so the two systems can still disagree about whether a death completed; reconnect reconciliation treats an already-dead target as complete.

The package boundaries follow the dependency direction in `docs/sessioncore_architecture_v2.md`: Fabric, persistence, configuration, and audit adapters depend inward on application/domain types; application depends on domain and its own ports. An automated source-import boundary check is not configured yet.

### Host-local performance snapshot

Run `./gradlew performanceBenchmark` to repeat these standalone Java measurements. The run below used 500 warmup operations and 2,000 measured samples for each stage and roster size on 2026-12-22: Java 25.0.5.1, Minecraft 26.4.1, a 13th Gen Intel Core i7-13620H (16 online logical CPUs), and an NVMe-backed ext4 filesystem. Values are microseconds; durable commit and audit rows include filesystem force operations.

| Stage | Duos | p50 (µs) | p95 (µs) | p99 (µs) | Max (µs) |
|---|---:|---:|---:|---:|---:|
| `GameEngine.apply` | 10 | 6.563 | 11.679 | 20.376 | 287.406 |
| `GameState` construction | 10 | 2.730 | 3.819 | 4.940 | 98.712 |
| `StateCodec.encode` | 10 | 19.174 | 33.063 | 47.678 | 1,659.274 |
| `JsonStateStore.commit` | 10 | 2,626.656 | 4,465.803 | 5,281.603 | 12,124.034 |
| `JsonlAuditSink.append` | 10 | 439.265 | 942.543 | 1,130.699 | 8,930.071 |
| `GameEngine.apply` | 20 | 5.319 | 12.495 | 13.455 | 39.683 |
| `GameState` construction | 20 | 1.603 | 1.715 | 1.897 | 1,477.901 |
| `StateCodec.encode` | 20 | 30.204 | 33.690 | 38.893 | 134.612 |
| `JsonStateStore.commit` | 20 | 3,151.912 | 4,812.153 | 5,430.066 | 18,597.039 |
| `JsonlAuditSink.append` | 20 | 572.557 | 922.328 | 1,107.075 | 19,358.726 |

These are component diagnostics, not end-to-end Minecraft tick timings. Engine, state-construction, and encoding p99 values are below the 50,000 µs 20 TPS budget in this run. Filesystem percentiles are specific to this machine and do not establish production-host durability or latency. The isolated maxima show why p50/p95/p99 and max are all recorded.

## License

This template is available under the CC0 license. Feel free to learn from it and incorporate it in your own projects.
