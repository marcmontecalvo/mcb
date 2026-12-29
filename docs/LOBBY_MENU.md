# Arena lobby: game menu, signs and floating board

The arena server's lobby (`Designs.lobby`) is used by kids aged 12 to 16 on **stock Java Edition 26.4.1
clients**. Nothing may need a client mod and nobody should have to type a command. This doc is the
contract between the Python lobby (which owns every rule until arena slice 5) and the mod, which words
and draws every screen, sign and board from the lobby's state and passes clicks back.

## What players see

- **A game menu.** It uses the vanilla server-sent dialog screens (`net.minecraft.server.dialog`).
  Players open it in three ways:
  - right-click the **Game Menu compass**, which the mod keeps in hotbar slot 9 while they are in the lobby;
  - press **G** (Quick Actions), or click **Arena Menu** in the Esc screen
    (a static dialog in `#minecraft:quick_actions` and `#minecraft:pause_screen_additions`);
  - type `/mcb menu`.

  G is drawn by the client from the datapack with no server packet, so its contents can't be live.
  Instead of a single "Open the Game Menu" button it carries four shortcuts: **Game Menu**,
  **Ready / Not Ready** (answered on the action bar, no menu opens), **Join a Team** and **Pick My Kit**.
- **Physical stations** for the two things kids do most:
  - four **team booths** on the west wall (sign and stone button in front of team-coloured concrete);
  - one **READY** booth on the east wall;
  - a **help sign** on the south wall.

  The mod rewrites the sign text whenever the lobby's state changes it.
- **A floating board**: a vanilla text display above the spawn showing the map, mode, rules, who
  the game is waiting for, and the countdown.
- **The sidebar** (`LobbySidebar`): the map, rules, teams and who is ready, in plain words with no revision
  numbers, folded to 15 lines by the same `Fit` as the match board.

Every host-only control lives only in the host's menu. A non-host never sees one.

## Station layout

Coordinates are local to the lobby arena's minimum corner. The lobby is 25 × 12 × 25, the floor is at
y = 1, and players stand at y = 2. `LobbyStations` in `mcb-core/arena` is the one list: `Designs.lobby`
builds from it and `ArenaLobbyStations` reads it.

| id | sign (wall sign) | button | backing (in the wall) | facing | click payload |
|---|---|---|---|---|---|
| `join_red` | (2, 3, 7) | (2, 2, 7) | `red_concrete` x=1, y 2..4, z 6..8 | east | `{"action":"join","team":"red"}` |
| `join_blue` | (2, 3, 11) | (2, 2, 11) | `blue_concrete` x=1, y 2..4, z 10..12 | east | `{"action":"join","team":"blue"}` |
| `join_green` | (2, 3, 15) | (2, 2, 15) | `green_concrete` x=1, y 2..4, z 14..16 | east | `{"action":"join","team":"green"}` |
| `join_yellow` | (2, 3, 19) | (2, 2, 19) | `yellow_concrete` x=1, y 2..4, z 18..20 | east | `{"action":"join","team":"yellow"}` |
| `ready` | (22, 3, 12) | (22, 2, 12) | `lime_concrete` x=23, y 2..4, z 11..13 | west | `{"action":"ready_toggle"}` |
| `help` | (12, 3, 22) | none | none | north | opens the menu (handled by `ArenaLobby`) |

- Signs are `minecraft:dark_oak_wall_sign[facing=…]`. The mod writes their text with glowing text and waxes them, so the vanilla edit screen never opens.
- Buttons are `minecraft:stone_button[face=wall,facing=…]`.
- Right-clicking the sign or its button dispatches the payload (plus `"station": id`) through `McbCommand.dispatch(player, "lobby", …)`.
- A button click returns `PASS`, so the button visibly presses. A sign click returns `SUCCESS`.
- The floating text display sits at local (12.5, 5.5, 12.5), billboard `center`.

The design carries `Designs.LOBBY_VERSION`. When the built lobby's recorded version differs, the mod
clears it and builds it again at server start (see [ARENA_RUNTIME.md](ARENA_RUNTIME.md)).

## What a click does

