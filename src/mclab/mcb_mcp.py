"""MCP server (stdio, newline-delimited JSON-RPC 2.0) for the companion bot(s).

Tools cover the companion intents plus ``wait_job``, ``read_chat``, ``wait_events``,
``list_bots``, ``set_chat_mode`` and (in fleet mode) ``add_bot`` / ``remove_bot``.
Every call goes to the host's control API (``companion_api``). Only JSON-RPC goes to
stdout; logs go to stderr.

Modes:
- **Fleet mode** (default, no ``--bot``): one agent can inspect and drive any bot via
  the optional ``bot`` argument (omit for default; ``"all"`` on ``stop``,
  ``read_chat`` and ``wait_events``).
- **Per-bot mode** (``--bot <id>`` or ``MCB_BOT=<id>``): pins every tool to one bot
  and hides fleet mutations, so multiple independent AI agents can each run one bot
  and talk to players and each other in game chat. Pass ``--claim-chat`` to switch
  that bot's ``chat_mode`` to ``external`` for the life of the MCP session.

Docs: COMPANION.md, "MCP".
"""

import argparse
import json
import os
import sys
import threading
from concurrent.futures import ThreadPoolExecutor
from importlib import metadata

from mclab import companion_api, companion_intents
from mclab.companion_api import ApiUnavailable
from mclab.companion_protocol import CHAT_MODES, EVENT_TYPES

PROTOCOL_VERSIONS = ("2025-06-18", "2025-03-26", "2024-11-05")
SERVER_NAME = "mcb-companion"
WAIT_DEFAULT_S = 30
WAIT_MAX_S = 60
CHAT_LIMIT_DEFAULT = 30
CHAT_LIMIT_MAX = 100
KEY_MAX = 80
BOT_MAX = 40
# tools/call runs off the read loop so a long wait_job / read_chat never holds up stop.
CALL_WORKERS = 8

INSTRUCTIONS = (
    "Drives Minecraft companion bots on the server. Call list_bots or status first "
    "to see which bots are running and what they are doing. Read in-game messages "
    "(from players and other bots) with read_chat (pass after=<latest> and wait_s to "
    "wait for new messages) or watch jobs, chat, defense, tactics and session changes "
    "together with wait_events. Reply publicly/whisper with say, or message only "
    "teammates with team_say. Coordinate team play without cancelling running jobs "
    "using tactic (focus, protect, regroup, split, kite, hold, flank, auto), "
    "team_status, and set_teams. If you are answering in-game chat yourself instead "
    'of the built-in local talker, call set_chat_mode with mode="external". Job tools '
    "(goto, follow, guard, gather, build, device, portal, attack) return a job id: "
    "follow it with wait_job until the state is succeeded, failed or cancelled, and "
    "do not submit the same job again while it runs. stop is always safe, ends an "
    'attack at once, and accepts bot="all" to halt every bot.'
)

KEY_PROPERTY = {
    "type": "string",
    "minLength": 1,
    "maxLength": KEY_MAX,
    "description": "Idempotency key: the same key returns the job already made "
    "instead of starting a second one. Use one per request you mean once.",
}

BOT_PROPERTY = {
    "type": "string",
    "minLength": 1,
    "maxLength": BOT_MAX,
    "description": (
        "Bot id from list_bots (e.g. 'default', 'mcbot2'); omit for the first bot."
    ),
}

STOP_BOT_PROPERTY = {
    "type": "string",
    "minLength": 1,
    "maxLength": BOT_MAX,
    "description": (
        "Bot id from list_bots, 'all' to stop every bot, or omit for the first bot."
    ),
}

EVENTS_BOT_PROPERTY = {
    "type": "string",
    "minLength": 1,
    "maxLength": BOT_MAX,
    "description": (
        "Bot id from list_bots, 'all' for the whole fleet stream, or omit for the "
        "first bot."
    ),
}

PARSE_ERROR, INVALID_REQUEST, METHOD_NOT_FOUND = -32700, -32600, -32601
INVALID_PARAMS, INTERNAL_ERROR = -32602, -32603


def _log(text: str) -> None:
    print(f"mcb-mcp: {text}", file=sys.stderr, flush=True)


def _version() -> str:
    try:
        return metadata.version("mclab")
    except metadata.PackageNotFoundError:
        return "0.0.0"


