# Arena lobby: game menu, signs and floating board

The arena server's lobby (`designs.lobby`) is used by kids aged 12 to 16 on **stock Java Edition 26.3
clients**. Nothing may need a client mod and nobody should have to type a command. This doc is the
contract between the Python lobby (which owns every rule and every word on screen) and the mod
(which only draws what it is sent and passes clicks back).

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

  The mod rewrites the sign text live from what Python sends.
- **A floating board**: a vanilla text display above the spawn showing the map, mode, rules, who
  the game is waiting for, and the countdown.
- **The sidebar**: the existing `arena_board` (since protocol 12 it takes `sections`, which the
  mod fits to 15 lines), in plain words with no revision numbers.

Every host-only control lives only in the host's menu. A non-host never sees one.

## Station layout

Coordinates are local to the lobby arena's minimum corner. The lobby is 25 × 12 × 25, the floor is at
y = 1, and players stand at y = 2. Both `designs.LOBBY_STATIONS` and `ArenaLobbyStations.STATIONS`
list these, and a Python test keeps them equal.

| id | sign (wall sign) | button | backing (in the wall) | facing | click payload |
|---|---|---|---|---|---|
| `join_red` | (2, 3, 7) | (2, 2, 7) | `red_concrete` x=1, y 2..4, z 6..8 | east | `{"action":"join","team":"red"}` |
| `join_blue` | (2, 3, 11) | (2, 2, 11) | `blue_concrete` x=1, y 2..4, z 10..12 | east | `{"action":"join","team":"blue"}` |
| `join_green` | (2, 3, 15) | (2, 2, 15) | `green_concrete` x=1, y 2..4, z 14..16 | east | `{"action":"join","team":"green"}` |
| `join_yellow` | (2, 3, 19) | (2, 2, 19) | `yellow_concrete` x=1, y 2..4, z 18..20 | east | `{"action":"join","team":"yellow"}` |
| `ready` | (22, 3, 12) | (22, 2, 12) | `lime_concrete` x=23, y 2..4, z 11..13 | west | `{"action":"ready_toggle"}` |
| `help` | (12, 3, 22) | none | none | north | opens the menu (handled by the mod, no Python) |

- Signs are `minecraft:dark_oak_wall_sign[facing=…]`. The mod writes their text with glowing text and waxes them, so the vanilla edit screen never opens.
- Buttons are `minecraft:stone_button[face=wall,facing=…]`.
- Right-clicking the sign or its button dispatches the payload (plus `"station": id`) through `McbCommand.dispatch(player, "lobby", …)`.
- A button click returns `PASS`, so the button visibly presses. A sign click returns `SUCCESS`.
- The floating text display sits at local (12.5, 5.5, 12.5), billboard `center`.

The design carries `LOBBY_VERSION`. If the built lobby's recorded version differs (a sidecar
`arena-lobby-version.json` in the instance runtime dir), `world._lobby` removes the lobby and rebuilds it.

## Op `arena_lobby_view` (protocol 8)

Python sends this op whenever what players see changes. Every field except `name` is optional, and an
unknown field anywhere is refused (`bad_request`), like every other arena op.

```json
{
  "name": "lobby",
  "signs":   {"join_red": {"lines": [{"text": "RED TEAM", "color": "red", "bold": true}, …≤4]}, …},
  "display": [{"text": "CROSSROADS", "color": "gold", "bold": true}, …≤8],
  "menus":   {"Ann": {"home": "home", "screens": {"home": {…}, …}}, "Bob": null},
  "show":    {"Ann": {"screen": "home", "notice": {"text": "You joined Red", "color": "green"}}},
  "close":   ["Ann", "Bob"],
  "announce": [{"players": ["Ann"], "title": "Settings changed", "subtitle": "Map is now Vault: ready up again"}],
  "strip":   ["Ann"],
  "actionbar": {"Bob": {"text": "You are ready", "color": "green"}}
}
```

- `name` must be a registered arena (the lobby).
- `signs`: station id → `{lines}` with at most 4 lines. Each line is `{text ≤ 24, color?, bold?}`, and colour is one of the 16 chat colours.
  Python keeps lines to about 15 characters, which is what fits on a sign.
