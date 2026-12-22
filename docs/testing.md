# Testing SessionCore

## Test launcher

Run from the project root:

```sh
python3 scripts/launch-test.py --clients 4
```

On Windows, use `python` instead of `python3`. `--clients` accepts 1–9 profiles. First four are GUI clients; additional profiles are offline role candidates.

To launch an isolated server scenario on port 25566:

```sh
python3 scripts/launch-test.py --scenario clean --clients 1
```

Available scenarios: `clean`, `active-state`, `corrupt-state`, `unsupported-schema`, `missing-state-with-backup`, `corrupt-state-with-backup`, `orphan-temp`, and `invalid-config`. Scenario mode accepts 1–4 GUI clients and preserves run directory for inspection.

## In-game chat commands

Enter commands in chat with a leading `/`. Producer commands require OP permission. Replace names, seconds, and duo IDs with the values for your session.

```text
/session status
/session start
/session pause
/session resume
/session end
/session reset
/session reload
/session retry-save

/duo pair <playerA> <playerB> [seconds]
/duo pair-random [seconds]
/duo pair-test-roster <offlinePlayers> [seconds]
/duo unpair <player>
/duo time <player> <add|set|sub> <seconds>

/task current
/task distribute
/task reroll <duo>
/task test-animation <player>
/task complete <duo>
/task fail <duo>

/role current
/role distribute
/role clear
```

The server console accepts the same commands without the leading `/`.
