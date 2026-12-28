"""The chat backends of ``config/backends.json``: which model a bot talks with. The
requests themselves are the mod's (``mcb-core/chat``). Docs: COMPANION.md, "Chat".
"""

from mclab.paths import ROOT, read_json

CONFIG = ROOT / "config/backends.json"
EFFORTS = {"none", "minimal", "low", "medium", "high"}


class ChatError(Exception):
    """A chat backend cannot be used. The message is safe to show: it holds no key."""


def chat_url(spec: dict) -> str:
    return spec["root"].rstrip("/") + "/chat/completions"


def backend_spec(name, *, config_path=None) -> dict:
    """The chat backend ``name`` of config/backends.json (the credential is only named
    there, by ``key_env``), or ``ChatError`` saying why it cannot be used."""
    try:
        specs = read_json(config_path or CONFIG)["backends"]
    except (OSError, ValueError, KeyError):
        raise ChatError("backend config unreadable") from None
    spec = next((s for s in specs if s.get("name") == name), None)
    if spec is None:
        raise ChatError(f"unknown backend {name!r}")
    if not spec.get("enabled", True):
        raise ChatError(f"backend {name!r} is disabled")
    if spec.get("kind") != "chat":
        raise ChatError(f"backend {name!r} is not a chat backend")
    effort = spec.get("reasoning_effort")
    if effort is not None and effort not in EFFORTS:
        raise ChatError("unsupported reasoning_effort")
    return spec
