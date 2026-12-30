# Companion and chat

This page describes how a companion bot is run, told what to do, talked to, and kept alive on the play server. The Java job and guard contracts are in [`mcb-core/companion/API.md`](../mcb-core/companion/API.md), the bridge ops in [BODY_ACTION_OPS.md](BODY_ACTION_OPS.md), the list of what a companion can do in [COMPANION_ABILITIES.md](COMPANION_ABILITIES.md), and team play in [TEAM_COORDINATION.md](TEAM_COORDINATION.md).

## Principles

- **A model picks tasks, never motor actions.** Its latency never sits in the movement loop.
- **One validated path.** The MCP server, the in-game chat, the `/mcb` command and the HTTP API all order at one desk in the mod, `OrderDesk.call(actor, bot, intent, args, key)` ([mcb-core/orders](../mcb-core/orders/API.md)). It decides who may, checks the arguments, starts the job and keeps its record.
- **`stop` is code.** Stop words are recognized before any model is asked, and a stop never waits behind other work.
- **Jobs run in the mod.** The mod's `JobQueue` runs, queues, replaces and stops jobs. Python passes orders on and hears what comes of them.
- **Abilities and self-defence are always on.** Settings tune them. They are not an off switch.

## Parts

| Part | Where | Does |
|---|---|---|
| Play server | `config/instances/play.json`, files in `runtime/instances/play/` | A normal world with `mcb-body` only. Game port 25565 (open to the LAN, online mode), bridge 8775, supervisor 8776, companion host 8777 |
| Orders | `mcb-core/orders`, `ServerOrders` and `McbCommand` (mod) | Who may order what, `/mcb`, every order as a job, the job records and the answers |
| Companion host | `companion_host.py` | One process for the fleet. Holds each bot's session, the event log and the control API |
| Session | `companion_session.py` | Spawns the body and hears what the mod says of it |
| Keeper and guard | `CompanionKeeper` (mod), `GuardLayer` and `Defender` (companion unit) | Death, respawn and self-defence |
| Chat | `mcb-core/chat`, `ServerChat` and `HttpChatModel` (mod) | Answers players in chat with a model |
| Chat link | `companion_chat.py` | Tells the mod who chats and how, writes the chat log |
| Ingress | `companion_ingress.py` | Puts what players say, and who joins and leaves, on the event stream |
| MCP server | `mcb_mcp.py` | Lets an outside agent drive the bots |

Start it from the repo root:

```powershell
uv run --env-file .env --locked mcplay server start
```

The supervisor starts the companion host and restarts it if it dies. The Minecraft server and the host inherit any model key (`key_env` in `config/backends.json`) from that environment. The current models need none. When the model can't be reached a bot says it can't think, while `/mcb`, the orders said all day, jobs, MCP and stop still work.

The mod keeps a companion's position, its guard settings and the order it goes on with in `mcb-companions.json` in the world. Its `home` and `death` are in `mcb-places.json`, under its name, so they are the same after a restart. A spawn uses the kept position, then the configured spawn point, then the world spawn. The mod respawns a dead companion itself (`body_respawned`). If that fails it reports `companion_respawn_failed` and the host opens a new session.

