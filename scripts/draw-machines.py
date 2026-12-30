# ruff: noqa: E501
"""Writes the small machines on which bots prove that they can judge one (docs/REDSTONE.md, "What a machine is for").

    uv run --locked python scripts/draw-machines.py [NAME ...]

They are our own designs, made for these tests: each is drawn here cell by cell and written to
``mcb-lab/src/gametest/resources/machines/<name>.build.json``, where the GameTests and ``live-build.py`` find it.
"""

import base64
import gzip
import json
import struct
import sys

from mclab.paths import ROOT

OUT = ROOT / "mcb-lab" / "src" / "gametest" / "resources" / "machines"
WAYS = {"north": (0, -1), "east": (1, 0), "south": (0, 1), "west": (-1, 0)}
BACK = {"north": "south", "south": "north", "east": "west", "west": "east"}
STONE = "smooth_stone"


class Drawing:
    def __init__(self) -> None:
        self.cells: dict[tuple, str] = {}
        self.slots: dict[tuple, list] = {}
        self.carts: dict[tuple, str] = {}
        self.power: dict[tuple, int] = {}
        self.animals: list[tuple] = []
        self.spawns: dict[tuple, str] = {}

    def put(self, x: int, y: int, z: int, state: str, *slots: tuple) -> None:
        if (x, y, z) in self.cells:
            raise ValueError(f"{x} {y} {z} is {self.cells[x, y, z]}, not {state}")
        self.cells[x, y, z] = state
        if slots:
            self.slots[x, y, z] = list(slots)

    def stone(self, *cells: tuple) -> None:
        for cell in cells:
            self.put(*cell, STONE)

    def dust(self, *cells: tuple) -> None:
        """Each on a stone of its own where nothing is under it yet."""
        for x, y, z in cells:
            self.put(x, y, z, "redstone_wire")
            self.under(x, y, z)

    def lit(self, power: int, *cells: tuple) -> None:
        """The machine at rest has power on this dust, one less in each cell after the first."""
        for i, cell in enumerate(cells):
            self.power[cell] = power - i

    def under(self, x: int, y: int, z: int) -> None:
        self.cells.setdefault((x, y - 1, z), STONE)

    def repeater(self, x: int, y: int, z: int, to: str, delay: int = 1, on: bool = False) -> None:  # fmt: skip
        self.put(x, y, z, f"repeater[delay={delay},facing={BACK[to]},locked=false,powered={str(on).lower()}]")  # fmt: skip
        self.under(x, y, z)

    def comparator(self, x: int, y: int, z: int, to: str, mode: str = "compare") -> None:  # fmt: skip
        self.put(x, y, z, f"comparator[facing={BACK[to]},mode={mode},powered=false]")
        self.under(x, y, z)

    def hopper(self, x: int, y: int, z: int, to: str) -> None:
        self.put(x, y, z, f"hopper[enabled=true,facing={to}]")

    def chest(self, x: int, y: int, z: int, facing: str = "north") -> None:
        self.put(x, y, z, f"chest[facing={facing},type=single,waterlogged=false]")

    def barrel(self, x: int, y: int, z: int, facing: str = "north") -> None:
        self.put(x, y, z, f"barrel[facing={facing},open=false]")

    def lives(self, kind: str, *cells: tuple) -> None:
        self.animals += [(cell, kind) for cell in cells]

    def spawner(self, x: int, y: int, z: int, kind: str) -> None:
        self.put(x, y, z, "spawner")
        self.spawns[x, y, z] = f"minecraft:{kind}"

    def _name(self, x: int, y: int, z: int) -> str:
        return self.cells.get((x, y, z), "air").partition("[")[0]

    def _wire(self, x: int, y: int, z: int) -> str:
        """The state dust takes by itself."""
        sides = {}
        for way, (dx, dz) in WAYS.items():
            near = self.cells.get((x + dx, y, z + dz), "air")
            name = near.partition("[")[0]
            solid = name in (STONE, "glass")
            linked = name in ("redstone_wire", "comparator", "redstone_torch", "redstone_wall_torch", "lever", "redstone_block", "detector_rail")  # fmt: skip
            linked |= name == "repeater" and (f"facing={way}" in near or f"facing={BACK[way]}" in near)  # fmt: skip
            if self._name(x, y + 1, z) != STONE and solid and self._name(x + dx, y + 1, z + dz) == "redstone_wire":  # fmt: skip
                sides[way] = "up"
            elif linked or not solid and self._name(x + dx, y - 1, z + dz) == "redstone_wire":  # fmt: skip
                sides[way] = "side"
        for a, b in (("north", "south"), ("east", "west")):
            across = ("east", "west") if a == "north" else ("north", "south")
            if not any(w in sides for w in across):
                for one, other in ((a, b), (b, a)):
                    if one in sides and other not in sides:
                        sides[other] = "side"
        if not sides:
            sides = dict.fromkeys(WAYS, "side")
        return f"redstone_wire[east={sides.get('east', 'none')},north={sides.get('north', 'none')},power={self.power.get((x, y, z), 0)},south={sides.get('south', 'none')},west={sides.get('west', 'none')}]"

    def build(self, name: str) -> dict:
        low = [min(c[i] for c in self.cells) for i in range(3)]
        high = [max(c[i] for c in self.cells) for i in range(3)]
        low[1] -= 1  # a floor under all of it
        size = [b - a + 1 for a, b in zip(low, high, strict=True)]
        palette, items, blocks, data, entities = ["minecraft:air"], [], [], [], []

        def number(of: list, what: str) -> int:
            if what not in of:
                of.append(what)
            return of.index(what)

        for y in range(size[1]):
            for z in range(size[2]):
                for x in range(size[0]):
                    at = (x + low[0], y + low[1], z + low[2])
                    state = STONE if y == 0 else self.cells.get(at, "air")
                    if state == "redstone_wire":
                        state = self._wire(*at)
                    if at in self.slots:
                        data.append({"cell": len(blocks), "slots": [[slot, number(items, f"minecraft:{item}"), count] for slot, item, count in self.slots[at]]})  # fmt: skip
                    if at in self.carts:
                        entities.append({"type": f"minecraft:{self.carts[at]}", "cell": len(blocks)})  # fmt: skip
                    if at in self.spawns:
                        data.append({"cell": len(blocks), "spawns": self.spawns[at]})
                    entities += [{"type": f"minecraft:{kind}", "cell": len(blocks), "alive": True} for cell, kind in self.animals if cell == at]  # fmt: skip
                    blocks.append(number(palette, f"minecraft:{state}"))
        packed = gzip.compress(struct.pack(f"<{len(blocks)}H", *blocks), mtime=0)
        return {
            "schema": 2,
            "name": name,
            "source": "scripts/draw-machines.py",
            "size": size,
            "palette": palette,
            "blocks": base64.b64encode(packed).decode(),
            "items": items,
            "data": data,
            "entities": entities,
        }


