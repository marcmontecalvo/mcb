# Several bots as a team

How bots on one team fight together, who may steer them, and what the live matches showed. How a single bot
fights is in [COMBAT.md](COMBAT.md); how matches are started is in [ARENA_RUNTIME.md](ARENA_RUNTIME.md). The
Python version of all this and its experiments of November 28 and 29 are in git history
(`git show 3ecb4497:docs/TEAM_COORDINATION.md`; "section 9" and "section 10" in [DECISIONS.md](DECISIONS.md)
mean that version).

## Three layers

| Layer | Where | What it does |
|---|---|---|
| The squad's own rules | `Squad` in `mcb-core/combat`, asked by `AttackJob` | Every bot reads the same match status and gets the same answer: whom the team calls, who helps a dying mate, what each role goes for, whom the medic heals. The rules are in [COMBAT.md](COMBAT.md#fighting-as-a-team) |
| Orders | `Directive` in the team book, given by the `tactic` intent, HTTP or MCP | `focus`, `protect`, `regroup`, `split`, `kite`, `hold`, `flank`, `auto`. An order lasts 25 s unless told otherwise and, except `kite`, switches the squad's rules off for that bot |
| The captain | [`companion_coordinator.py`](../src/mclab/companion_coordinator.py), prompt [`team-coordinator-v3.md`](../prompts/team-coordinator-v3.md) | A language model that answers people on the team and may change the strategy. It never names targets on a timer. It has no model to talk to at present ([#126](https://github.com/marcmontecalvo/mcb/issues/126)), and bots fight without it |

The team book (`TeamBook`) holds each team's members, roles, strategy, plan, chat, claims and whether it plays
solo. It lives in the mod, one per server, in memory. The mod fills it when a match starts and clears it after.
Python reads it through `GET /teams` ([`team_view.py`](../src/mclab/team_view.py)).

## Rules that hold

- Teams never see each other's plan, orders, claims or chat.
- The captain steers only bots whose chat mode is `talker`.
- A bot's message never carries an owner's authority.
- A call weighs a foe; it never overrides an enemy in the bot's face.
- Looking again must not end a fight. A bot asks every half second, while it fights, whether a mate needs it, and
  breaks off only then. The Python squad ended its fight every three seconds to look and lost a fifth of its damage.
- `--solo TEAM` is the control for a comparison: that team skips the squad's rules and the captain.

## Roles

`scripts/arena-hunt.py --role NAME=ROLE --role-kits raid` dresses a bot for a role: `vanguard`, `striker` or
`medic`. Role kits are in `arenas/kits/raid*.json`. Without roles the call, the help for a dying mate and the
spreading out still work; only the role preferences and the medic's heals need them.

## Live results, December 23, 2026

On hard, three bots in netherite, `raid-ladder` in the vault, the arms in turn on the same server. Every match ends
in defeat: the ladder climbs from 10 to 100 mobs, so waves and kills are the score.

| Third bot | Arm | Waves cleared | Mobs killed | Seconds |
|---|---|---|---|---|
| Striker | team | 4, 5, 4 | 105, 159, 107 | 152, 201, 192 |
| Striker | each on its own | 5, 6, 4 | 176, 217, 137 | 235, 264, 219 |
| Medic | team | 5, 6, 5 | 188, 209, 243 | 256, 326, 386 |
| Medic | same kits, each on its own | 5, 4, 5 | 175, 146, 168 | 232, 298, 229 |

- **With a medic the team does better:** each of its three matches killed more than any of the three solo ones.
- **Without one it does not,** and may do worse. Three matches an arm cannot settle a difference of one wave.
- Team arms in both rows ran different builds: the medic's heals were added between them.

**Two against two** (`crossroads`, fighter kits, sides swapped): the team beat two bots on their own 14 times in 24.
That is no proven edge. With all four playing as teams, red and green won five each. No fight got stuck; they last
14 to 25 seconds.

**Two bots against `vault-raid`** (a vanguard and a medic, hard): won 3 of 3, all six waves, 56 to 59 mobs, in 181 to
187 seconds. Neither bot died.

Records: `results/companion/arena/`, labels `v1-*`, `v2-*`, `p1*`, `p2-*` and `e2-pair`. They are on the machine that ran
them, not in git.

## Open

- Whether calling one enemy helps in two against two needs far more than 24 fights.
- A person and a bot on each side has not been played.
- `stack` and `kite` only weigh foes; bots are not held near their leader.