A build goes on after a restart ([BUILDING.md](BUILDING.md#after-a-restart)). When the server stops, the host ends every job but a build, a follow and a guard, which the mod keeps. When the bot is back the build goes on under the same job id. Removing or restarting a single bot ends all it does.

**Orders that stand.** `follow` and `guard` (and so "stay here") hold until somebody says otherwise. A bot that died goes back to where it last saw its player, or to its post, also when that is in the Nether. After a restart it waits where it is until its player comes within 64 blocks. It is a new job with the same order; the old one reads `cancelled`, "interrupted; I go on with it when I am back". A stop or another order ends it for good. What else a bot was doing when it died ends as `died`.

## Intents

| Kind | Intents |
|---|---|
| Instant | `status`, `job_status`, `list_places`, `remember_place`, `forget_place`, `say`, `team_say`, `team_status`, `tactic`, `defense`, `log_level`, `stop`, `resume` |
| Jobs | `goto`, `follow`, `guard`, `gather`, `give`, `store`, `build`, `help`, `device`, `attack` |

`guard` keeps the bot beside a player, a named place or a position. It goes for hostile mobs that come near its post, then returns to it; `follow` fights only what threatens the bot itself. Neither ends by itself. `guard` with `here: true` is "stay here".

**Handing things over.** `give` walks to a player and throws them what the bot carries: so many of an item, or all of it without a count. `gather` with `bring: true` ("fetch me") gets it first. What it has less of it gives all the same; with none it says so. From a step below it throws over the edge.

**Putting things away.** `store` brings the materials a bot carries to the chests at the base. It keeps tools, weapons, armor, food, torches, arrows, buckets, a bed and whatever has a name or enchantment of its own.

**Back to work.** `resume` takes up what the last stop ended, in its order. A walk, a follow, a guard or a hand-over in between does not make a bot forget the work it was called away from. A build goes on where it was begun. This is not kept over a server restart.

**Places.** `remember_place` without a position is where the player who says it stands.

**Several bots on one build.** `build` takes `helpers` (names, or `["all"]`), and `help` sends a bot to a build that is under way. Both take a `part`: `north`, `south`, `east`, `west`, `upstairs`, `downstairs` or `roof`. It is a wish: the bot does what is ready of it first and helps elsewhere until then. Each bot has a record of its own. When the bot that was told to build is stopped, the others go on and one of them says when the build is finished. The parts are not kept over a server restart; the build is.

**Your chests.** A bot takes materials only from chests it has opened before. Say that they are in the chests here (`chests: true`) and the build uses the chests, barrels and shulker boxes within 16 blocks of you. With none there the order is refused. When something runs out, the bots also look within 16 blocks of the building site, so chests moved or added while they build are found. When you close a chest there, they know at once what is in it, without opening it themselves. Chests that belong to the building itself are left alone.

**Into the base.** `gather` with `store: true` (`/mcb gather <item> <count> store`) brings the haul to the chests at the base instead of keeping it: the place named `base`, else the bot's `home`. When they are full it makes another beside them ([GATHERING.md](GATHERING.md#the-chests-at-the-base)). `remember_place base` names the base. Without either place the order is refused.

**Between dimensions.** `goto` takes a `dimension` (`overworld` or `nether`), alone or with a position in it, and a place remembered in the other
dimension is found from either. `follow` and `guard` go through a portal after their player. The bot uses portals it sees or has used, and remembers
where each leads; with none in reach it builds one, if it carries what that takes.

**Building portals.** `portal` builds and lights one: 10 obsidian, a plain block for a corner and a flint and steel each. Without a place it goes up
beside the bot. `to_x`, `to_y`, `to_z` say where it is to lead, and the bot sees to it that it does and that the way back leads here: a place in the
other dimension takes a portal at both ends, the top of a tower in the same one takes four (one at each end, two in the Nether, a few steps apart).
Two places of the Overworld have to be 23 blocks apart on the level, or as far apart in height, to be told apart. What cannot be linked is refused
before anything is built, with where the portal would have to be. A portal the game made on the way is broken when it is in the way; one that
stood there before is not touched. How: [NAVIGATION.md](NAVIGATION.md#nether-portals).

A job takes `when`. `now` replaces the running and queued jobs, and `next` queues behind them. `stop` ends the job, drops the queue and releases the body, but keeps the session.

Every call carries an actor, which says where it came from: `mcp`, `api`, `chat`, `command` or `bot`. Chat and command speakers are checked against the owner and allowlist in `config/companion.json`; an edit counts at once. Anyone else gets only `status` and `list_places`, and `/mcb stop`, which is open to every player. Naming a player as an attack target needs the owner or someone on the allowlist.

A bot whose host died stays in the world and takes `/mcb` and chat orders. The supervisor starts the host again, and it takes up what the bot is at.

| `/mcb` | Does |
|---|---|
| `help`, or nothing | Lists the commands |
| `come` | Walks to you |
| `follow [player]` | Follows you, or them |
| `stay` | Stays where it stands and guards the spot |
| `guard [player\|place]` | Guards you, them, or the place |
| `goto <x y z\|place\|player>`, `home` | Walks there |
| `places`, `remember <name>`, `forget <name>` | The named places; `remember` names where you stand |
| `give <item> [count]` | Hands you what it carries |
| `fetch <item> [count]` | Gets it and brings it to you |
| `gather <item> <count> [store]` | Gets it and keeps it, or puts it in the chests at the base |
| `store`, `inventory` | Puts its materials away; says what it carries |
| `stop [name\|all]`, `resume` | Ends all a bot does (without a name the only one); takes it up again |
| `status` | What it is doing or why it is stuck, its health and food |
| `build <name>`, `device <name> <action>` | The job of that name |
| `join <bot\|all> [part]` | Sends a bot to the build that is under way, or gives it another part of it |
| `attack <player\|mob\|hostile\|arena> [weapon]` | Fights: a word that is somebody online means them |
| `defense [floor <hearts>\|radius <blocks>]` | Shows or changes the guard's settings |
| `ask <text>` | Says it to the bot without naming it |

They go to the first bot. `/mcb bot <name|all> <order>` gives the same order to another one or to every one, such as `/mcb bot Moss follow`.

## Control API

The host listens on the companion port. The port, token and pid are in the runtime file `companion-host.json`, and every request needs the bearer token.

| Request | Does |
|---|---|
| `POST /call {intent, args?, key?, source?, bot?}` | Runs an intent. A repeated `key` does not start the job twice |
| `GET /jobs/<id>?wait=` | Reads a job, waiting up to 60 seconds for it to end |
| `GET /events?after=&wait=` | Reads chat, job, defence and session events |
| `GET /health` | Host state |
| `GET /bots`, `POST /bots`, `DELETE /bots/<id>`, `POST /bots/<id>/restart` | Manages the fleet |
| `POST /trial` | Runs an operator's combat trial. It is not an MCP tool |
| `POST /shutdown` | Ends the host |

`bot` picks one bot. Only `stop` accepts `"all"`.

## MCP

`mclab.mcb_mcp` is a stdio server that offers the intents plus `wait_job`, `wait_events`, `read_chat`, `set_chat_mode`, `list_bots`, `add_bot`, `remove_bot` and `set_teams`. It drives the whole fleet by default. `--bot <id>` (or `MCB_BOT`) pins it to one bot. With `--claim-chat`, or `set_chat_mode` set to `external`, the outside agent answers that bot's chat and the built-in talker stays quiet. Configurations are in `.mcp.json` and `.mcp.json.example`, and the usage rules are in the `mcb-companion` skill.

## Chat

The mod does the chatting ([mcb-core/chat/API.md](../mcb-core/chat/API.md)). A bot answers a line that names it (or `@name`), the player it is in conversation with, and `/mcb ask`. A line that is only a stop word (`stop`, `halt`, `cancel`, `wait`, `freeze`, `enough`) is handled in code, in the tick it arrives, with no model and no Python. It also drops what the bot was still thinking about.

**The orders said all day** need no model either (`PlainOrder`): "come here", "follow me", "stay here", "guard me", "go home", "go to the base", "carry on", "put your stuff away", and the questions "what are you doing?", "why are you stuck?" and "what do you have?", with or without a please. They count when the line says nothing else, so they work at once, and also while the model is down. "Why are you stuck?" is answered from the job's own state.

A bot that follows says so when it has lost sight of its player.

Any other line goes to the model with the intents as tools. The backend is the bot's `roles.talker` in `bots/<id>/bot.json`, looked up in `config/backends.json`, and any OpenAI-compatible server with tool calling works. The bot's character is `bots/<id>/SOUL.md` and the shared prompt is `prompts/companion-talker-v1.md`. The model is called on a background thread with a deadline, never on the server tick. A tool call runs with the speaker's permissions, so the model cannot do more than the person asking. A reply is at most two lines, and a job started from chat gets a one-line message when it ends.

Of a build ordered in chat the bots say more: each which part it takes, once a stage; the one that was told to build, when the ground is ready, when a quarter, a half and three quarters stand (from 200 blocks on), what it waits for, and the end. A bot that is asked for a part that cannot be built yet says what it does until then, and speaks up when it gets there.

The companion host sends the mod this setup, and sends it again when any of it changes or the server restarts. Until it has, no bot chats. After that the host may be down: the bots that are in go on chatting and taking orders. The wire is in [BRIDGE_PROTOCOL.md](BRIDGE_PROTOCOL.md#the-bots-chat-post-chat-dec-23-2026). Every turn is logged in `results/companion-talker/<date>.jsonl` (the other bots': `results/companion-host/<id>/companion-talker/`).

## Self-defence

`GuardLayer` looks at every body each tick, before the jobs. When a body has something to fear it posts a `defend` stop on the body's agenda. The stop takes the body from its job, or from any other stop, defends it one step at a time, and ends when the way is clear or the operator says stop; the job then has its body back. Eating, sleeping and chores are stops of the same kind, which danger interrupts. A body in the air lands first. An arena attack fights for itself and is left alone.

A threat is a hostile mob in sight, within the threat radius and within 6 blocks of the body's height. Archers count from 16 blocks, and a mob that fights hand to hand or with a bow and was near in a fight in the last 30 seconds from 22. `Guard.decide` then picks the first line that fits:

0. **A creeper within 4 blocks:** it is the target before anything else, hit and backed off from. Nobody digs in beside one.
1. **Health at or below the floor:** go to an ally, else go home, else burrow (at night, or when health can come back), else escape. It never fights here.
2. **A mob that is never engaged is near**, such as a warden or a boss: escape.
3. **A held weapon suits a threat:** fight it, staying within 6 blocks of an ally if one is near.
4. **A weapon is stored at the base:** fetch it.
5. **No weapon for it:** go to an ally, else go home. With neither, by day walk away, or escape at a sprint if the mob is pressing. By night burrow, else escape.
6. **Hurt at night with nothing near:** heal in a hole before going on.

**Cornered.** What got the bot no farther from a mob is not tried again unchanged:

- A walk that failed becomes a sprint. After a sprint that gained less than 2 blocks, the bot fights with the weapon, pickaxe, shovel or bare hands it has. At the health floor it digs in if it can, and else makes a last stand.
- A mob it got away from twice and met again each time its job went on is in the way, and is fought too, unless the bot is hurt.
- If the fight finds no way to the mob either, or the mob is one that is never engaged, the bot leaves it be and goes on with its job.

This is remembered for 30 seconds (a getaway for 60). It is forgotten sooner when the bot stands 4 blocks away or gets hurt.

People and armed bots count as allies. A bot with nothing to fight with, or at its own health floor, does not. Nobody digs in within sight of an archer: it gets out of sight first.

With nothing near, an idle body and one that walks, follows or guards eats what it carries: when hungry, and when hurt with a food bar too low to heal. Building and gathering feed their own bodies.

An escape glides off on wind charges or throws an ender pearl when the body holds what it needs and that gains ground. Otherwise it sprints. Before each step the body puts on armor it carries, and eats, drinks or throws a potion if the moment calls for it. A burrow is left when health is 4 above the floor, or cannot return, and the bot is armed or it is day.

| Setting (`defense` intent) | Default | Range |
|---|---|---|
| `floor_hearts` | 3 | 0.5 to 9.5 |
| `threat_radius` | 12 | 2 to 32 |
| `ally_radius` | 32 | 0 to 64 |
| `base_radius` | 64 | 0 to 256 |

The base is the place named `base`, saved with `remember_place`. Each defence writes `defense`, `defense_step` and `defense_end` events with the reason in words.

## Chores

A bot with no job looks after the farms near it that bots built: it empties a chest that is filling up, and when a mob or an order cuts that short it takes the harvest where it belongs afterwards. [REDSTONE.md](REDSTONE.md#running-one) has the rules.

## Nights

An idle bot goes to bed at night. One with a job does so only when a person in its world sleeps too, so the night can be skipped. It takes the nearest free bed, else puts down one it carries (a real bed before a straw one) and packs it up in the morning. It does not lie down with a monster near the bed, or outside the overworld. A threat gets it up: it fights, then walks back for the bed it left. `stop` gets it up for the rest of the night. The status reads `sleeping`, and `sleep` and `sleep_end` events give the reason.