- `display`: at most 8 lines, each `{text ≤ 64, color?, bold?}`. An empty list removes the text display.
- `menus`: player name → a menu, or `null` to drop it. A menu replaces the player's cached menu
  whole. The mod keeps menus by lower-cased name and drops one when the player disconnects.
- `show`: player name → `{screen, notice?}`. The mod opens that screen of the player's cached menu now. The
  `menus` in the same request are applied first. `notice` (`{text ≤ 200, color?}`) appears as the
  first body line of that screen for this one showing only.
- `close`: those players' dialogs are cleared (`ClientboundClearDialogPacket`).
- `announce`: each entry sends `title` (≤ 40) and `subtitle` (≤ 80) as a screen title to `players`.
- `strip` (protocol 8): those players lose their match gear (inventory, armour, crafting grid, cursor,
  effects) and keep only the Game Menu compass. It happens once they stand in the lobby and play in no
  running match. A player still on the way back is stripped by the lobby upkeep within 200 ticks; after
  that the strip lapses, so a player who wandered off keeps their things.
- `actionbar` (protocol 8): player name → `{text ≤ 200, color?}`, shown over the hotbar. Station
  signs and G's Ready shortcut answer here, so no menu covers the countdown.
- A player who is not online is skipped silently, never refused.
- The answer is `{"name", "menus": n, "shown": n, "signs": n, "stripped": n}`.

### Menu

```json
{"home": "home", "screens": {"<id>": <screen>, …}}
```

- Screen ids match `[a-z0-9_]{1,32}`.
- A menu has at most 48 screens, and `home` must be one of them.

### Screen

```json
{
  "title": "MCB Arena",
  "body": [{"text": "Map: Crossroads · Team Battle", "color": "white", "bold": false}],
  "inputs": [<input>, …],
  "buttons": [<button>, …],
  "columns": 2,
  "exit": <button>
}
```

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
| `go: "<screen id>"` | shows that screen from the cache, with no Python round trip. The id must exist in the menu. |
| `action: {…}` | sends a `minecraft:custom` click. The mod dispatches `payload + {"menu_screen": <current screen id>}` to Python as a `lobby` player command. `after_action` is `wait_for_response`. |
| `submit: {…}` | like `action`, but with the screen's inputs merged in under their keys (dynamic custom click). Dropdown → its option id (string); toggle → bool; text → string; slider → int. |
| `close: true` | closes the dialog. |

- Payload values are flat. Keys match `[a-z_]{1,32}`, and values are strings (≤ 64), ints or bools.
- The click packet carries only a token (`<screen id>#<button index>`, plus the input values for
  `submit`). The mod looks the payload up in its cache, so the client never sends a payload of its own.
- If Python has not answered with a `show` for that player within 60 ticks, the mod shows the screen
  again with the notice "The game didn't answer. Try again." in red.

### As built (where the mod departs from the above)

- **No `wait_for_response`.** Every dialog's after-action is `none`. A 26.3 server cannot clear the
  client's "waiting for response" screen. Every button (`go` and `close` included) sends a click, and
  while a dispatched action waits for its answer, a second action click is ignored.
- **The click token is under `@t`**, not `t`, so an input keyed `t` can never overwrite it. There are also
  internal tokens `<screen>#x` (exit button), `!close` and `!open`.
- **A screen with no buttons is drawn as a notice dialog**, because a multi-action dialog needs at least one button.
- **`show` for a player with no cached menu is skipped.** Menus are cached only for online real players.
- **An `announce` needs a title or a subtitle**; either one alone is enough.
- **The lobby plan may use wall signs and buttons.** `plan.py` allows `*_wall_sign` and `*_button` only
  in the plan named `lobby`, and treats them as passable.

### Opening the menu

- The compass, the Esc button, `/mcb menu` and the help sign show the cached `home` screen.
- G's static dialog sends a click with no token (`ArenaLobbyMenu.quick`):
  - `{"open": "<screen>"}` shows that screen of the cached menu, or home if the menu lacks it. The
    older `{"open": true}` opens home.
  - `{"do": "ready_toggle"}` dispatches `{"action": "ready_toggle", "station": "quick_actions"}`, so the
    answer comes on the action bar. Only the actions in `QUICK_ACTIONS` are accepted.
  - The dialog's after-action is `close`, so no "waiting for response" screen is left behind.
