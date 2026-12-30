# ruff: noqa: E501
"""Commands to the server of ``MCLAB_INSTANCE``, which has to have ``enable-rcon=true`` in its server.properties."""

import socket
import struct
import sys

from mclab.paths import SERVER


class Rcon:
    def __init__(self, timeout: float = 600, within: str | None = None):
        """``within``: the dimension that commands are for, ``minecraft:the_nether``; None is the overworld."""
        self.within = None
        lines = (SERVER / "server.properties").read_text().splitlines()
        values = dict(one.split("=", 1) for one in lines if "=" in one)
        self.sock = socket.create_connection(
            (values["server-ip"], int(values["rcon.port"])), timeout
        )
        self._send(3, values["rcon.password"])
        if self._receive()[0] == -1:
            raise PermissionError("the server refused the password")
        self.within = within

    def _send(self, kind: int, text: str) -> None:
        body = struct.pack("<ii", 7, kind) + text.encode() + b"\0\0"
        self.sock.sendall(struct.pack("<i", len(body)) + body)

    def _take(self, count: int) -> bytes:
        out = b""
        while len(out) < count:
            more = self.sock.recv(count - len(out))
            if not more:
                raise ConnectionError("the server closed the connection")
            out += more
        return out

    def _receive(self) -> tuple[int, str]:
        size = struct.unpack("<i", self._take(4))[0]
        data = self._take(size)
        return struct.unpack("<i", data[:4])[0], data[8:-2].decode()

    def __call__(self, command: str) -> str:
        if self.within:
            command = f"execute in {self.within} run {command}"
        self._send(2, command)
        return self._receive()[1]


if __name__ == "__main__":
    rcon = Rcon()
    for one in sys.argv[1:]:
        print(rcon(one))
