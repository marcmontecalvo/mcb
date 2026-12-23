"""The host's half of the bots' chat. The mod does the chatting (mcb-core/chat): who a
line is for, stop words, the model's turns and what a bot says. This side

- tells it who chats and how (``sync``: profiles, prompt, model, who may command), again
  whenever any of it changes or the server restarted;
- runs the tools a bot's model asks for (``chat_tool``) through ``Host.call``, the one
  place that checks who may order what, and sends the answer back;
- tells it how the jobs players gave in chat went, for the bot to say;
- writes the turns to ``results/companion-talker/<date>.jsonl`` and puts what a bot said
  on its event stream.

Docs: COMPANION.md, "Chat"; the wire: BRIDGE_PROTOCOL.md, ``POST /chat``.
"""

import http.client
import json
import logging
import re
import threading
from concurrent.futures import ThreadPoolExecutor, wait
from datetime import UTC, datetime

from mclab import companion_service, llm_chat
from mclab.companion_intents import UNTRUSTED_INTENTS, Actor, tool_schemas
from mclab.paths import ROOT

log = logging.getLogger(__name__)

CHAT_EVENTS = frozenset({"chat_tool", "chat_turn", "bot_said"})
PLAYER_SOURCES = ("chat", "command")
NEWS = ("job_finished", "job_progress")
NEWS_FIELDS = ("id", "intent", "args", "actor", "state", "error", "progress")
TOOL_FAILED = {"ok": False, "error": "the tool failed unexpectedly"}
ROOM_TURNS = 12


def bridge_chat_post(*, port=None, token=None, timeout=4.0):
    """``post(payload)`` to the body bridge's ``/chat``; raises OSError when it is not
    taken. ``port`` and ``token`` are read on every call, so a restarted server (new
    token) is followed; by default the instance's config and supervisor state."""

    def default_port():
        from mclab import paths

        return paths.config()["bridge_port"]

    def default_token():
        from mclab import server
        from mclab.paths import read_json

        return read_json(server.STATE)["token"]

    port, token = port or default_port, token or default_token

    def post(payload):
        connection = http.client.HTTPConnection("127.0.0.1", port(), timeout=timeout)
        try:
            connection.request(
                "POST",
                "/chat",
                body=json.dumps(payload, default=str).encode(),
                headers={
                    "Authorization": "Bearer " + token(),
                    "Content-Type": "application/json",
                },
            )
            response = connection.getresponse()
            response.read()
        except http.client.HTTPException as error:
            raise OSError(f"chat bridge: {type(error).__name__}") from None
        finally:
            connection.close()
        if not 200 <= response.status < 300:
            raise OSError(f"chat bridge: HTTP {response.status}")

    return post


def _text(path) -> str:
    try:
        return path.read_text(encoding="utf-8").strip()
    except OSError:
        return ""


def soul_for(bot: dict, root=ROOT) -> str:
    """``bots/<id>/SOUL.md``; a bot with none of its own (a derived MCBot2) speaks
    with the default bot's, under its own name."""
    identity = str(bot.get("id") or "default")
    own = _text(root / "bots" / identity / "SOUL.md")
    if own or identity == "default":
        return own
    shared = _text(root / "bots" / "default" / "SOUL.md")
    name = str(bot.get("name") or "MCBot")
    return re.sub(r"(?<![A-Za-z0-9_])MCBot(?![A-Za-z0-9_])", lambda _: name, shared)