def box_emptier() -> Drawing:
    """Full shulker boxes go in at the top; what is in them, and then the box, comes out in the barrel.

    A comparator reads the box where the dispenser puts it down. When the box has run empty, a pulse limiter gives
    the piston one push, which breaks it. The dispenser hears that a box waits in it, but not while one is being emptied.
    """
    d = Drawing()
    d.chest(3, 5, 2)
    d.hopper(3, 4, 2, "down")
    d.put(3, 3, 2, "dispenser[facing=down,triggered=false]")
    d.hopper(3, 1, 2, "south")
    d.barrel(3, 1, 3, "south")
    d.put(3, 2, 1, "piston[extended=false,facing=south]")
    # the box is read, and a torch turns that round: it lights when the box is empty
    d.comparator(2, 2, 2, "west")
    d.stone((1, 2, 2))
    d.put(0, 2, 2, "redstone_wall_torch[facing=west,lit=true]")
    d.dust((0, 2, 1), (0, 2, 0), (0, 2, -1), (1, 2, -1))
    d.lit(15, (0, 2, 1), (0, 2, 0), (0, 2, -1), (1, 2, -1))
    d.repeater(1, 2, 0, "south", 2, on=True)
    d.comparator(1, 2, 1, "east", "subtract")
    d.repeater(2, 2, 1, "east")
    # a box waits, and none is being emptied: the dispenser puts it down
    d.stone((3, 2, 3), (3, 2, 4), (4, 2, 4), (4, 2, 3), (2, 2, 3), (2, 2, 4), (2, 2, 5))
    d.comparator(3, 3, 3, "south", "subtract")
    d.dust((3, 3, 4), (4, 3, 4))
    d.repeater(4, 3, 3, "north")
    d.stone((4, 3, 2))
    d.repeater(1, 2, 3, "south", 4)
    d.dust((1, 2, 4), (1, 2, 5), (2, 3, 5))
    d.repeater(2, 3, 4, "north", 4)
    d.dust((2, 3, 3))
    return d


