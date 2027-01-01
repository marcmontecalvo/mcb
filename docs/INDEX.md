# Documentation index

New here? Read the [README](../README.md), then [STATUS.md](STATUS.md).

## Where things stand

| Document | What it holds |
|---|---|
| [STATUS.md](STATUS.md) | What works, and whether it was proven live or only offline |
| [ROADMAP.md](ROADMAP.md) | What is next, with the GitHub issues |
| [DECISION_MATRIX.md](DECISION_MATRIX.md) | Settled and open choices, one line each |
| [DECISIONS.md](DECISIONS.md) | Why each choice was made |
| [IMPLEMENTED.md](IMPLEMENTED.md) | Dated record of finished work, with runs and limits |
| [RUN_EVIDENCE.md](RUN_EVIDENCE.md) | Runs cited by removed documents. Listing a run here keeps it from being pruned |
| [BEST_RUNS.md](BEST_RUNS.md) | The fastest finished run of each kind, kept with full logs to compare new runs with |

## Architecture

| Document | What it holds |
|---|---|
| [ARCHITECTURE.md](ARCHITECTURE.md) | What Java and Python each do, the Java units, and the rules between them |
| [migration/README.md](migration/README.md) | Records of the Java port |
| [migration/PLAN_2026-12-19.md](migration/PLAN_2026-12-19.md) | Where the port resumes |
| [migration/FIX_PARITY_MATRIX_2026-12-07.md](migration/FIX_PARITY_MATRIX_2026-12-07.md) | How the old Python handled each fault, against Java |
| [BRIDGE_PROTOCOL.md](BRIDGE_PROTOCOL.md) | Messages between the mod and the lab |
| [BODY_ACTION_OPS.md](BODY_ACTION_OPS.md) | The body's actions, their inputs and limits |
| [KNOWLEDGE_PACK_FORMAT.md](KNOWLEDGE_PACK_FORMAT.md) | Knowledge pack and schematic format |

Each Java unit describes its own interface in `mcb-core/<unit>/API.md`.

## Building and gathering

| Document | What it holds |
|---|---|
| [REDSTONE.md](REDSTONE.md) | Redstone devices: the drawings, how each is proven to work, how to add one |
| [BUILDING.md](BUILDING.md) | How a schematic becomes blocks: phases, crew, materials, endings |
| [CREATIVE_BUILDING.md](CREATIVE_BUILDING.md) | The creative body's own builder: how it flies, places and gets at closed-in cells |
| [GATHERING.md](GATHERING.md) | How a team collects items: the shared work pool, deposits, the owner's rules |
| [SCAFFOLDING.md](SCAFFOLDING.md) | How bodies scaffold and clean up |
| [BUILD_DEBUGGING.md](BUILD_DEBUGGING.md) | Finding out why a build went wrong |
| [CREW_MEMORY.md](CREW_MEMORY.md) | What a crew remembers and shares |
| [design/BODY_AGENDA_2026-12-18.md](design/BODY_AGENDA_2026-12-18.md) | How a body picks its next job |

## Navigation and movement

| Document | What it holds |
|---|---|
| [NAVIGATION.md](NAVIGATION.md) | How a walk is planned and followed, its limits, and the decisions behind it |
| [MOVEMENT_RULES.md](MOVEMENT_RULES.md) | Movement physics the simulator follows |
| [MOVEMENT_MEASUREMENTS.md](MOVEMENT_MEASUREMENTS.md), [MOVEMENT_RECORDINGS.md](MOVEMENT_RECORDINGS.md) | Measured on a live server, and the recordings that check the simulator |
| [BARITONE_WEIGHTS_AND_MOVES_2026-10-30.md](BARITONE_WEIGHTS_AND_MOVES_2026-10-30.md) | Baritone's costs and moves, for comparison |
| [RISK_AND_DAMAGE.md](RISK_AND_DAMAGE.md) | How danger enters route cost |

## Combat and arena

| Document | What it holds |
|---|---|
| [COMBAT.md](COMBAT.md) | How a bot fights: styles, weapons, shields, potions, escaping, trials |
| [MINECRAFT_26.4.md](MINECRAFT_26.4.md) | What 26.4 changed for the bots, and the pinned versions |
| [COMBAT_MECHANICS_26.3.md](COMBAT_MECHANICS_26.3.md) | Damage, enchantments and weapons in this version |
| [MOB_MOVEMENT_26.3.md](MOB_MOVEMENT_26.3.md) | How each mob moves and attacks |
| [design/COMBAT_ABILITIES_2026-12-18.md](design/COMBAT_ABILITIES_2026-12-18.md) | Combat abilities and chained moves |
| [design/MOB_LADDER_2026-12-18.md](design/MOB_LADDER_2026-12-18.md) | Training from basic mobs to bosses |
| [ARENAS.md](ARENAS.md), [ARENA_RUNTIME.md](ARENA_RUNTIME.md) | Arena files, and running matches |
| [LOBBY_MENU.md](LOBBY_MENU.md) | The in-game lobby |
| [migration/ARENA_PORT_2026-12-20.md](migration/ARENA_PORT_2026-12-20.md) | The arena's move into the mod |

## Companion and chat

| Document | What it holds |
|---|---|
| [COMPANION.md](COMPANION.md) | The companion host, orders, chat and self-defence |
| [COMPANION_ABILITIES.md](COMPANION_ABILITIES.md) | What a companion can do |
| [TEAM_COORDINATION.md](TEAM_COORDINATION.md) | Several bots as a team |

## Lab

| Document | What it holds |
|---|---|
| [LAB_QUICKSTART.md](LAB_QUICKSTART.md) | Everyday use |
| [LAB_OPERATIONS.md](LAB_OPERATIONS.md) | Running, watching and qualifying |
| [LAB_UI.md](LAB_UI.md), [ui/README.md](../ui/README.md) | The lab page, and building it |
| [RUN_CONFIG.md](RUN_CONFIG.md) | Settings shared by all launches |
| [LOGGING_LEVELS.md](LOGGING_LEVELS.md) | What each log level keeps |
| [DATA_RETENTION.md](DATA_RETENTION.md) | What gets pruned and when |

## Specification

The [technical handoff](../Minecraft_AI_Technical_Handoff.md) in the repository root is the
original specification and must remain unchanged.
