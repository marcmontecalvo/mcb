"""What the play instance's host hears of the game: the body bridge's shared events.

``Ingress`` polls the bridge's ``/events`` with its own cursor (never replaying what is
older than itself). The mod carries out what players say and order (``/mcb``, chat);
here each ``player_chat`` and ``/mcb ask`` goes to ``host.hear`` with what the mod made
of it, for the event stream an outside agent reads, the bots' chat turns go to the
``ChatLink``'s log, and who joins and leaves is noted. Docs: COMPANION.md, "Chat".
"""

import json
import threading
import urllib.error
import urllib.request

from mclab.companion_chat import CHAT_EVENTS
from mclab.companion_intents import Actor

HEAD = 2**62  # past any sequence: the bridge answers with its latest
MAX_BATCH_BYTES = 8_388_608


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise OSError("bridge redirect rejected")


def bridge_events_source(*, port=None, token=None, path="/events", timeout=4.0):
    """``events_source(after)`` over the body bridge's HTTP API. ``port`` and
    ``token`` are callables, read on every call so a restarted server (new token)
    is followed; by default the instance's config and supervisor state."""

    def default_port():
        from mclab import paths

        return paths.config()["bridge_port"]

    def default_token():
        from mclab import server
        from mclab.paths import read_json

        return read_json(server.STATE)["token"]

    port, token = port or default_port, token or default_token

    def source(after):
        request = urllib.request.Request(
            f"http://127.0.0.1:{port()}{path}?after={after}",
            headers={"Authorization": "Bearer " + token()},
        )
        try:
            opener = urllib.request.build_opener(_NoRedirect)
            with opener.open(request, timeout=timeout) as response:
                data = response.read(MAX_BATCH_BYTES + 1)
        except urllib.error.URLError as error:
            raise OSError(f"bridge unreachable: {type(error).__name__}") from None
        if len(data) > MAX_BATCH_BYTES:
            raise OSError("bridge response exceeded byte limit")
        return json.loads(data)

    return source


def bridge_players_source(**kwargs):
    """``players()`` -> the online player names from the body's ``/players``, or None
    when the bridge cannot say. Takes ``bridge_events_source``'s arguments."""
    read = bridge_events_source(path="/players", **kwargs)

    def players():
        try:
            roster = read(0).get("players")
            return [p["name"] for p in roster if isinstance(p.get("name"), str)]
        except (OSError, ValueError, KeyError, TypeError, AttributeError):
            return None

    return players


def _position(data):
    value = data.get("position")
    try:
        if isinstance(value, dict):
            value = [value["x"], value["y"], value["z"]]
        if isinstance(value, (list, tuple)) and len(value) == 3:
            return tuple(float(v) for v in value)
    except (KeyError, TypeError, ValueError):
        pass
    return None


class Ingress:
    def __init__(
        self,
        host,
        events_source,
        *,
        chat=None,
        poll_s=0.25,
        players=None,
        on_lobby_wanted=None,
        on_match=None,
    ):
        """``chat`` is the ``ChatLink``."""
        self.host, self.source, self.chat = host, events_source, chat
        self.poll_s = poll_s
        self.players = players  # () -> online player names, or None when unknown
        # called when the mod's lobby has work for this host (LobbyLink.wake)
        self.on_lobby_wanted = on_lobby_wanted
        # called when the match an arena series plays changed (MatchFollower.wake)
        self.on_match = on_match
        self.cursor: int | None = None
        self.launch_id = None
        self.gaps = 0
        self._known_players: set[str] | None = None
        self._stop = threading.Event()
        self._thread = threading.Thread(
            target=self._run, daemon=True, name="companion-ingress"
        )

    # -- lifecycle ------------------------------------------------------------

    def start(self):
        self._thread.start()

    def stop(self):
        self._stop.set()
        if self._thread.is_alive():
            self._thread.join(5.0)

    def _run(self):
        last_error = None
        while not self._stop.is_set():
            try:
                self.poll_once()
                if self.chat is not None:
                    self.chat.sync(self.launch_id)
                last_error = None
            except (OSError, ValueError, KeyError) as error:
                text = f"companion-ingress: {type(error).__name__}: {error}"
                if text != last_error:
                    print(text, flush=True)
                last_error = text
            self._stop.wait(self.poll_s)

    # -- polling --------------------------------------------------------------

    def poll_once(self):
        if self.cursor is None:  # start at the head: old commands are not replayed
            head = self.source(HEAD)
            self.cursor = head["latest_sequence"]
            self.launch_id = head.get("launch_id")
            self._poll_players()
            return
        batch = self.source(self.cursor)
        launch = batch.get("launch_id")
        if launch != self.launch_id and None not in (launch, self.launch_id):
            # the server restarted: sequences restart with it
            self.launch_id, self.cursor = launch, 0
            self._known_players = None
            batch = self.source(0)
        if batch.get("gap"):
            self.gaps += 1
            print(
                "companion-ingress: event ring gap, some events were lost", flush=True
            )
            if self.on_match is not None:  # its event may be among them
                self.on_match()
        for event in batch.get("events") or []:
            self.cursor = max(self.cursor, event.get("sequence", 0))
            try:
                self.handle(event)
            except Exception as error:  # one bad event must not drop the batch
                print(f"companion-ingress: {type(error).__name__}", flush=True)
        self.cursor = max(self.cursor, batch.get("latest_sequence", 0))
        self._poll_players()

    def _poll_players(self):
        """Emit player_join / player_leave when the online human roster changes."""
        if self.players is None or not hasattr(self.host, "note"):
            return
        try:
            names = self.players()
        except Exception:
            return
        if names is None:
            return
        bot_names = set()
        if hasattr(self.host, "bots"):
            try:
                bot_names = {
                    str(row["name"]).lower()
                    for row in (self.host.bots() or [])
                    if isinstance(row, dict) and row.get("name")
                }
            except Exception:
                bot_names = set()
        current = {
            name
            for name in names
            if isinstance(name, str) and name.lower() not in bot_names
        }
        if self._known_players is None:
            self._known_players = current
            return
        for name in sorted(current - self._known_players):
            self.host.note("player_join", {"player": name})
        for name in sorted(self._known_players - current):
            self.host.note("player_leave", {"player": name})
        self._known_players = current

    # -- events ---------------------------------------------------------------

    def handle(self, event):
        data = event.get("data")
        if not isinstance(data, dict):
            return
        kind = event.get("type")
        if kind == "arena_lobby_wanted" and self.on_lobby_wanted is not None:
            return self.on_lobby_wanted()
        if kind == "arena_series_match" and self.on_match is not None:
            return self.on_match()
        if kind in CHAT_EVENTS and self.chat is not None:
            return self.chat.handle(kind, data)
        if kind not in ("player_command", "player_chat"):
            return
        name = data.get("player_name")
        if not isinstance(name, str) or not name:
            return
        source = "command" if kind == "player_command" else "chat"
        actor = Actor(source, name, data.get("player_uuid"), _position(data))
        asked = kind == "player_command"
        if asked and data.get("command") != "ask":
            return  # an order: the mod has carried it out and answered
        text = data.get("text")
        if isinstance(text, str) and text:
            self.host.hear(actor, text, data, channel="ask" if asked else "public")