class _InvalidParams(Exception):
    pass


def _instructions(pinned_bot: str | None) -> str:
    if not pinned_bot:
        return INSTRUCTIONS
    return (
        f"You are controlling companion bot '{pinned_bot}'. "
        "Call status first to see where you are and what you hold, and list_bots to "
        "see your teammates. Read player and teammate messages with read_chat (use "
        "after=<latest> and wait_s to wait for new chat) or wait_events for chat plus "
        "job/defense alerts. Speak with say (omit to for public chat, or set to for a "
        "player or teammate bot). Job tools (goto, follow, guard, gather, build, "
        "device, portal, attack) return a job id: follow it with wait_job until "
        "succeeded, failed or cancelled. stop is always safe and ends an attack at "
        "once."
    )


def _schema(tool: dict, *, pinned_bot: str | None) -> dict:
    schema = tool["input_schema"]
    props = dict(schema["properties"])
    if tool["name"] in companion_intents.JOB_INTENTS:
        props["key"] = KEY_PROPERTY
    if pinned_bot is None:
        props["bot"] = STOP_BOT_PROPERTY if tool["name"] == "stop" else BOT_PROPERTY
    return {**schema, "properties": props}


def _wait_job_tool(pinned_bot: str | None) -> dict:
    props = {
        "job_id": {"type": "string", "description": "the id a job tool returned"},
        "timeout_s": {
            "type": "integer",
            "minimum": 1,
            "maximum": WAIT_MAX_S,
            "default": WAIT_DEFAULT_S,
        },
    }
    if pinned_bot is None:
        props["bot"] = BOT_PROPERTY
    return {
        "name": "wait_job",
        "description": (
            "Wait up to timeout_s seconds for a job to finish and return it with its "
            "progress and result. Call again if it is still running."
        ),
        "inputSchema": {
            "type": "object",
            "properties": props,
            "required": ["job_id"],
            "additionalProperties": False,
        },
    }


def _read_chat_tool(pinned_bot: str | None) -> dict:
    props = {
        "after": {
            "type": "integer",
            "minimum": 0,
            "default": 0,
            "description": (
                "Cursor from the previous read_chat's `latest` (0 for recent history)."
            ),
        },
        "wait_s": {
            "type": "integer",
            "minimum": 0,
            "maximum": WAIT_MAX_S,
            "default": 0,
            "description": (
                "Long-poll up to this many seconds for a new message (0 returns now)."
            ),
        },
        "limit": {
            "type": "integer",
            "minimum": 1,
            "maximum": CHAT_LIMIT_MAX,
            "default": CHAT_LIMIT_DEFAULT,
            "description": "Maximum number of recent messages to return.",
        },
        "include_bot_speech": {
            "type": "boolean",
            "default": True,
            "description": "Include this bot's (or the fleet's) outgoing say messages.",
        },
    }
    if pinned_bot is None:
        props["bot"] = EVENTS_BOT_PROPERTY
    return {
        "name": "read_chat",
        "description": (
            "Read in-game chat messages (player chat, /mcb ask, teammate bot messages "
            "and bot speech). Pass after=<latest> and wait_s>0 to wait for new chat "
            "without busy-polling."
        ),
        "inputSchema": {
            "type": "object",
            "properties": props,
            "additionalProperties": False,
        },
    }


def _wait_events_tool(pinned_bot: str | None) -> dict:
    props = {
        "after": {
            "type": "integer",
            "minimum": 0,
            "default": 0,
            "description": "Event sequence cursor; returns events with seq > after.",
        },
        "timeout_s": {
            "type": "integer",
            "minimum": 1,
            "maximum": WAIT_MAX_S,
            "default": WAIT_DEFAULT_S,
            "description": (
                "Long-poll up to this many seconds until a matching event arrives."
            ),
        },
        "types": {
            "type": "array",
            "items": {"type": "string", "enum": list(EVENT_TYPES)},
            "description": (
                "Optional filter of event types (e.g. ['chat_in', 'job_finished'])."
            ),
        },
        "limit": {
            "type": "integer",
            "minimum": 1,
            "maximum": CHAT_LIMIT_MAX,
            "description": (
                "Optional cap on the number of most recent matching events returned."
            ),
        },
    }
    if pinned_bot is None:
        props["bot"] = EVENTS_BOT_PROPERTY
    return {
        "name": "wait_events",
        "description": (
            "Wait for companion host events (chat, job completion/progress, defense "
            "alerts, session death/respawn, player join/leave) since `after`."
        ),
        "inputSchema": {
            "type": "object",
            "properties": props,
            "additionalProperties": False,
        },
    }