def box_filler() -> Drawing:
    """What goes in at the top is packed into shulker boxes; only full ones come out in the barrel.

    The comparator that reads the box takes 14 off, so that nothing but a full box is heard. The piston then breaks it
    and pushes it over the hopper behind, and the dispenser puts down the next of the empty boxes.
    """
    d = Drawing()
    d.chest(3, 4, 2)
    d.hopper(3, 3, 2, "down")
    d.put(2, 2, 2, "piston[extended=false,facing=east]")
    d.put(3, 1, 2, "dispenser[facing=up,triggered=false]")
    d.chest(1, 2, 2, "south")
    d.hopper(1, 1, 2, "east")
    d.hopper(2, 1, 2, "east")
    d.hopper(4, 1, 2, "east")
    d.barrel(5, 1, 2, "east")
    # walls round the box and the hopper over it, open to the pit behind: the box may jump up when it breaks
    d.stone((3, 2, 1), (3, 2, 3), (4, 2, 1), (4, 2, 3), (5, 2, 2), (2, 2, 1))
    d.stone((3, 3, 1), (3, 3, 3), (2, 3, 2), (4, 3, 1), (4, 3, 3), (5, 3, 2))
    d.comparator(3, 2, 0, "north", "subtract")
    d.dust((5, 2, 0), (4, 2, 0))
    d.lit(15, (5, 2, 0), (4, 2, 0))
    d.put(6, 2, 0, "redstone_block")
    d.repeater(3, 2, -1, "north")
    d.dust((3, 2, -2), (2, 2, -2), (1, 2, -2), (0, 2, -2), (0, 2, -1), (0, 2, 0), (0, 2, 1), (0, 2, 2), (0, 1, 3), (1, 1, 3))  # fmt: skip
    d.repeater(1, 2, 1, "east")
    d.repeater(2, 1, 3, "east", 4)
    d.comparator(3, 1, 3, "south", "subtract")
    d.repeater(3, 1, 4, "south")
    d.stone((3, 1, 5), (3, 0, 2))
    d.dust((3, 0, 5), (4, 0, 5), (5, 0, 5), (5, 0, 4), (5, 0, 3), (5, 0, 2))
    d.repeater(4, 0, 2, "west")
    return d


def brewer() -> Drawing:
    """Bottles and blaze powder go in at the side, what is brewed into them at the top. While the lever is on the stand keeps them."""
    d = Drawing()
    d.put(2, 2, 1, "brewing_stand[has_bottle_0=false,has_bottle_1=false,has_bottle_2=false]")  # fmt: skip
    d.hopper(2, 3, 1, "down")
    d.chest(2, 4, 1)
    d.hopper(3, 2, 1, "west")
    d.chest(3, 3, 1)
    d.hopper(2, 1, 1, "west")
    d.chest(1, 1, 1)
    d.put(2, 1, 0, "lever[face=floor,facing=north,powered=false]")
    d.under(2, 1, 0)
    return d


