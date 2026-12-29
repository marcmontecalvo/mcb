"""A scripted meddler for a live build (``run-build.py --disturb SEED``): while the crew
builds, blocks of the house go missing, others turn into cobblestone, and cobblestone
stands where the drawing has air, as when a person builds along carelessly. The job must
still end with every block right.

It keeps off site prep and off the last tenth of the build (an edit after the crew's
last look would be the runner's fault, not the crew's), and does nothing within two
blocks of a body: a block put into a body is not something a player can do.
"""

import random
import time
from collections import Counter
from collections.abc import Callable

from mclab.build_plan import AIR, Template
from mclab.schematic import parse_state

COBBLE = "minecraft:cobblestone"
KINDS = ("broken", "wrong", "in the way")
SPARES = (
    3  # only the commonest plain blocks are taken away: the chests hold more of them
)
SAMPLE = 200  # cells read for each edit
REACH = 24  # the lab reads cells this far from a point (LabKit.MAX_RADIUS)
NEAR = 2


class Disturber:
    """``edit(at=…, place=…, probe=…)`` is the lab's kit op, ``bodies()`` where the crew
    stands. Call it with the job's state, as often as you like."""

    def __init__(
        self,
        template: Template,
        seed: int,
        edit: Callable[..., dict],
        bodies: Callable[[], list],
        *,
        edits: int = 40,
        every: float = 8.0,
        clock: Callable[[], float] = time.monotonic,
    ):
        self.random = random.Random(seed)
        self.edit, self.bodies, self.clock = edit, bodies, clock
        self.edits, self.every = edits, every
        self.log: list[dict] = []
        self.due: float | None = None
        low = [min(c[i] for c in template.cells) for i in range(3)]
        high = [max(c[i] for c in template.cells) for i in range(3)]
        self.at = [(a + b) // 2 for a, b in zip(low, high, strict=True)]
        plain = Counter(s for s in template.cells.values() if self._plain(s))
        self.spares = [s for s, _ in plain.most_common(SPARES)]
        self.cells = {
            cell: state
            for cell, state in sorted(template.cells.items())
            if (state in self.spares or state in AIR)
            and all(abs(cell[i] - self.at[i]) <= REACH for i in (0, 2))
        }

    @staticmethod
    def _plain(state: str) -> bool:
        """A whole block that is its own item: it has no states to get wrong."""
        return state not in AIR | {COBBLE} and not parse_state(state)[1]

    def spare(self) -> dict[str, int]:
        """What the chests need on top: every edit may cost one of any of them."""
        return dict.fromkeys(self.spares, self.edits)

    def __call__(self, state: dict) -> None:
        now = self.clock()
        if self.due is None:
            self.due = now + self.every
        total = state.get("total") or 0
        if (
            now < self.due
            or len(self.log) >= self.edits
            or state.get("phase") not in ("structure", "details")
            or (state.get("done") or 0) > 0.9 * total
        ):
            return
        self.due = now + self.every
        cells = self.random.sample(list(self.cells), min(SAMPLE, len(self.cells)))
        found = self.edit(at=self.at, probe=[self._offset(c) for c in cells])["probed"]
        bodies = self.bodies()
        first = len(self.log) % len(KINDS)
        # with nothing standing yet there is nothing to break: another kind has its turn
        for kind in KINDS[first:] + KINDS[:first]:
            for cell, there in zip(cells, found, strict=True):
                if self._fits(kind, self.cells[cell], there) and not self._near(
                    cell, bodies
                ):
                    block = "minecraft:air" if kind == "broken" else COBBLE
                    place = [{"offset": self._offset(cell), "state": block}]
                    self.edit(at=self.at, place=place)
                    self.log.append({"kind": kind, "cell": list(cell), "was": there})
                    return

    def _offset(self, cell) -> list[int]:
        return [c - a for c, a in zip(cell, self.at, strict=True)]

    @staticmethod
    def _fits(kind: str, target: str, there: str) -> bool:
        if kind == "in the way":
            return target in AIR and there in AIR
        return target not in AIR and there == target

    @staticmethod
    def _near(cell, bodies) -> bool:
        return any(
            abs(cell[0] + 0.5 - b[0]) <= NEAR + 0.5
            and abs(cell[2] + 0.5 - b[2]) <= NEAR + 0.5
            and -NEAR - 1 <= cell[1] - b[1] <= NEAR + 2
            for b in bodies
        )
