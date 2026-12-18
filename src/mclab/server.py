"""Local server lifecycle; supervisor and Minecraft each bind loopback (Minecraft's
game port also the LAN when the instance config says ``"lan": true``)."""

import json
import os
import secrets
import socket
import struct
import subprocess
import sys
import time
import urllib.error
import urllib.request

from mclab import logrotate
from mclab.bootstrap import java
from mclab.paths import (
    INSTANCE,
    ROOT,
    SERVER,
    config,
    config_ports,
    game_bind,
    read_json,
    write_json,
)
from mclab.paths import (
    INSTANCE_RUNTIME as RUNTIME,  # this instance's runtime files
)

STATE = INSTANCE.state
SUPERVISOR_LOG = INSTANCE.supervisor_log


def port_free(port: int) -> bool:
    try:
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", port))
        return True
    except OSError:
        return False


def control(operation: str, timeout: float = 3) -> dict:
    state = read_json(STATE)
    request = urllib.request.Request(
        f"http://127.0.0.1:{state['port']}/{operation}",
        method="POST" if operation == "stop" else "GET",
        headers={"Authorization": "Bearer " + state["token"]},
        data=b"" if operation == "stop" else None,
    )
    with urllib.request.urlopen(request, timeout=timeout) as response:
        return json.load(response)


def pid_alive(pid: int) -> bool:
    if os.name != "nt":
        try:
            os.kill(pid, 0)
        except ProcessLookupError:
            return False
        except PermissionError:
            return True
        return True
    import ctypes

    kernel = ctypes.windll.kernel32
    kernel.OpenProcess.restype = ctypes.c_void_p
    handle = kernel.OpenProcess(0x1000, False, pid)  # QUERY_LIMITED_INFORMATION
    if not handle:
        return False
    code = ctypes.c_ulong()
    ok = kernel.GetExitCodeProcess(ctypes.c_void_p(handle), ctypes.byref(code))
    kernel.CloseHandle(ctypes.c_void_p(handle))
    return bool(ok) and code.value == 259  # STILL_ACTIVE


def status() -> dict:
    if not STATE.exists():
        return {"state": "stopped"}
    try:
        return control("status")
    except (OSError, ValueError, urllib.error.URLError):
        try:
            pid = read_json(STATE).get("pid")
        except (OSError, ValueError):  # the supervisor removed it as we looked
            return {"state": "stopped"}
        if isinstance(pid, int) and not pid_alive(pid):
            return {"state": "stopped", "detail": "supervisor process is gone"}
        return {"state": "unreachable", "detail": f"Inspect {INSTANCE.console_log}"}


def _spawn_detached(output) -> subprocess.Popen:
    """Start the supervisor outside the caller's process group and job, so killing
    the script (Ctrl+C, TaskStop, a dashboard Kill) does not take the lab down."""
    command = [sys.executable, "-m", "mclab.supervisor"]
    options = {
        "cwd": ROOT,
        "stdin": subprocess.DEVNULL,
        "stdout": output,
        "stderr": output,
    }
    if os.name != "nt":
        return subprocess.Popen(command, start_new_session=True, **options)
    flags = subprocess.CREATE_NEW_PROCESS_GROUP | subprocess.DETACHED_PROCESS
    try:  # leave a kill-on-close job when the job allows breakaway
        return subprocess.Popen(
            command,
            creationflags=flags | subprocess.CREATE_BREAKAWAY_FROM_JOB,
            **options,
        )
    except OSError:
        return subprocess.Popen(command, creationflags=flags, **options)


PORT_WAIT_S = 30.0  # seconds a just-stopped server may keep its ports


def assert_stopped() -> None:
    if status()["state"] not in {"stopped", "exited"}:
        raise RuntimeError("Stop the lab server before replacing runtime/course files")


def start(accept_eula: bool = False) -> dict:
    # Exclusive admission prevents concurrent CLI launches orphaning a JVM.
    RUNTIME.mkdir(parents=True, exist_ok=True)
    launch_lock = RUNTIME / "launch.lock"
    try:
        handle = launch_lock.open("x")
    except FileExistsError as error:
        raise RuntimeError(
            f"Another launch is in progress; inspect {launch_lock}"
        ) from error
    try:
        with handle:
            handle.write(str(os.getpid()))
            return _start(accept_eula)
    finally:
        launch_lock.unlink(missing_ok=True)


