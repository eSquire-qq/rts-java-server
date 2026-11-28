# RTS Java Server

Authoritative multiplayer server for a 2D real-time strategy game, written in Java 21 with Spring Boot.

The server is the single source of truth. Clients only send commands; the server validates every command, runs the simulation on a fixed tick and broadcasts the full match state to all players.

**Game client (Unity):** [rts-game](https://github.com/eSquire-qq/rts-game)

## Features

- **Authoritative simulation.** Movement, combat, resource gathering, building and unit training all run on the server. The client never decides the outcome.
- **Fixed tick loop.** 20 ticks per second (50 ms), one `ScheduledExecutorService` per match.
- **Command queue.** Player commands arrive on network threads, go into a `ConcurrentLinkedQueue` and are applied at the start of the next tick, so the simulation itself is single-threaded.
- **Command validation.** Ownership checks (you can only command your own units and buildings), no friendly fire, resource and supply checks, coordinates clamped to the world bounds (−50…50).
- **Lobbies.** Create a lobby (6-digit code), join by code, ready check, automatic match start when everyone is ready. Up to 2 players per lobby.
- **Thread-safe lobby and match registries.** Every client has its own network thread; lobby and match operations are atomic, so concurrent joins can never overfill a lobby.
- **Disconnect handling.** A player who leaves a lobby is removed from it. A disconnect during a match ends the match.
- **Economy.** Gold and lumber, resource nodes that run out, passive income, a supply limit raised by houses.

## Tech stack

- Java 21
- Spring Boot 4 (dependency injection and application lifecycle)
- Jackson (JSON parsing)
- Plain TCP sockets (`java.net.ServerSocket`) with newline-delimited JSON
- Maven (wrapper included, no local Maven needed)

## Architecture

```
 Unity client ──(cmd_* JSON lines over TCP)──▶ TcpServer ──▶ MessageRouter
      ▲                                                        │
      │                                    not in match ───────┤──▶ LobbyManager
      │                                    in match ───────────┘──▶ MatchSession.enqueueCommand()
      │                                                                    │
      │                                          every 50 ms: tick()       ▼
      │                                          1. apply queued commands
      │                                          2. move units, resolve combat
      │                                          3. production, gathering, income
      └──────────────(full "state" snapshot)──── 4. broadcast state to all players
```

- `TcpServer` accepts connections, gives each client a `playerId` and reads its messages on a separate thread.
- `MessageRouter` sends lobby messages to `LobbyManager` and `cmd_*` messages to the player's current `MatchSession`.
- `MatchSession` owns all match state (units, buildings, players, resource nodes) and is the only code that changes it.
- Invalid commands (wrong owner, missing entity, not enough resources) are ignored. Malformed or unexpected messages get an `error` reply.

## Protocol

One JSON object per line, UTF-8, over TCP on port **7777**.

**Server → client**

| `type` | When | Fields |
|---|---|---|
| `hello` | right after connecting | `playerId` |
| `lobby_created` | after `create_lobby` | `lobbyId` |
| `lobby_state` | any lobby change | `lobbyId`, `players[{id, ready}]` |
| `match_start` | everyone is ready | `matchId` |
| `state` | every tick during a match | `tick`, `units[]`, `buildings[]`, `players[]`, `resources[]` |
| `error` | invalid request | `reason` (`bad_json`, `unknown_type`, `join_failed`, `not_in_match`, …) |

**Client → server, lobby**

| `type` | Fields |
|---|---|
| `create_lobby` | — |
| `join_lobby` | `lobbyId` |
| `set_ready` | `ready` |
| `disconnect` | — |

**Client → server, in match**

| `type` | Fields |
|---|---|
| `cmd_move` | `unitId`, `x`, `y` |
| `cmd_attack` | `unitId`, `targetId` |
| `cmd_attack_building` | `unitId`, `targetId` |
| `cmd_stop` | `unitId` |
| `cmd_gather` | `unitId`, `resourceId` |
| `cmd_build` | `buildingType` (`barracks`, `archery`, `house`), `x`, `y` |
| `cmd_train_unit` | `buildingId`, `unitType` (`swordsman` in barracks, `archer` in archery) |
| `cmd_end_match` | — |

Example:

```json
{"type":"cmd_move","unitId":1,"x":10,"y":3}
```

## Game data

| Unit | HP | Range | Damage | Cooldown | Speed | Cost (gold / lumber) | Supply |
|---|---|---|---|---|---|---|---|
| Swordsman | 100 | 2 | 10 | 1.0 s | 3 | 100 / 0 | 2 |
| Archer | 70 | 5 | 7 | 1.2 s | 2.5 | 125 / 25 | 2 |
| Worker | 50 | 1 | 2 | 1.0 s | 3 | 50 / 0 | 1 |

| Building | Cost (gold / lumber) | Effect |
|---|---|---|
| Barracks | 200 / 50 | trains swordsmen |
| Archery | 150 / 100 | trains archers |
| House | 100 / 50 | +5 max supply |

Each player starts with 500 gold, 200 lumber and 10 supply.

## Getting started

**Requirements:** JDK 21

```bash
git clone https://github.com/eSquire-qq/rts-java-server.git
cd rts-java-server

# Linux / macOS
./mvnw spring-boot:run

# Windows
mvnw.cmd spring-boot:run
```

The TCP server listens on port `7777` (set in `RtsServerApplication`).

To build a runnable jar:

```bash
./mvnw clean package
java -jar target/rtsserver-0.0.1-SNAPSHOT.jar
```

## Tests

```bash
./mvnw test
```

- `LobbyManagerTest` – lobby flow (create, join, full lobby, ready check, match start, disconnects) and concurrency: 500 players creating lobbies at once, 20 players racing to join one 2-player lobby.
- `MatchSessionTest` – runs a real match loop and checks the `state` messages: valid JSON, unit movement, ownership checks, world bounds, building and supply.

For a quick manual test without the Unity client, connect with any TCP tool and type JSON lines:

```bash
nc localhost 7777
{"type":"create_lobby"}
{"type":"set_ready","ready":true}
```

## Project structure

```
src/main/java/com/artem/rtsserver/
  RtsServerApplication.java   – Spring Boot entry point, starts the TCP server
  net/server/                 – TcpServer, ClientConnection (sockets, one thread per client)
  net/router/                 – MessageRouter (sends messages to lobby or match)
  lobby/                      – Lobby, LobbyPlayer, LobbyManager (create / join / ready / start)
  match/                      – MatchManager, MatchSession (tick loop and simulation),
                                UnitState, BuildingState, PlayerState, ResourceNode, UnitStats
```

## Status

Work in progress / prototype. Planned:

- end-to-end tests over a real TCP connection
- structured logging (SLF4J) instead of `System.out`
- JSON serialization through Jackson instead of manual string building
- delta state updates instead of full snapshots every tick

## Author

Artem Teslia – [GitHub](https://github.com/eSquire-qq)
