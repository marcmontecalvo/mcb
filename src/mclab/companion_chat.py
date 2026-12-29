"""The host's half of the bots' chat. The mod does the chatting (mcb-core/chat): who a
line is for, stop words, the model's turns, the orders a model gives for a player and
what a bot says. This side

- tells it who chats and how (``sync``: profiles, prompt, model), again whenever any of
  it changes or the server restarted;
- writes the turns to ``results/companion-talker/<date>.jsonl``.

Docs: COMPANION.md, "Chat"; the wire: BRIDGE_PROTOCOL.md, ``POST /chat``.
"""

import json
import logging
import re
from datetime import UTC, datetime

from mclab import llm_chat
from mclab.companion_orders import bridge_post
from mclab.paths import ROOT

log = logging.getLogger(__name__)

CHAT_EVENTS = frozenset({"chat_turn"})
ROOM_TURNS = 12


def bridge_chat_post(**kwargs):
    """``post(payload)`` to the body bridge's ``/chat``."""
    return bridge_post("/chat", timeout=4.0, **kwargs)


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
    def __init__(self, fleet, post, *, root=ROOT):
        self.fleet, self.post = fleet, post
        self.root = root
        self._sent = None  # (launch id, setup) the mod has
        self._profiles: dict[str, tuple] = {}  # bot id -> (its member, its part)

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

    # --- what the mod tells -----------------------------------------------
    def handle(self, kind: str, data: dict) -> None:
        if kind == "chat_turn":
            self._log_turn(data)

    def _member(self, bot_id):
        return next((m for m in self.fleet.members() if m.id == bot_id), None)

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