def _start(accept_eula: bool = False) -> dict:
    assert_stopped()
    stop_orphans()
    settings = config()
    for key in config_ports(settings):
        # A server stopped a moment ago may hold its ports a few seconds more:
        # run 20261117T184243178083Z lost its summary switching back to the
        # operator world ("Port 25575 is in use").
        deadline = time.monotonic() + PORT_WAIT_S
        while not port_free(settings[key]):
            if time.monotonic() >= deadline:
                raise RuntimeError(
                    f"Port {settings[key]} is in use; no process was stopped"
                )
            time.sleep(0.5)
    java()
    if not (SERVER / "fabric-server-launch.jar").exists():
        raise RuntimeError("Run mclab bootstrap first")
    eula = SERVER / "eula.txt"
    if accept_eula:
        eula.write_text("# Accepted explicitly by the operator.\neula=true\n")
    if not eula.exists() or "eula=true" not in eula.read_text().splitlines():
        raise RuntimeError(
            "Accept Minecraft's EULA, then use server start --accept-eula"
        )
    # Refuse drift rather than overwrite an operator's properties.
    properties = dict(
        line.split("=", 1)
        for line in (SERVER / "server.properties").read_text().splitlines()
        if "=" in line and not line.startswith("#")
    )
    # With "lan" the game port listens on every interface (an empty server-ip).
    bind, port = game_bind(settings), str(settings["game_port"])
    if properties.get("server-ip") != bind or properties.get("server-port") != port:
        raise RuntimeError(
            f"Server properties host/port differ from {INSTANCE.config_file}: set "
            f"server-ip={bind} and server-port={port} in {SERVER / 'server.properties'}"
        )
    if properties.get("pause-when-empty-seconds") != "-1":
        raise RuntimeError("Set pause-when-empty-seconds=-1 in lab server.properties")
    token = secrets.token_urlsafe(32)
    write_json(
        STATE,
        {
            "port": settings["supervisor_port"],
            "token": token,
            "launch_id": secrets.token_hex(16),
        },
    )
    logfile = SUPERVISOR_LOG
    logrotate.rotate(logfile)
    for attempt in range(4):
        with logfile.open("ab") as output:
            proc = _spawn_detached(output)
        # Record the pid per attempt: a console-killed supervisor never reaches
        # its teardown, so status() needs this pid to call the stale file dead.
        write_json(STATE, {**read_json(STATE), "pid": proc.pid})
        for _ in range(100):
            current = status()
            if current["state"] in {"starting", "running"}:
                return current
            code = proc.poll()
            if code is not None and code not in (0xC000013A, -1073741510):
                raise RuntimeError(f"Supervisor exited ({code:#x}); inspect {logfile}")
            if code is not None and attempt == 3:
                raise RuntimeError(
                    f"Supervisor kept exiting on console events ({code:#x}); "
                    f"inspect {logfile}"
                )
            time.sleep(0.1)
        # A console control event aimed at a sibling teardown can kill the fresh
        # supervisor before it writes anything (0xC000013A, no log line, dead pid);
        # its successor starts clean.
        if proc.poll() is None:
            break
        time.sleep(1.0)
    for _ in range(100):
        current = status()
        if current["state"] in {"starting", "running"}:
            return current
        time.sleep(0.1)
    raise RuntimeError(f"Supervisor did not respond; inspect {logfile}")


LAUNCH_FLAG = "-Dmclab.launch_id="
INSTANCE_FLAG = "-Dmclab.instance="


def instance_flag(name: str) -> list[str]:
    """JVM argument naming a non-lab instance; the lab's command line is unchanged."""
    return [] if name == "lab" else [f"{INSTANCE_FLAG}{name}"]


def _is_ours(args: str) -> bool:
    """A JVM belongs to this instance: the lab has no instance flag, others do."""
    if INSTANCE.name == "lab":
        return INSTANCE_FLAG not in args
    return f"{INSTANCE_FLAG}{INSTANCE.name}" in args.split()


def orphans() -> list[int]:
    """Lab server JVMs still running with no supervisor. A supervisor that dies
    leaves its java behind, holding the lab's ports: the next start then failed
    with "Port 25575 is in use" (session 20261117T195808-cb0ef232)."""
    if os.name == "nt":
        query = (
            "Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | "
            'ForEach-Object { "$($_.ProcessId)`t$($_.CommandLine)" }'
        )
        command = ["powershell", "-NoProfile", "-Command", query]
    else:
        command = ["ps", "-eo", "pid=,args="]
    try:
        out = subprocess.run(
            command, capture_output=True, text=True, timeout=30, check=False
        ).stdout
    except (OSError, subprocess.TimeoutExpired):
        return []
    pids = []
    for line in out.splitlines():
        pid, _, args = line.strip().partition("\t" if os.name == "nt" else " ")
        if (
            LAUNCH_FLAG in args
            and _is_ours(args)
            and pid.isdigit()
            and int(pid) != os.getpid()
        ):
            pids.append(int(pid))
    return pids


def stop_orphans() -> list[int]:
    """Kill lab JVMs left without a supervisor; only called once status() says
    the supervisor is gone, so a running lab is never touched."""
    killed = []
    for pid in orphans():
        if os.name == "nt":
            subprocess.run(
                ["taskkill", "/PID", str(pid), "/T", "/F"],
                capture_output=True,
                check=False,
            )
        else:
            try:
                os.kill(pid, 9)
            except ProcessLookupError:
                continue
        killed.append(pid)
    return killed


def stop() -> dict:
    current = status()
    if current["state"] in {"stopped", "exited"}:
        killed = stop_orphans()
        return {**current, "orphans_stopped": killed} if killed else current
    return control("stop")


def varint(value: int) -> bytes:
    result = bytearray()
    while True:
        part = value & 0x7F
        value >>= 7
        result.append(part | (0x80 if value else 0))
        if not value:
            return bytes(result)


def receive(sock: socket.socket, count: int) -> bytes:
    output = bytearray()
    while len(output) < count:
        part = sock.recv(count - len(output))
        if not part:
            raise OSError("Connection closed")
        output.extend(part)
    return bytes(output)


def read_varint(sock: socket.socket) -> int:
    value = 0
    for position in range(5):
        part = receive(sock, 1)[0]
        value |= (part & 0x7F) << (7 * position)
        if not part & 0x80:
            return value
    raise ValueError("Oversize protocol VarInt")


def minecraft_status(port: int) -> dict:
    host = b"localhost"
    handshake = b"\x00" + varint(777) + varint(len(host)) + host
    handshake += struct.pack(">H", port) + b"\x01"
    with socket.create_connection(("127.0.0.1", port), timeout=2) as sock:
        sock.sendall(varint(len(handshake)) + handshake + b"\x01\x00")
        length = read_varint(sock)
        if not 1 <= length <= 1048576 or read_varint(sock) != 0:
            raise ValueError("Invalid Minecraft status packet")
        size = read_varint(sock)
        if not 0 < size <= length:
            raise ValueError("Invalid Minecraft status payload")
        return json.loads(receive(sock, size))