def cart_line() -> Drawing:
    """A chest cart runs between two hoppers and takes what is in one chest to the other.

    Each stop is a powered rail that a torch keeps on. The comparator at its hopper puts the torch out while the
    hopper has something to give or to take: the cart stands until it is loaded, or unloaded.
    """
    d = Drawing()
    d.stone((0, 2, 1), (9, 2, 1))
    for x in range(1, 9):
        name = "powered_rail[powered=true" if x in (1, 4, 8) else "rail["
        d.put(x, 2, 1, (name + ",shape=east_west,waterlogged=false]").replace("[,", "["))  # fmt: skip
    d.stone((1, 1, 1), (2, 1, 1), (3, 1, 1), (5, 1, 1), (6, 1, 1), (7, 1, 1))
    d.put(4, 1, 1, "redstone_block")
    d.carts[1, 2, 1] = "chest_minecart"
    # loading
    d.chest(1, 4, 1)
    d.hopper(1, 3, 1, "down")
    d.comparator(1, 3, 0, "north")
    d.stone((1, 3, -1))
    d.put(0, 3, -1, "redstone_wall_torch[facing=west,lit=true]")
    d.dust((0, 2, -1), (0, 2, 0))
    d.lit(15, (0, 2, -1), (0, 2, 0))
    # unloading
    d.hopper(8, 1, 1, "south")
    d.chest(8, 1, 2, "south")
    d.comparator(8, 1, 0, "north")
    d.stone((8, 1, -1))
    d.put(8, 2, -1, "redstone_torch[lit=true]")
    d.dust((9, 2, -1), (9, 2, 0))
    d.lit(15, (9, 2, -1), (9, 2, 0))
    return d


def mob_grinder() -> Drawing:
    """Water carries what falls or appears in the channel onto a campfire; a hopper under that takes what it drops."""
    d = Drawing()
    for x in range(1, 9):
        d.put(x, 2, 1, "water[level=0]" if x == 1 else f"water[level={x - 1}]")
        d.stone((x, 1, 1))
        for z in (0, 2):
            d.stone((x, 2, z), (x, 3, z))
    d.stone((0, 2, 1), (0, 3, 1), (10, 1, 1), (10, 2, 1), (10, 3, 1), (9, 1, 0), (9, 2, 0), (9, 3, 0), (9, 1, 2), (9, 2, 2), (9, 3, 2))  # fmt: skip
    d.put(9, 1, 1, "campfire[facing=north,lit=true,signal_fire=false,waterlogged=false]")  # fmt: skip
    d.hopper(9, 0, 1, "south")
    d.hopper(9, 0, 2, "south")
    d.chest(9, 0, 3, "south")
    for x in range(4, 10):
        d.stone((x, 4, 1))  # no sun, or the zombies would burn without the fire
    return d


def wool_farm() -> Drawing:
    """A sheep eats the grass it stands on; an observer sees that, and a dispenser shears the wool that grew."""
    d = Drawing()
    d.put(2, 1, 2, "grass_block[snowy=false]")
    for x, z in ((1, 2), (3, 2), (2, 3)):  # grass spreads back from these
        d.put(x, 1, z, "grass_block[snowy=false]")
        d.put(x, 2, z, "glass")
        d.put(x, 3, z, "glass")
    d.put(2, 1, 1, "observer[facing=south,powered=false]")
    d.stone((2, 1, 0))
    d.dust((2, 2, 0))
    d.put(2, 2, 1, "dispenser[facing=south,triggered=false]", (0, "shears", 1))
    d.put(2, 3, 1, "glass")
    d.lives("sheep", (2, 2, 2))
    # what falls on the grass is taken in through it by a cart
    d.put(2, 0, 2, "rail[shape=east_west,waterlogged=false]")
    d.carts[2, 0, 2] = "hopper_minecart"
    d.stone((1, 0, 2), (3, 0, 2))
    d.hopper(2, -1, 2, "south")
    d.chest(2, -1, 3, "south")
    return d


