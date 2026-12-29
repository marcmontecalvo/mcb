"""The host's line to the mod's order desk: ``POST /order`` on the body bridge.

The mod decides who may order what, checks the arguments, runs the order and keeps the
record of every job (mcb-core/orders/API.md). Here only the request goes out and the
answer comes back.
"""

import http.client
import json

UNREACHABLE = "The game server does not answer; try again in a moment"


def bridge_post(path, *, port=None, token=None, timeout=10.0):
    """``post(payload)`` to the body bridge, giving the parsed answer; raises OSError
    when it is not taken. ``port`` and ``token`` are read on every call, so a restarted
    server (new token) is followed; by default the instance's config and supervisor
    state."""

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
                path,
                body=json.dumps(payload, default=str).encode(),
                headers={
                    "Authorization": "Bearer " + token(),
                    "Content-Type": "application/json",
                },
            )
            response = connection.getresponse()
            data = response.read()
        except http.client.HTTPException as error:
            raise OSError(f"{path}: {type(error).__name__}") from None
        finally:
            connection.close()
        if not 200 <= response.status < 300:
            raise OSError(f"{path}: HTTP {response.status}")
        try:
            return json.loads(data)
        except ValueError:
            raise OSError(f"{path}: the answer is not JSON") from None

    return post


def order_line(**kwargs):
    """``order(bot, intent, args, actor, key)`` -> the desk's ``{"ok", ...}``. It never
    raises: a server that does not answer is an ``ok: False`` too."""
    post = bridge_post("/order", **kwargs)

    def order(bot, intent, args, actor, key=None):
        payload = {"bot": bot, "intent": intent, "args": args or {}}
        payload |= {"actor": actor.to_dict(), "key": key}
        try:
            return post(payload)
        except (OSError, KeyError, ValueError):  # down, or on its way up
            return {"ok": False, "error": UNREACHABLE}

    return order