- If the player has no cached menu yet, the mod shows a notice ("Loading the game menu…") and
  dispatches `{"action": "menu"}` (plus `"then": <screen>` from G). Python answers with that player's
  menu and a `show` of that screen, or home.

### The Game Menu compass

- The upkeep (every 20 ticks, for players inside the lobby box) keeps exactly one compass in the
  player's inventory or on the cursor. It lands in hotbar slot 9 when missing.
- A copy anywhere else (the 2×2 crafting grid, an open container) is removed, and the compass has
  `max_stack_size` 1. Together these stop the old dupe: put the compass in the grid, get a new one,
  repeat, and take out a stack.

## Python side

- `mclab.arena_lobby_menu`, a pure module:
  - `menu_for(snapshot, player, *, kits)` builds a player's menu;
  - `sign_lines(snapshot)` and `display_lines(snapshot)` build the shared text.

  Every label is plain English. There are no revision numbers and no ids.
- `LobbyPublisher`:
  - diffs what it last sent;
  - sends one `arena_lobby_view` per change;
  - on `tick()`, republishes when the lobby revision, phase, countdown second or online players change
    (dashboard edits arrive through the shared lobby file);
  - opens `recap` for the lobby's humans when a match ends and closes everyone's menu when a match starts;
  - announces "Settings changed: ready up again" to players whose ready status was cleared.
  - republishes when the kit library changes, so a kit saved in the dashboard shows up in game
    with no restart;
  - strips match gear (`strip`) from the lobby's humans when a match ends or fails to start.
- Actions from the menu carry `menu_screen`. After every lobby action, the ingress answers with
  `show: {actor: {screen, notice}}`:
  - the screen is `then` if the payload has one, else `menu_screen`;
  - the notice is the result message in green, or the error in red.
  - A **station** click (a sign, or G's Ready shortcut: the payload has `station` and no `menu_screen`)
    is answered on the action bar instead and opens no menu.
  - A click that starts the countdown closes the actor's menu, so the countdown is visible.
  - The publisher replaces any `show` screen that the player's menu lacks with its home, because the
    mod refuses a whole view naming an unknown screen.
- **Settings are drafted, then saved.** The host's settings screen is a list of settings, each opening
  a picker. Picks are `settings_draft` actions, kept per host in `LobbyPublisher` with no lobby
  revision, and shown as "You have unsaved changes".
  - **Save** sends the full `settings` action. `ArenaLobby.apply_settings` applies every field in
    **one** revision, so ready players are reset once, not once per field.
  - **Cancel** (`settings_cancel`) drops the draft. A draft goes away when its owner stops hosting.
- **Respawns** replace lives: 0–10 on the slider (up to 99 from the dashboard), each player's own or
  shared per team. They count only in Team Battle; Co-op Waves and Kill Race always run as elimination.
- **Kit pool:** an empty `kit_pool` means every kit in the library (`runtime/arena-kits.json`, the
  file the arena mod keeps; the dashboard and the lobby ask it). The old four-starter default is migrated to empty on load.
- **A server reboot starts a fresh lobby.** The lobby records the arena server's launch id
  (`server_launch`, from the supervisor's `supervisor.json`). When the companion host starts and
  the id differs, `ArenaLobby.new_server` resets every setting, seat, bot and mob group to the
  defaults, while the revision still counts up. A host restarted under the same server keeps the lobby.
- **Seated bots come back.** A seated bot that the companion fleet doesn't have (the host
  restarted, or the bot dropped) is spawned again by `_reconcile_bots_locked`, at most once per
  `BOT_RESPAWN_S` (15 s). The start waits for it, and the slot's `error` holds the last failure.
- **A match that never started** (outcome `not_started`, `refused` or `error`) reopens the lobby and
  shows "The last match could not start: …" on home, instead of the old empty "Match over" recap.

## Menu screens (what Python builds)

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