def honey_farm() -> Drawing:
    """A comparator reads the hive: full, its signal gets as far as the dispenser, which takes the comb with shears. The bees live under glass, or one after the other gets lost."""
    d = Drawing()
    d.put(4, 1, 2, "beehive[facing=south,honey_level=0]")
    d.comparator(3, 1, 2, "west")
    d.dust((2, 1, 2), (2, 1, 1), (2, 1, 0))
    d.stone((3, 1, 0), (4, 1, 0), (4, 0, 1))
    d.dust((3, 2, 0), (4, 2, 0))
    d.put(4, 1, 1, "dispenser[facing=south,triggered=false]", (0, "shears", 1))
    d.hopper(4, 0, 2, "east")
    d.chest(5, 0, 2, "east")
    for y in range(5):
        for x in range(2, 7):
            for z in range(3, 9):
                if y == 4 or x in (2, 6) or z in (3, 8):
                    d.put(x, y, z, "glass")
    for cell in ((4, 1, 3), (4, 1, 8), (4, 2, 8)):  # before the hive, and the door
        del d.cells[cell]
    for x in range(3, 6):
        for z in range(4, 8):
            d.put(x, 0, z, "grass_block[snowy=false]")
    for y, half in ((1, "lower"), (2, "upper")):
        d.put(
            4,
            y,
            8,
            f"oak_door[facing=north,half={half},hinge=left,open=false,powered=false]",
        )
    for x, z, flower in ((3, 6, "poppy"), (4, 7, "dandelion"), (5, 6, "cornflower"), (4, 5, "poppy")):  # fmt: skip
        d.put(x, 1, z, flower)
    d.lives("bee", (3, 1, 4), (4, 1, 4), (5, 1, 4))
    return d


def egg_farm() -> Drawing:
    """Hens on a hopper: it takes their eggs into a chest."""
    d = Drawing()
    d.hopper(1, 1, 1, "east")
    d.chest(2, 1, 1, "east")
    for y in (2, 3):
        for x, z in ((0, 1), (2, 1), (1, 0), (1, 2)):
            d.put(x, y, z, "glass")
    d.lives("chicken", *[(1, 2, 1)] * 4)
    return d


def iron_farm() -> Drawing:
    """Villagers in a pod call iron golems; water carries those onto campfires. It hangs high enough that none comes on the ground."""
    d = Drawing()
    up = 14
    for z in range(0, 4):
        # four blocks and no more: water gets too shallow to push a golem
        for x in range(5, 9):
            d.put(x, up, z, f"water[level={x - 5}]")
            # one that came beside a wall would be stuck in it, and none comes on glass
            d.put(x, up - 1, z, "glass" if x == 5 or z in (0, 3) else "smooth_stone")
        for x in (9, 10):
            # a step down, or what the golem drops would lie in the water before the fire
            d.put(x, up - 1, z, "campfire[facing=north,lit=true,signal_fire=false,waterlogged=false]")  # fmt: skip
        d.put(11, up - 1, z, "glass")
        d.hopper(10, up - 2, z, "west")
        d.hopper(9, up - 2, z, "south" if z < 3 else "down")
    d.chest(9, up - 3, 3, "east")
    for x in (9, 10):
        d.put(x, up - 1, -1, "glass")
        d.put(x, up - 1, 4, "glass")
    for y in (up, up + 1, up + 2):
        for x in range(5, 11):
            d.put(x, y, -1, "glass")
            d.put(x, y, 4, "glass")
        for z in range(0, 4):
            d.put(4, y, z, "glass")
            d.put(11, y, z, "glass")
    # it stands on one leg, and the floor is too far down for a golem to appear there
    d.stone(*[(6, y, 1) for y in range(2, up - 1)])
    # the pod: five beds, five villagers and room to meet. They walk about on a full floor only, and golems do not
    # come on glowstone. The roof leaves a villager room to climb into bed, but no golem room to come on one
    for x in range(1, 8):
        for z in range(5, 11):
            edge = x in (1, 7) or z in (5, 10)
            d.put(x, up, z, "glass" if edge else "glowstone")
            for y in (up + 1, up + 2, up + 3):
                if edge:
                    d.put(x, y, z, "glass")
            d.put(x, up + 4, z, "glass")
    for x in range(2, 7):
        d.put(x, up + 1, 8, "red_bed[facing=south,occupied=false,part=foot]")
        d.put(x, up + 1, 9, "red_bed[facing=south,occupied=false,part=head]")
        d.lives("villager", (x, up + 1, 6))
    return d