The lobby lives in the mod (`core.arena.lobby.Lobby`; the op the dashboard and the companion host use is in
[ARENA_RUNTIME.md](ARENA_RUNTIME.md#the-lobby)). `ArenaLobby` passes a click, a sign, G's Ready shortcut or `/mcb lobby`
to `Lobby.act` and shows the answer in the same tick (`LobbyAnswer`):

- a **menu** action (the payload has `menu_screen`) opens the payload's `then` screen if it has one, else
  `menu_screen` again, with the result in green or the refusal in red as its first body line, for this one showing only;
- a **station** action (a sign, or G's Ready shortcut: `station` and no `menu_screen`) answers on the action bar and
  opens no menu, so no menu covers the countdown;
- an action that starts the countdown closes the actor's menu;
- a saved `settings` action drops the host's draft.

Each tick the mod compares the lobby's state with the last one it drew and works out what the change does (`LobbyEvents`).

| change | what players get |
|---|---|
| the phase becomes `recap` | the results screen opens for everyone taking part |
| the phase becomes `countdown` or `running` | every menu closes, so nothing covers the countdown |
| `running` ends | match gear goes (inventory, armour, crafting grid, cursor, effects), only the compass stays |
| a new revision while open drops someone's ready | the title "Ready up again" with the reason under it |

The strip happens once the player stands in the lobby and plays in no running match. A player still on the
way back is stripped by the lobby upkeep within 200 ticks; after that it lapses, so a player who wandered
off keeps their things.

## The menu model (`core.arena.lobby.Menu`)

A menu is drawn when it is shown, from the current state, the kit library and the host's draft, so it is
never stale. Nothing below goes over the wire; the limits are what fits a dialog on a stock client.
`Widgets` cuts every text and list to them, and `MenuContractTest` holds the recorded menus to them.

### Menu

- Screen ids match `[a-z0-9_]{1,32}`.
- A menu has a `home`, which must be one of its screens, and at most 48 screens.

### Screen

| field | limits | default | renders as |
|---|---|---|---|
| `title` | ≤ 64 | | dialog title |
| `body` | ≤ 12 lines, text ≤ 200 | `[]` | one `plain_message`, the notice and lines joined by newlines (the client draws each message as its own bordered, focusable box) |
| `inputs` | ≤ 8 | `[]` | dialog inputs |
| `buttons` | ≤ 24 | `[]` | `multi_action` buttons |
| `columns` | 1..3 | 2 | |
| `exit` | | "Close" button | bottom (exit) button; Esc does the same |

### Input

Every input has `key` (`[a-z_]{1,32}`, unique in the screen), `kind` and `label` (≤ 64).

| `kind` | further fields | dialog input |
|---|---|---|
| `dropdown` | `options`: 1..32 of `{id ≤ 48, label ≤ 64}`; `initial`: an option id | `single_option` |
| `toggle` | `initial`: bool | `boolean` |
| `text` | `initial`: str ≤ 32; `max_length`: 1..32 | `text` |
| `slider` | `min`, `max`, `step`, `initial`: ints (min < max, step ≥ 1) | `number_range` |

### Button

A button has `label` (≤ 40), `tooltip` (≤ 200, optional), `color` (optional chat colour, default white)
and `width` (40..300, optional). It also has **exactly one** of:

| field | what the mod does |
|---|---|
| `go: "<screen id>"` | shows that screen, with no Python round trip. The id must exist in the menu. |
| `action: {…}` | sends a `minecraft:custom` click. The mod answers `settings_draft` and `settings_cancel` itself; anything else it dispatches as `payload + {"menu_screen": <current screen id>}` to Python, a `lobby` player command. |
| `submit: {…}` | like `action`, but with the screen's inputs merged in under their keys (dynamic custom click). Dropdown → its option id (string); toggle → bool; text → string; slider → int. |
| `close: true` | closes the dialog. |

- A list of picks keeps two default columns (150 px a button) while every label fits; one long label makes the whole
  list a single 250 px column (`Widgets.picks`). `MenuContractTest.everyButtonShowsItsWholeLabel` holds this over the
  recorded lobby states.
- Payload values are flat. Keys match `[a-z_]{1,32}`, and values are strings (≤ 64), ints or bools.
- The click packet carries only a token (`<screen id>#<button index>`, plus the input values for
  `submit`). The mod looks the payload up in the menu it last showed that player, so the client never sends a payload of its own.
- If Python has not answered with a `show` for that player within 60 ticks, the mod shows the screen
  again with the notice "The game didn't answer. Try again." in red.

### How the dialogs behave

- **No `wait_for_response`.** Every dialog's after-action is `none`. A 26.4.1 server cannot clear the
  client's "waiting for response" screen. Every button (`go` and `close` included) sends a click, and
  while a dispatched action waits for its answer, a second action click is ignored.
- **The click token is under `@t`**, not `t`, so an input keyed `t` can never overwrite it. There are also
  internal tokens `<screen>#x` (exit button), `!close` and `!open`.
- **A screen with no buttons is drawn as a notice dialog**, because a multi-action dialog needs at least one button.
- **The lobby plan may use wall signs and buttons.** The plan validator allows `*_wall_sign` and `*_button`
  only in the plan named `lobby`, and treats them as passable.

### Opening the menu

- The compass, the Esc button, `/mcb menu` and the help sign show the `home` screen.
- G's static dialog sends a click with no token (`ArenaLobbyMenu.quick`):
  - `{"open": "<screen>"}` shows that screen of the menu, or home if the menu lacks it. The
    older `{"open": true}` opens home.
  - `{"do": "ready_toggle"}` dispatches `{"action": "ready_toggle", "station": "quick_actions"}`, so the
    answer comes on the action bar. Only the actions in `QUICK_ACTIONS` are accepted.
  - The dialog's after-action is `close`, so no "waiting for response" screen is left behind.
- Before the first state arrives (the companion host is still starting), the mod shows a notice ("Loading the
  game menu…") and dispatches `{"action": "menu"}` (plus `"then": <screen>` from G). Python answers with the
  state and a `show` of that screen, or home.

### The Game Menu compass

- The upkeep (every 20 ticks, for players inside the lobby box) keeps exactly one compass in the
  player's inventory or on the cursor. It lands in hotbar slot 9 when missing.
- A copy anywhere else (the 2×2 crafting grid, an open container) is removed, and the compass has
  `max_stack_size` 1. Together these stop the old dupe: put the compass in the grid, get a new one,
  repeat, and take out a stack.

## Who does what

**The mod** (`mcb-core/arena`, package `com.vulpine.mcb.core.arena.lobby`, no Minecraft types) owns every word:

- `MenuScreens`, `SettingsScreens` and `RosterScreens` build a player's menu;
- `StationSigns`, `FloatingBoard` and `LobbySidebar` build the shared text;
- `LobbyWords` and `KitNames` hold the wording they share (modes, maps, rules, kit choices);
- `LobbyDesk` keeps the last state and the host's `SettingsDraft`;
- `ArenaLobby` in mcb-body draws it all in the world.

Every label is plain English. There are no revision numbers and no ids. The kits come from the mod's own
library, read each time a menu opens, so a kit saved in the dashboard shows up with no restart.

The rules live next to them: `Lobby` (phases, ready check, countdown), `LobbySeats`, `LobbySettings`, `LobbyKits`,
`LobbyBots`, `LobbyMobs`, `LobbyRounds`; `LobbyHost` is the lobby's side of the companion host.

Rules that show on screen:

- **Settings are drafted, then saved.** The host's settings screen is a list of settings, each opening
  a picker. Picks are `settings_draft` actions, kept in the mod with no lobby revision, and shown as "You
  have unsaved changes".
  - **Save** sends the full `settings` action. `LobbySettings` applies every field in
    **one** revision, so ready players are reset once, not once per field.
  - **Cancel** (`settings_cancel`) drops the draft. The draft also goes when someone else becomes host. It
    survives the host's reconnect, but not a server restart.
- **Respawns** replace lives: 0–10 on the slider (up to 99 from the dashboard), each player's own or
  shared per team. They count only in Team Battle; Co-op Waves and Kill Race always run as elimination.
- **Kit pool:** an empty `kit_pool` means every kit in the library (`runtime/arena-kits.json`, the
  file the arena mod keeps).
- **A server reboot starts a fresh lobby.** The state is in the mod's memory, so every setting, seat, bot and mob
  group is back to the defaults. A companion host restarted under the same server keeps the lobby.
- **Seated bots come back.** A seated bot that the companion host doesn't have (the host restarted, or the bot
  dropped) is asked for again, at most once per 15 s. The start waits for it, and the slot's `error` holds the
  last failure.
- **A match that never started** (outcome `not_started`, `refused` or `error`) reopens the lobby and
  shows "The last match could not start: …" on home, instead of the old empty "Match over" recap.

## Menu screens

| id | who | contents |
|---|---|---|
| `home` | everyone | status lines (map and mode, rules, your team and whether you're ready, who the game is waiting for or the countdown); buttons that depend on phase and seat: Join a Team, I'm Ready / Not Ready, Switch Team, Pick My Kit, Watch, Leave Game, Play Again, See Results, Game Info. The host also gets Game Settings, Choose Map, Bots, Allied Mobs and Give Host To…, plus Reopen Lobby when the lobby is frozen. |
| `teams` | everyone | one button per team on the map: "Red Team (2/4)", with the members as the tooltip. A full team is grey with a "This team is full" tooltip. Your own team says so. |
| `kits` | everyone | in Choose Your Own mode, one button per kit in the host's pool plus Random, with its items as the tooltip. In any other kit mode, an explanation of how kits are chosen. |
| `info` | everyone | every setting, read-only |
| `recap` | everyone | last match result; Play Again, Switch Team, Watch |
| `settings` | host | one button per setting showing its value: Game mode, Respawns (Team Battle), Kits, Choose Each Team's Kit (per-team kits), New kit each respawn, Mob waves (Team Battle), Uneven teams (Team Battle, Kill Race); Save Settings; Cancel when there are unsaved changes, else Back |
| `set_mode` | host | the modes the map supports, the current one ticked |
| `set_respawns` | host | slider 0–10 and a "shared per team" toggle → Done |
| `set_kits` | host | Players choose their own kit; Everyone gets a random kit; Everyone gets the same random kit; Everyone gets `<kit>` (each library kit); Each team gets its own kit |
| `team_kits`, `team_kit_<team>` | host | each playing team's kit; a picker per team |
| `maps` | host | one button per map with teams × players and modes as the tooltip |
| `bots`, `bot_add`, `bot_<n>` | host | the bot list; add a bot (name and team); rename, move or remove one bot |
| `mobs` | host | allied mob groups with Remove; add a group (team, mob, count). Reachable in every mode while groups exist; outside Team Battle it says the mobs sit the mode out and offers no Add. |
| `host` | host | Give host to … (each other human) |