def _list_bots_tool() -> dict:
    return {
        "name": "list_bots",
        "description": (
            "List all bots currently running on this server with their id, in-game "
            "name, session state, active job and chat_mode."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {},
            "additionalProperties": False,
        },
    }


def _set_chat_mode_tool(pinned_bot: str | None) -> dict:
    props = {
        "mode": {
            "type": "string",
            "enum": list(CHAT_MODES),
            "description": (
                "'talker': built-in local LLM answers chat; "
                "'external': external AI agent answers chat (local talker stands down, "
                "deterministic stop still works); 'off': silence automatic replies."
            ),
        },
    }
    if pinned_bot is None:
        props["bot"] = BOT_PROPERTY
    return {
        "name": "set_chat_mode",
        "description": (
            "Set who answers in-game chat for a bot so an external agent and the "
            "built-in local talker do not both reply to the same player message."
        ),
        "inputSchema": {
            "type": "object",
            "properties": props,
            "required": ["mode"],
            "additionalProperties": False,
        },
    }


def _add_bot_tool() -> dict:
    return {
        "name": "add_bot",
        "description": (
            "Spawn another companion bot into the server (next free id by default)."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "id": {
                    "type": "string",
                    "minLength": 1,
                    "maxLength": BOT_MAX,
                    "description": (
                        "Optional bot id (e.g. 'mcbot2' or a folder under bots/)."
                    ),
                }
            },
            "additionalProperties": False,
        },
    }


def _remove_bot_tool() -> dict:
    return {
        "name": "remove_bot",
        "description": "Halt and remove a companion bot from the server.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "bot": {
                    "type": "string",
                    "minLength": 1,
                    "maxLength": BOT_MAX,
                    "description": "Bot id from list_bots to remove.",
                }
            },
            "required": ["bot"],
            "additionalProperties": False,
        },
    }


def _set_teams_tool() -> dict:
    return {
        "name": "set_teams",
        "description": (
            "Assign players and bots to named teams for team-scoped chat and live "
            "tactical coordination, or pass clear=true to clear active teams."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "teams": {
                    "type": "object",
                    "additionalProperties": {
                        "type": "array",
                        "items": {"type": "string"},
                    },
                    "description": "Map of team name to list of player/bot names.",
                },
                "arena": {"type": "string", "description": "Optional arena name."},
                "mode": {
                    "type": "string",
                    "description": "Optional mode (teams/waves/race).",
                },
                "clear": {
                    "type": "boolean",
                    "description": "True to clear active team assignments.",
                },
            },
            "additionalProperties": False,
        },
    }


def _tools(pinned_bot: str | None = None) -> list[dict]:
    tools = [
        {
            "name": tool["name"],
            "description": tool["description"],
            "inputSchema": _schema(tool, pinned_bot=pinned_bot),
        }
        for tool in companion_intents.tool_schemas()
    ]
    tools.extend(
        [
            _wait_job_tool(pinned_bot),
            _read_chat_tool(pinned_bot),
            _wait_events_tool(pinned_bot),
            _list_bots_tool(),
            _set_chat_mode_tool(pinned_bot),
        ]
    )
    if pinned_bot is None:
        tools.extend([_add_bot_tool(), _remove_bot_tool(), _set_teams_tool()])
    return tools


def _tool_result(value: dict) -> dict:
    return {
        "content": [{"type": "text", "text": json.dumps(value, separators=(",", ":"))}],
        "structuredContent": value,
        "isError": value.get("ok") is False,
    }


def _failure(message: str) -> dict:
    return _tool_result({"ok": False, "error": message})


def _as_int(value, name: str, low: int, high: int) -> int:
    if isinstance(value, float) and value.is_integer():
        value = int(value)
    if type(value) is not int or not low <= value <= high:
        raise ValueError(f"{name} must be an integer from {low} to {high}")
    return value