class ChatLink:
    def __init__(self, fleet, post, *, coordinator=None, root=ROOT):
        self.fleet, self.post, self.coordinator = fleet, post, coordinator
        self.root = root
        self._sent = None  # (launch id, setup) the mod has
        self._profiles: dict[str, tuple] = {}  # bot id -> (its member, its part)
        self._lock = threading.Lock()
        self._pending: set = set()
        self._closed = False
        # A tool may take a while (the host asks its worker); news stays in order.
        self._tools = ThreadPoolExecutor(8, thread_name_prefix="chat-tool")
        self._news = ThreadPoolExecutor(1, thread_name_prefix="chat-news")

    def stop(self) -> None:
        with self._lock:
            self._closed = True
        self._tools.shutdown(wait=False, cancel_futures=True)
        self._news.shutdown(wait=False, cancel_futures=True)

    def flush(self, timeout: float = 5.0) -> bool:
        """Wait until everything asked for so far is done; False on timeout."""
        with self._lock:
            pending = set(self._pending)
        return not wait(pending, timeout).not_done

    def _submit(self, pool, work, *args) -> None:
        def run():
            try:
                work(*args)
            except Exception:  # noqa: BLE001 - one message never ends the link
                log.exception("chat: %s failed", work.__name__)

        with self._lock:
            if self._closed:
                return
            future = pool.submit(run)
            self._pending.add(future)
        future.add_done_callback(self._done)

    def _done(self, future) -> None:
        with self._lock:
            self._pending.discard(future)

    # --- the setup -------------------------------------------------------------------
    def sync(self, launch_id: str | None) -> None:
        """Send the setup when the mod does not have it as it is now. Raises OSError
        when it cannot be sent; the next call tries again."""
        if launch_id is None:
            return
        wanted = (launch_id, self.setup())
        if wanted != self._sent:
            self.post({"kind": "setup", **wanted[1]})
            self._sent = wanted

    def setup(self) -> dict:
        anyone, people = companion_service.commanders()
        members = self.fleet.members()
        self._profiles = {
            m.id: (m, known[1] if known and known[0] is m else self._profile(m))
            for m in members
            for known in (self._profiles.get(m.id),)
        }
        return {
            "bots": [
                {**self._profiles[m.id][1], "name": m.name, "mode": m.chat_mode}
                for m in members
            ],
            "prompt": _text(self.root / "prompts/companion-talker-v1.md"),
            "anyone": anyone,
            "commanders": sorted(people),
            "captains": self.coordinator.captains() if self.coordinator else [],
            "tools": tool_schemas(),
            "untrusted": sorted(UNTRUSTED_INTENTS),
        }

    def _profile(self, member) -> dict:
        """What stays the same while this bot is in: read once."""
        bot = {"id": member.id, **member.bot, "name": member.name}
        settings = bot.get("talker") or {}
        profile = {
            "id": member.id,
            "soul": soul_for(bot, self.root),
            "rounds": int(settings.get("max_tool_rounds", 4)),
            "history": int(settings.get("history_turns", 6)),
            "room": int(settings.get("room_turns", ROOM_TURNS)),
        }
        role = (bot.get("roles") or {}).get("talker")
        try:
            if not role:
                raise llm_chat.ChatError("no talker backend configured")
            spec = llm_chat.backend_spec(
                role, config_path=self.root / "config/backends.json"
            )
        except llm_chat.ChatError as error:
            return {**profile, "model_error": str(error)}
        profile["model"] = {
            "url": llm_chat.chat_url(spec),
            "model": spec["model"],
            "key_env": spec.get("key_env"),  # the server reads the key from its own
            "enable_thinking": spec.get("enable_thinking"),
            "reasoning_effort": spec.get("reasoning_effort"),
            "deadline_ms": int(float(settings.get("deadline_s", 20.0)) * 1000),
        }
        return profile

    # --- what the mod asks and tells -----------------------------------------------
    def handle(self, kind: str, data: dict) -> None:
        if kind == "chat_tool":
            self._submit(self._tools, self._run_tool, data)
        elif kind == "chat_turn":
            self._log_turn(data)
        elif kind == "bot_said":
            name = str(data.get("name")).lower()
            for member in self.fleet.members():
                if member.name.lower() == name:
                    member.host.note("chat_out", {"text": data["text"], "to": None})

    def _member(self, bot_id):
        return next((m for m in self.fleet.members() if m.id == bot_id), None)

    def _run_tool(self, data: dict) -> None:
        try:
            result = self._tool(data)
        except Exception:  # noqa: BLE001 - the model hears that it failed
            log.exception("chat tool %s failed", data.get("intent"))
            result = TOOL_FAILED
        self.post({"kind": "tool", "call_id": data["call_id"], "result": result})

    def _tool(self, data: dict) -> dict:
        actor = Actor.from_dict(data["actor"])
        if actor.source not in PLAYER_SOURCES:
            raise ValueError(f"{actor.source} is not a player in chat")
        member = self._member(data["bot"])
        if member is None:
            raise LookupError(f"no bot {data['bot']}")
        return member.host.call(data["intent"], data.get("args") or {}, actor)

    def on_member_event(self, bot_id: str, event: dict) -> None:
        """A bot's host event: how a job given in chat ends or waits, for it to say."""
        job = event.get("data") or {}
        source = (job.get("actor") or {}).get("source")
        if event.get("type") not in NEWS or source not in PLAYER_SOURCES:
            return
        record = {k: job[k] for k in NEWS_FIELDS if k in job}
        news = {"kind": "news", "bot": bot_id, "type": event["type"], "job": record}
        # The job goes on changing; what is sent is how it stands now.
        self._submit(self._news, self.post, json.loads(json.dumps(news, default=str)))

    def _log_turn(self, data: dict) -> None:
        """Every bot but the first logs under its own results folder."""
        member = self._member(data.get("bot"))
        if member is None:
            return
        folder = self.root / "results"
        if member.id != "default":
            folder = folder / "companion-host" / member.id
        folder = folder / "companion-talker"
        now = datetime.now(UTC)
        entry = {
            "ts": now.strftime("%Y-%m-%dT%H:%M:%S.%f")[:-3] + "Z",
            "model": None,
            "reply": None,
            "error": None,  # the bridge leaves out what is null
            **{k: v for k, v in data.items() if k != "bot"},
        }
        folder.mkdir(parents=True, exist_ok=True)
        with (folder / f"{now:%Y-%m-%d}.jsonl").open("a", encoding="utf-8") as out:
            out.write(json.dumps(entry, default=str) + "\n")
