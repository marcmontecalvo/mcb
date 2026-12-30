# orders API (`com.vulpine.mcb.core.orders`, project `:orders`)

What a companion can be told to do: who may order it, what the order means as a job, the job's record and the words for how it
goes. Players (`/mcb`), a bot's model (chat) and the companion host (API, MCP) all come in at the one `OrderDesk`. No Minecraft
types, no threads. Uses Gson, which the server has.

## Creating (host side)
```java
OrderDesk desk = new OrderDesk(world, drawings, authority, ids, clock, onError);
JsonObject reply = desk.call(actor, "MCBot", "goto", args, key); // {ok, result} or {ok, error}; never throws
desk.tick();                                                     // once a server tick, after the jobs
```

| Call | When |
|---|---|
| `call(who, bot, intent, args, key)` | Any order. The same `key` again gives the job already made for it |
| `stop(bot)` | Ends all it does and was going to, whoever asks: the caller has checked who may |
| `guard(bot, type, data)` | The guard took the body or gave it back: the bot says why, and its job's progress shows it |
| `gone(bot)` | It was taken out on purpose: what had not started ends |
| `new Commands(desk, world).run(who, sub, given)` | A `/mcb` command, answered in a line of chat |
| `Intents.tools(trusted)` | The intents as a model's tools; without `trusted`, those anybody may use |

| Port | Gives |
|---|---|
| `World` | The bots by name, their bodies, jobs, guard, places, teams and voice |
| `Drawings` | What can be built by name: the saved templates and the redstone devices |
| `Supplier<Authority>` | Who may command: `AuthorityFile` reads config/companion.json and sees an edit at once |

## The intents
`src/main/resources/mcb/intents.json` is the one list: name, description, input schema, whether it is a `job` and whether `anyone` may use it.
The mod checks against it, a bot's model gets it as its tools and the MCP server reads the same file. `Arguments` holds what a schema cannot
say (exactly one target, a count needs an item) and brings the values into one form.

## Rules
- **Who may.** `mcp` and `api` are the operator. A player goes by the owners and allowlist; with nobody listed every player may, and with a file
  that cannot be read none may. Everybody else gets the `anyone` intents, which only look. A bot orders nothing.
- **Hitting a player** takes the operator or somebody the file names, also when every player may command. A bot never attacks itself.
- **A planned boss fight** (`boss`) is taken from `api` alone.
- **`/mcb stop` is open to every player**; a stop word in chat, and the `stop` intent, are not.
- **A refused order changes nothing**: the bot goes on with what it was at.
- **Standing orders.** `follow` and `guard` are kept with the world (`World.keep`) from the moment they are given. When the body died or the
  server stopped, the desk gives the same order again once the bot is back and has nothing else to do. A stop, another order or the job's own
  end drops it.
- **`resume`** repeats what a stop or another order cut short, work before errands (`goto follow guard give`). In memory only.
- `gather` with `bring` is two orders: the gather, and a `give` behind it to whoever asks.
- `when: "now"` replaces the running job and the queue, `"next"` waits behind them. What comes while the body is dead waits for it.
- **Several bots, one build.** `help`, and `helpers` of a `build`, put a bot on a build that runs (`World.join`): the build stays one job, each
  bot has an order of its own (`Order.job` is the build's id). When the first one leaves, another becomes `lead` and tells the end. A bot that
  the build has not held for 20 looks is off it. `part` is passed on to the job and shows in `progress.part`.
- **`chests: true`** gives the build the chests within 16 blocks of the speaker (`World.chests`); nobody's chest is used without being told.
  The payload also says `chests_here`: the build may look round its site for more, and those inside the template are dropped instead of refused.
- **One record a job**, under the job's own id: `queued`, `running`, then `succeeded`, `failed` or `cancelled`. A job the game gave the bot (an
  arena match, a build it goes on with after a restart) gets a record too. The last 500 finished ones of each bot are kept, in memory.
- Every change of a record goes out as an `order` event; progress at most once a second unless the stage changes. What a player ordered is
  also told to the chat (`World.news`).