def _format_chat_message(event: dict) -> dict | None:
    kind = event.get("type")
    data = event.get("data") or {}
    base = {"seq": event.get("seq"), "at": event.get("at")}
    if event.get("bot") is not None:
        base["bot"] = event["bot"]
    if event.get("bot_name") is not None:
        base["bot_name"] = event["bot_name"]
    if kind == "chat_in":
        actor = data.get("actor") or {}
        source = actor.get("source")
        channel = data.get("channel") or ("ask" if source == "command" else "public")
        if channel == "team":
            msg_kind = "team_chat"
        elif channel == "bot_whisper":
            msg_kind = "bot_whisper"
        elif source == "bot" or channel == "bot":
            msg_kind = "bot_chat"
        elif source == "command" or channel == "ask":
            msg_kind = "ask"
        else:
            msg_kind = "player_chat"
        msg = {
            **base,
            "kind": msg_kind,
            "sender": actor.get("name") or source or "unknown",
            "text": data.get("text", ""),
            "channel": channel,
            "to": data.get("to"),
        }
        if actor.get("position") is not None:
            msg["position"] = actor["position"]
        if "addressed" in data:
            msg["addressed"] = data["addressed"]
        if data.get("from_bot") is not None:
            msg["from_bot"] = data["from_bot"]
        if data.get("team") is not None:
            msg["team"] = data["team"]
        return msg
    if kind == "chat_out":
        to = data.get("to")
        sender = event.get("bot_name") or data.get("bot_name") or "MCBot"
        if data.get("channel") == "team":
            # team_say: private to the bot's team, labelled like a teammate's line.
            msg = {
                **base,
                "kind": "team_chat",
                "sender": sender,
                "text": data.get("text", ""),
                "channel": "team",
                "to": to,
            }
            if data.get("team") is not None:
                msg["team"] = data["team"]
            return msg
        return {
            **base,
            "kind": "bot_speech",
            "sender": sender,
            "text": data.get("text", ""),
            "channel": "whisper" if to else "public",
            "to": to,
        }
    return None


class RuntimeClient:
    """An API client that re-reads the host's runtime file on every call, so the
    MCP server survives the host starting late or restarting on a new port."""

    def __init__(self, instance: str | None = None):
        self.instance = instance

    def _client(self):
        return companion_api.ApiClient.from_runtime(instance=self.instance)

    def call(self, intent, args=None, key=None, source="mcp", bot=None):
        return self._client().call(intent, args, key, source, bot=bot)

    def wait_job(self, job_id, wait=0.0, bot=None):
        return self._client().wait_job(job_id, wait, bot=bot)

    def events(self, after=0, wait=0.0, bot=None, types=None, limit=None):
        return self._client().events(
            after=after, wait=wait, bot=bot, types=types, limit=limit
        )

    def bots(self):
        return self._client().bots()

    def add_bot(self, bot_id=None):
        return self._client().add_bot(bot_id)

    def remove_bot(self, bot_id):
        return self._client().remove_bot(bot_id)

    def set_chat_mode(self, bot_id, mode):
        return self._client().set_chat_mode(bot_id, mode)

    def set_teams(self, teams, *, arena=None, mode=None, match_id=None):
        return self._client().set_teams(
            teams, arena=arena, mode=mode, match_id=match_id
        )

    def clear_teams(self, *, match_id=None):
        return self._client().clear_teams(match_id=match_id)


