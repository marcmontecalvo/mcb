# chat API (`com.vulpine.mcb.core.chat`, project `:chat`)

The companions' in-game chat: who a line is for, stop words, the model's turns and what a bot says. No Minecraft types, no
threads, no clock of its own: the host ticks it and answers its calls. Uses Gson, which the server has.

## Creating (host side)
```java
ChatDesk desk = new ChatDesk(world, model, clock);  // World: what the desk needs of the game; ChatModel: one request to a model
desk.setup(json);                                   // who chats and how (`ChatSetup`); again whenever it changes
ChatDesk.Heard heard = desk.route(speaker, text);   // what the line means; changes nothing
desk.hear(heard);                                   // acts on it: stops at once, answers on later ticks
desk.tick();                                        // once a server tick
```

| Call | When |
|---|---|
| `said(name, text, to)`, `teamSaid(team, name, text)` | A bot spoke, by whatever way: the others heard it |
| `toolDone(callId, result)` | The answer to a `chat_tool` event |
| `news(bot, type, job)` | A job given in chat ended or waits (`JobNews` words it) |
| `close()` | Gives up every answer under way |

## Rules
- A line that is only a stop word stops the bots it names (else the engaged ones, else all) inside `hear`, in the tick it arrives. The orders
  those bots were still thinking about are dropped (`chat_turn` with `dropped`), or they would start again after it.
- A whole line that is a call to the speaker's team (`TeamWord`: "focus Bob", "on me", "hold here") goes to `World.order` for every
  talker bot of that side inside `hear`, with no model; one of them answers (`chat_turn` with `fast_path: "call"`).
- A bot has one turn at a time. Bots called together answer one after another, each hearing the one before; one that takes over
  8 s no longer holds up the next.
- A tool that is not answered in 15 s has failed, and the model is told so. A turn has at most `rounds` rounds of tools.
- A speaker who may not command gets the `untrusted` tools only. The host checks again when it runs one.
- Past exchanges go back to the model whole: the question, the tools it called, their results and the reply.
- `ChatModel.ask` returns at once with a future; a failure is a `ModelError` whose text holds neither the answer nor the key.
