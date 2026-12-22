# SessionCore architecture

## Overview

The server owns all game rules and session state. Client code only renders optional presentation.

```text
Fabric events/commands
          ↓
ServerRuntime & Minecraft adapters
          ↓
GameService → GameEngine → domain rules
          ↓
JSON state store & semantic audit
          ↓
Minecraft effects & private client presentation
```

## Main parts

| Area | Responsibility |
|---|---|
| `domain` | Immutable `GameState`, duo/task/role values, pure rules. No Minecraft API dependency. |
| `application` | `GameService` validates actions, commits critical state, then publishes effects. |
| `persistence` | Strict state codec and JSON storage with backup/fail-closed recovery. |
| `configuration` | Loads gameplay, presentation, storage, task settings. |
| `audit` | Appends semantic records without role mappings/codewords. |
| `fabric` | Commands, lifecycle hooks, runtime, adapters for health, hunger, death, HUD, books, roles. |
| `client` | Optional task animation and audio. does not decide any gameplay. |

## Action flow

1. A command or Minecraft event becomes typed `GameAction`.
2. `GameEngine` applies domain rules and returns `Transition`.
3. For critical changes, `GameService` commits new state before effects/audit.
4. Minecraft adapters apply effects; compatible clients receive private cosmetic events.

Nested `GameService.execute` calls are rejected. Failed critical writes retain the candidate and block further mutations until recovery.

## State and recovery

`GameState` is the authoritative snapshot. Duo balances use server ticks; 20 ticks = one second. The `playerToDuo` index is derived from the duo map and is not saved.

World data lives in `<world>/sessioncore/`. Invalid or ambiguous state blocks SessionCore gameplay; backups are never restored automatically. ACTIVE sessions found at startup are saved as PAUSED before play.

Config lives in `config/sessioncore/`. Invalid config blocks gameplay. Task and role assignment happen only through producer commands.

## Client boundary

The server sends content-free, recipient-only payloads for animation/sound. Task text stays in server state and player's written book. Vanilla clients can play without the custom animation.

For launcher options and commands, see [testing](testing.md).
