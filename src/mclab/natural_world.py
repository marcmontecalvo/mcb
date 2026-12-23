"""A saved generated world in place of the flat lab world, for one run.

The server is pointed at the natural world by temporarily editing server.properties,
and the lab settings are always restored. Each run starts from the same snapshot.
"""

import shutil
import time
from contextlib import contextmanager

from mclab import server
from mclab.paths import INSTANCE_RUNTIME, RUNTIME, SERVER
from mclab.recorded_bridge import terminal_event

PROPERTIES = SERVER / "server.properties"
# Per instance: another server's backup would put its port and world into this one.
BACKUP = INSTANCE_RUNTIME / "lab-server.properties.bak"
SNAPSHOTS = RUNTIME / "natural"
POLL_SECONDS = 0.25
WAIT_POLL_SECONDS = 0.5


def level(seed: int) -> str:
    return f"natural-{seed}"


def set_properties(text: str, values: dict) -> str:
    lines = text.splitlines()
    for key, value in values.items():
        lines = [
            f"{key}={value}" if line.startswith(key + "=") else line for line in lines
        ]
    return "\n".join(lines) + "\n"


def wait_state(wanted: set[str], timeout: float) -> None:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if server.status()["state"] in wanted:
            return
        time.sleep(WAIT_POLL_SECONDS)
    raise TimeoutError(f"Server did not reach {wanted}")


def stop() -> None:
    server.stop()
    wait_state({"stopped", "exited"}, 120)


def start() -> None:
    server.start()
    wait_state({"running"}, 300)


def restore_lab() -> bool:
    """Put back the lab properties a killed natural run left switched (server stopped
    first). True when there was something to restore."""
    if not BACKUP.exists():
        return False
    stop()
    PROPERTIES.write_text(BACKUP.read_text())
    BACKUP.unlink()
    return True


@contextmanager
def natural_world(seed: int):
    """Point the stopped server at the natural world; always restore the lab world."""
    stop()
    restore_lab()  # a killed run cannot restore the lab itself: its backup outlives it
    original = PROPERTIES.read_text()
    BACKUP.write_text(original)
    values = {
        "level-name": level(seed),
        "level-type": "minecraft\\:normal",
        "level-seed": str(seed),
    }
    PROPERTIES.write_text(set_properties(original, values))
    try:
        yield
    finally:
        stop()
        PROPERTIES.write_text(original)
        BACKUP.unlink(missing_ok=True)


def restore(seed: int, *, stopped: bool = False) -> None:
    """Replace the played world with a fresh copy of its snapshot; server started."""
    if not stopped:
        stop()
    live = SERVER / level(seed)
    if live.exists():
        shutil.rmtree(live)
    shutil.copytree(SNAPSHOTS / level(seed), live)
    start()


def wait_terminal(client, timeout: float) -> dict:
    """The lab's terminal event of an attempt that has no bot body (a person's)."""
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        # No heartbeat: heartbeat is a body op, and the lab watches none for these
        # sessions; each was rejected.
        client.state(heartbeat=False)
        terminal = terminal_event(client)
        if terminal is not None:
            return terminal
        time.sleep(POLL_SECONDS)
    raise TimeoutError("Natural attempt exceeded its wall-clock deadline")