class Server:
    def __init__(
        self,
        client,
        stdin=None,
        stdout=None,
        *,
        bot: str | None = None,
        claim_chat: bool = False,
    ):
        self.client = client
        self.stdin = stdin if stdin is not None else sys.stdin
        self.stdout = stdout if stdout is not None else sys.stdout
        self.bot = bot
        self.claim_chat = bool(claim_chat)
        self._claimed = False
        self._claim_lock = threading.Lock()
        self._write_lock = threading.Lock()

    # -- chat claim lifecycle

    def _claim_target(self) -> str:
        return self.bot or "default"

    def _ensure_claimed(self) -> None:
        if not self.claim_chat:
            return
        with self._claim_lock:
            if self._claimed:
                return
            try:
                reply = self.client.set_chat_mode(self._claim_target(), "external")
                if isinstance(reply, dict) and reply.get("ok"):
                    self._claimed = True
            except ApiUnavailable:
                pass
            except Exception as error:
                _log(f"claim-chat failed: {type(error).__name__}: {error}")

    def _release_claim(self) -> None:
        with self._claim_lock:
            if not self._claimed:
                return
            self._claimed = False
        try:
            self.client.set_chat_mode(self._claim_target(), "talker")
        except Exception as error:
            _log(f"release-chat failed: {type(error).__name__}: {error}")

    # -- transport

    def serve(self) -> None:
        """Read until EOF; return once every request has been answered."""
        self._ensure_claimed()
        try:
            with ThreadPoolExecutor(
                CALL_WORKERS, thread_name_prefix="mcp-call"
            ) as pool:
                for line in self.stdin:
                    line = line.strip()
                    if not line:
                        continue
                    try:
                        message = json.loads(line)
                    except ValueError:
                        self._write(self._error(None, PARSE_ERROR, "Parse error"))
                        continue
                    if (
                        isinstance(message, dict)
                        and message.get("method") == "tools/call"
                    ):
                        pool.submit(lambda m=message: self._write(self.handle(m)))
                    else:
                        self._write(self.handle(message))
        finally:
            self._release_claim()

    def _write(self, response) -> None:
        if response is None:
            return
        line = json.dumps(response, separators=(",", ":")) + "\n"
        with self._write_lock:
            self.stdout.write(line)
            self.stdout.flush()

    # -- dispatch

    def handle(self, message):
        """The response for one message (or batch), None for notifications."""
        if isinstance(message, list):
            if not message:
                return self._error(None, INVALID_REQUEST, "Empty batch")
            responses = [r for r in map(self.handle, message) if r is not None]
            return responses or None
        if not isinstance(message, dict) or not isinstance(message.get("method"), str):
            return self._error(
                message.get("id") if isinstance(message, dict) else None,
                INVALID_REQUEST,
                "Invalid request",
            )
        method, request_id = message["method"], message.get("id")
        if "id" not in message:
            return None  # a notification: never answered
        params = message.get("params")
        try:
            result = self._dispatch(method, params)
        except _InvalidParams as error:
            return self._error(request_id, INVALID_PARAMS, str(error))
        except LookupError:
            return self._error(request_id, METHOD_NOT_FOUND, f"Unknown method {method}")
        except Exception as error:
            _log(f"{method} failed: {type(error).__name__}: {error}")
            return self._error(request_id, INTERNAL_ERROR, "Internal error")
        return {"jsonrpc": "2.0", "id": request_id, "result": result}

    def _dispatch(self, method: str, params):
        if method == "initialize":
            return self._initialize(params)
        if method == "ping":
            return {}
        if method == "tools/list":
            return {"tools": _tools(self.bot)}
        if method == "tools/call":
            return self._call_tool(params)
        raise LookupError(method)

    @staticmethod
    def _error(request_id, code: int, message: str) -> dict:
        return {
            "jsonrpc": "2.0",
            "id": request_id,
            "error": {"code": code, "message": message},
        }

    # -- methods

    def _initialize(self, params) -> dict:
        asked = params.get("protocolVersion") if isinstance(params, dict) else None
        version = asked if asked in PROTOCOL_VERSIONS else PROTOCOL_VERSIONS[0]
        return {
            "protocolVersion": version,
            "capabilities": {"tools": {"listChanged": False}},
            "serverInfo": {"name": SERVER_NAME, "version": _version()},
            "instructions": _instructions(self.bot),
        }

    def _active_tool_names(self) -> set[str]:
        return {tool["name"] for tool in _tools(self.bot)}

    def _extract_bot(self, arguments: dict) -> tuple[str | None, dict]:
        """Resolve the target bot and return ``(bot, remaining_args)``."""
        if self.bot is not None:
            return self.bot, arguments
        if "bot" not in arguments:
            return None, arguments
        arguments = dict(arguments)
        target = arguments.pop("bot")
        if not isinstance(target, str) or not 1 <= len(target) <= BOT_MAX:
            raise ValueError(f"bot must be a string of 1 to {BOT_MAX} characters")
        return target, arguments

    def _call_tool(self, params) -> dict:
        if not isinstance(params, dict) or not isinstance(params.get("name"), str):
            raise _InvalidParams("tools/call needs a tool name")
        name, arguments = params["name"], params.get("arguments")
        if arguments is None:
            arguments = {}
        if not isinstance(arguments, dict):
            raise _InvalidParams("arguments must be an object")
        if name not in self._active_tool_names():
            raise _InvalidParams(f"Unknown tool {name!r}")
        self._ensure_claimed()
        try:
            if name == "wait_job":
                return self._wait_job(arguments)
            if name == "read_chat":
                return self._read_chat(arguments)
            if name == "wait_events":
                return self._wait_events(arguments)
            if name == "list_bots":
                return self._list_bots(arguments)
            if name == "add_bot":
                return self._add_bot(arguments)
            if name == "remove_bot":
                return self._remove_bot(arguments)
            if name == "set_chat_mode":
                return self._set_chat_mode(arguments)
            if name == "set_teams":
                return self._set_teams(arguments)
            return self._call_intent(name, arguments)
        except ValueError as error:
            return _failure(str(error))
        except ApiUnavailable as error:
            return _failure(str(error))

    def _call_intent(self, name: str, arguments: dict) -> dict:
        bot, arguments = self._extract_bot(arguments)
        key = None
        if name in companion_intents.JOB_INTENTS and "key" in arguments:
            arguments = dict(arguments)
            key = arguments.pop("key")
            if not isinstance(key, str) or not 1 <= len(key) <= KEY_MAX:
                return _failure(f"key must be a string of 1 to {KEY_MAX} characters")
        return _tool_result(self.client.call(name, arguments, key, bot=bot))

    def _wait_job(self, arguments: dict) -> dict:
        bot, arguments = self._extract_bot(arguments)
        extra = sorted(set(arguments) - {"job_id", "timeout_s"})
        if extra:
            return _failure(f"Unknown argument {extra[0]!r} for wait_job")
        job_id = arguments.get("job_id")
        if not isinstance(job_id, str) or not job_id:
            return _failure("job_id must be the id string a job tool returned")
        timeout = _as_int(
            arguments.get("timeout_s", WAIT_DEFAULT_S), "timeout_s", 1, WAIT_MAX_S
        )
        job = self.client.wait_job(job_id, timeout, bot=bot)
        if job is None:
            return _failure(f"Unknown job {job_id!r}; check status for current jobs")
        return _tool_result({"ok": True, "result": {"job": job}})

    def _read_chat(self, arguments: dict) -> dict:
        bot, arguments = self._extract_bot(arguments)
        extra = sorted(
            set(arguments) - {"after", "wait_s", "limit", "include_bot_speech"}
        )
        if extra:
            return _failure(f"Unknown argument {extra[0]!r} for read_chat")
        after = _as_int(arguments.get("after", 0), "after", 0, 10**9)
        wait_s = _as_int(arguments.get("wait_s", 0), "wait_s", 0, WAIT_MAX_S)
        limit = _as_int(
            arguments.get("limit", CHAT_LIMIT_DEFAULT), "limit", 1, CHAT_LIMIT_MAX
        )
        include_speech = arguments.get("include_bot_speech", True)
        if type(include_speech) is not bool:
            return _failure("include_bot_speech must be true or false")
        types = ("chat_in", "chat_out") if include_speech else ("chat_in",)
        data = self.client.events(
            after=after, wait=wait_s, bot=bot, types=types, limit=limit
        )
        messages = [
            msg
            for event in (data.get("events") or [])
            if (msg := _format_chat_message(event)) is not None
        ]
        return _tool_result(
            {
                "ok": True,
                "result": {
                    "latest": data.get("latest", after),
                    "messages": messages,
                },
            }
        )

    def _wait_events(self, arguments: dict) -> dict:
        bot, arguments = self._extract_bot(arguments)
        extra = sorted(set(arguments) - {"after", "timeout_s", "types", "limit"})
        if extra:
            return _failure(f"Unknown argument {extra[0]!r} for wait_events")
        after = _as_int(arguments.get("after", 0), "after", 0, 10**9)
        timeout = _as_int(
            arguments.get("timeout_s", WAIT_DEFAULT_S), "timeout_s", 1, WAIT_MAX_S
        )
        raw_types = arguments.get("types")
        types = None
        if raw_types is not None:
            if not isinstance(raw_types, list) or not all(
                isinstance(item, str) for item in raw_types
            ):
                return _failure("types must be a list of event type names")
            bad = [item for item in raw_types if item not in EVENT_TYPES]
            if bad:
                allowed = ", ".join(EVENT_TYPES)
                return _failure(f"Unknown event type {bad[0]!r}; use one of {allowed}")
            types = tuple(raw_types)
        limit = arguments.get("limit")
        if limit is not None:
            limit = _as_int(limit, "limit", 1, CHAT_LIMIT_MAX)
        data = self.client.events(
            after=after, wait=timeout, bot=bot, types=types, limit=limit
        )
        return _tool_result({"ok": True, "result": data})

    def _list_bots(self, arguments: dict) -> dict:
        if arguments:
            extra = sorted(arguments)[0]
            return _failure(f"Unknown argument {extra!r} for list_bots")
        return _tool_result({"ok": True, "result": {"bots": self.client.bots()}})

    def _add_bot(self, arguments: dict) -> dict:
        extra = sorted(set(arguments) - {"id"})
        if extra:
            return _failure(f"Unknown argument {extra[0]!r} for add_bot")
        bot_id = arguments.get("id")
        if bot_id is not None and (
            not isinstance(bot_id, str) or not 1 <= len(bot_id) <= BOT_MAX
        ):
            return _failure(f"id must be a string of 1 to {BOT_MAX} characters")
        return _tool_result(self.client.add_bot(bot_id))

    def _remove_bot(self, arguments: dict) -> dict:
        extra = sorted(set(arguments) - {"bot"})
        if extra:
            return _failure(f"Unknown argument {extra[0]!r} for remove_bot")
        bot_id = arguments.get("bot")
        if not isinstance(bot_id, str) or not 1 <= len(bot_id) <= BOT_MAX:
            return _failure(f"bot must be a string of 1 to {BOT_MAX} characters")
        return _tool_result(self.client.remove_bot(bot_id))

    def _set_chat_mode(self, arguments: dict) -> dict:
        bot, arguments = self._extract_bot(arguments)
        extra = sorted(set(arguments) - {"mode"})
        if extra:
            return _failure(f"Unknown argument {extra[0]!r} for set_chat_mode")
        mode = arguments.get("mode")
        if not isinstance(mode, str) or mode not in CHAT_MODES:
            return _failure(f"mode must be one of {', '.join(CHAT_MODES)}")
        target = bot
        if target is None:
            bots = self.client.bots()
            target = bots[0]["id"] if bots else "default"
        return _tool_result(self.client.set_chat_mode(target, mode))

    def _set_teams(self, arguments: dict) -> dict:
        extra = sorted(set(arguments) - {"teams", "arena", "mode", "clear"})
        if extra:
            return _failure(f"Unknown argument {extra[0]!r} for set_teams")
        if arguments.get("clear") is True:
            return _tool_result(self.client.clear_teams())
        teams = arguments.get("teams")
        if not isinstance(teams, dict) or not teams:
            return _failure(
                "teams must be a non-empty map of team name to member names"
            )
        arena = arguments.get("arena")
        mode = arguments.get("mode")
        if arena is not None and not isinstance(arena, str):
            return _failure("arena must be a string")
        if mode is not None and not isinstance(mode, str):
            return _failure("mode must be a string")
        return _tool_result(self.client.set_teams(teams, arena=arena, mode=mode))


def _env_truthy(name: str) -> bool:
    return os.environ.get(name, "").strip().lower() in ("1", "true", "yes", "on")


def parse_args(argv=None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        prog="mcb-mcp",
        description="MCP stdio server for MCB companion bots.",
    )
    parser.add_argument(
        "--instance",
        default=os.environ.get("MCLAB_INSTANCE") or None,
        help=(
            "Server instance name ('play' or 'arena'; default: MCLAB_INSTANCE or "
            "'play')."
        ),
    )
    parser.add_argument(
        "--bot",
        default=os.environ.get("MCB_BOT") or None,
        help="Pin this MCP server to a single bot id (omit for fleet mode).",
    )
    parser.add_argument(
        "--claim-chat",
        action="store_true",
        default=_env_truthy("MCB_CLAIM_CHAT"),
        help="Set the target bot's chat_mode to 'external' while this MCP server runs.",
    )
    return parser.parse_args(argv)


def main(argv=None) -> int:
    opts = parse_args(argv)
    try:
        Server(
            RuntimeClient(instance=opts.instance),
            bot=opts.bot,
            claim_chat=opts.claim_chat,
        ).serve()
    except KeyboardInterrupt:
        pass
    return 0


if __name__ == "__main__":
    sys.exit(main())