def crop_field() -> Drawing:
    """A villager harvests the field, and hoppers under it take in what falls before that one picks it up.

    Carrots, as each plant drops several: of wheat a hopper is often still busy with the seeds."""
    d = Drawing()
    for x in range(0, 7):
        for z in range(0, 7):
            edge = x in (0, 6) or z in (0, 6)
            if edge:
                d.stone((x, 1, z))
                d.put(x, 2, z, "glass")
                d.put(x, 3, z, "glass")
            elif (x, z) == (3, 3):
                d.put(x, 1, z, "water[level=0]")
            elif (x, z) == (5, 5):
                d.put(x, 1, z, "composter[level=0]")
            elif z in (1, 2):
                d.put(x, 1, z, "farmland[moisture=7]")
                d.put(x, 2, z, "carrots[age=7]")
            else:
                d.stone((x, 1, z))
    for x in range(1, 6):
        d.hopper(x, 0, 1, "east")
        d.hopper(x, 0, 2, "north")
    d.hopper(6, 0, 1, "east")
    d.chest(
        7, 0, 1, "east"
    )  # out from under the edge: a chest with a block on it does not open
    d.lives("villager", (3, 2, 4))
    return d


def spawner_farm() -> Drawing:
    """A spawner in a dark room: water washes the zombies into a shaft, and the fall kills them over a hopper."""
    d = Drawing()
    y = 25
    for x in range(0, 11):
        for z in range(0, 11):
            wall = x in (0, 10) or z in (0, 10)
            d.stone((x, y + 4, z))
            for up in range(0, 4):
                if wall:
                    d.stone((x, y + up, z))
            if wall:
                d.stone((x, y - 1, z))
            elif x < 9:
                d.stone((x, y - 1, z))
                d.put(x, y, z, f"water[level={x - 1}]")
            elif z < 9:
                d.put(x, y - 1, z, f"water[level={z - 1}]")
                d.stone((x, y - 2, z))
    d.spawner(5, y + 1, 5, "zombie")
    for down in range(1, y - 1):
        for x, z in ((8, 9), (10, 9), (9, 8), (9, 10)):
            if (x, down, z) not in d.cells:
                d.stone((x, down, z))
    d.hopper(9, 0, 9, "east")
    d.hopper(10, 0, 9, "east")
    d.chest(
        11, 0, 9, "east"
    )  # out from under the shaft: a chest with a block on it does not open
    return d


MACHINES = {
    "box_emptier": box_emptier,
    "box_filler": box_filler,
    "brewer": brewer,
    "cart_line": cart_line,
    "mob_grinder": mob_grinder,
    "wool_farm": wool_farm,
    "honey_farm": honey_farm,
    "egg_farm": egg_farm,
    "iron_farm": iron_farm,
    "crop_field": crop_field,
    "spawner_farm": spawner_farm,
}


def main() -> None:
    for name in sys.argv[1:] or MACHINES:
        path = OUT / f"{name}.build.json"
        text = json.dumps(MACHINES[name]().build(name), separators=(",", ":"))
        path.write_text(text + "\n", "utf-8", newline="\n")
        print(path.relative_to(ROOT))


if __name__ == "__main__":
    main()
