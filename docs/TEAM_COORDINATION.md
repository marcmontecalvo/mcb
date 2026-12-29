# Several bots as a team

How bots on one team fight together, who may steer them, and what the live matches showed. How a single bot
fights is in [COMBAT.md](COMBAT.md); how matches are started is in [ARENA_RUNTIME.md](ARENA_RUNTIME.md). The
Python version of all this and its experiments of November 28 and 29 are in git history
(`git show 3ecb4497:docs/TEAM_COORDINATION.md`; "section 9" and "section 10" in [DECISIONS.md](DECISIONS.md)
mean that version).

## Nobody is in charge

There is no bot, model or process that tells the others what to do. Every bot of a team decides for itself, in the mod, from
the same facts, so they fit together without a word.

| Layer | Where | What it does |
|---|---|---|
| The squad's own rules | `Squad` in `mcb-core/combat`, asked by `AttackJob` | Every bot reads the same match status and gets the same answer: whom the team calls, who helps a dying mate, what each role goes for, whom the medic heals. The rules are in [COMBAT.md](COMBAT.md#fighting-as-a-team) |
| The pack | `Pack` in `mcb-core/combat`, asked by `AttackJob` and the fight | Bots after the same player each take a side of their own, so the player is surrounded instead of followed |
| Orders | `Directive` in the team book, given by the `tactic` intent, HTTP or MCP | `focus`, `protect`, `regroup`, `split`, `kite`, `hold`, `flank`, `auto`. An order lasts 25 s unless told otherwise, ends when a match starts or ends and, except `kite`, switches the squad's rules off for that bot |
| Calls in chat | `TeamWord` in `mcb-core/chat`, heard by `ChatDesk` | Anyone on a team can call out to it, see below |

The team book (`TeamBook`) holds each team's members, roles, strategy, plan, chat, claims and whether it plays
solo. It lives in the mod, one per server, in memory. The mod fills it when a match starts and clears it after.
Python reads it through `GET /teams`.

## Rules that hold

- Teams never see each other's plan, orders, claims or chat.
- A call in chat steers only bots of the caller's team whose chat mode is `talker`.
- A bot's message never carries an owner's authority.
- A call weighs a foe; it never overrides an enemy in the bot's face.
- Looking again must not end a fight. A bot asks every half second, while it fights, whether a mate needs it, and
  breaks off only then. The Python squad ended its fight every three seconds to look and lost a fifth of its damage.
- `--solo TEAM` is the control for a comparison: that team skips the squad's rules and the pack.

## Hunting a player as a pack

- **Sides.** The bots that hunt one player spread evenly round them. Each works out all the sides by itself, from who hunts
  whom, and takes the one that is its own. The nearest goes straight in; the others bend their way out and come from the
  flanks and the front.
- **From far off.** More than 16 blocks away each walks to ground on its own side first, so they do not arrive in one line.
- **Shooting.** A runner is shot only by the farthest third of the pack, three at most. The rest keep closing.
- **Leaping.** A bot chasing a player runs and jumps, as players do.

## Calls in chat

A whole line that is one of these is an order for every `talker` bot on the speaker's team at once, without a model. One of
them answers.

| Say | Means |
|---|---|
| `focus Bob`, `kill Bob`, `everyone get Bob` | `focus` |
| `on me`, `regroup`, `follow me` | `regroup` round the speaker |
| `help me`, `protect me` | `protect` the speaker |
| `hold here`, `hold` | `hold`, each where it stands |
| `spread out`, `split up` | `split` |
| `keep your distance`, `kite` | `kite` |
| `do your thing`, `carry on` | `auto` |

The order holds until the next call or the end of the match. A line with a bot's name goes to that bot's model as always.

## Roles

`scripts/arena-hunt.py --role NAME=ROLE --role-kits raid` dresses a bot for a role: `vanguard`, `striker` or
`medic`. Role kits are in `arenas/kits/raid*.json`. Without roles the call, the help for a dying mate and the
spreading out still work; only the role preferences and the medic's heals need them.

## The full raid, December 29, 2026

On hard, Minecraft 26.4.1. `raid-ladder` is twelve waves of 10 to 100 raiders, each wave in the vault at once.

| Bots and gear | Raid | Won | Waves cleared | Seconds |
|---|---|---|---|---|
| Five, `raid-stocked` | `raid-ladder` | 4 of 4 | 12 each time | 624, 590, 529, 555 |
| Four, `raid-stocked` | `raid-ladder` | 4 of 4 | 12 each time | 595, 654, 630, 618 |
| Three, `raid-stocked` | `raid-ladder` | 0 of 3 | 10, 11, 11 | 687, 815, 796 |
| Four, `raid-diamond` (no medic) | `raid-ladder` | 0 of 2 | 4, 4 | 243, 164 |
| Three, `raid` | `raid-gauntlet` (ten waves of 7 to 15) | 3 of 3 | 10, 10, 10 | 407, 385, 383 |
| Two, `raid` (vanguard, medic) | `vault-raid` (six waves of 3 to 13) | 3 of 3 | 6, 6, 6 | 199, 177, 172 |
| Three, `raid-iron` | `vault-raid` | 0 of 8 | 3.6 on average, 3.8 with the code before | 54 to 197 |
| Two, `raid-iron` | `vault-raid` | 0 of 6 | 2.5 on average, 2.3 with the code before | 36 to 99 |

`raid-stocked` is `raid` (netherite, Protection IV, Sharpness V) with 64 golden apples each instead of 6. Four bots are two
vanguards, a striker and a medic; the fifth is a striker. One bot died in the eight wins (one of five, in the last wave), but totems of undying from the evokers
saved them again and again: the lowest health was under 0.4 in all eight.

Three bots with `raid` cleared 6 waves of the ladder at the start of that day. What each step brought, three bots each time:

| Step | Waves cleared |
|---|---|
| Main as it was | 6, 6 |
| Sweeping hits at a crowd | 6, 6, 6 |
| Evokers before their vexes, no shield for a scratch | 5, 7, 6 |
| Totems held when low, and fetched between waves | 9, 10 (the third was cut off by a server restart, past 10) |
| `raid-stocked`, and apples eaten ahead of a crowd and in a lull | 10, 10, 10 |
| The bow kept on the evoker past its vexes | 10, 11, 11 |
| Apples under a totem's regeneration, a vex's pace as measured | 10, 11, 11 |

The last two steps do not show in the waves of three bots; the wave of 100 stops them either way. Three tries a row cannot
settle a difference of one wave.

Waves are counted from each record's `wave_times`: until `MatchRun.fromJobs` was fixed that day, `waves_cleared` was what the bot listed
first had seen, too few when it died early. The rows of December 23 may be a wave or more short for the same reason.

Records: `results/companion/arena/`, labels `base-ladder3`, `c1` to `c8`, `d1-*`, `d2-pair`, `e-*`, `f-four` and `f-five`, on the machine that ran them.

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
