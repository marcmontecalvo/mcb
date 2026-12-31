"""Tells the ground a schematic was cut out with from what somebody built on it.

A base is often saved with the hill it stands on: three quarters of the survival base
dome's 844,297 blocks are stone, dirt and grass. ``left_out`` finds that ground, and
``mclab.schematic.leave_ground`` turns it into ``minecraft:structure_void``, the game's
own block for "whatever is there stays": the builders then neither dig nor place there.

Sets of cells are Python integers with a bit per cell of the box (one cell wider all
round): a step to every neighbour of four million cells is a few shifts.
"""

from collections import Counter

VOID = "minecraft:structure_void"

_AIR = {"air", "cave_air", "void_air"}
_FLUID = {"water", "lava", "bubble_column"}
_ROCK = {
    *("stone", "granite", "diorite", "andesite", "deepslate", "tuff", "calcite"),
    *("dirt", "grass_block", "coarse_dirt", "rooted_dirt", "podzol", "mycelium", "mud"),
    *("sand", "red_sand", "gravel", "clay", "sandstone", "red_sandstone", "bedrock"),
    *("terracotta", "snow_block", "ice", "packed_ice", "dripstone_block"),
    *("netherrack", "end_stone", "raw_iron_block", "raw_copper_block"),
}
_SOIL = {
    *("dirt", "grass_block", "coarse_dirt", "rooted_dirt", "podzol", "mycelium", "mud"),
}
_FALLS = {"sand", "red_sand", "gravel"}
# grows on a soil of its own only: grass in its place would not hold it
_PICKY = {"chorus_plant", "chorus_flower", "cactus", "nether_wart"}
# keeps monsters out of a cave, or grew there: a cave with no more in it than this is
# still only a cave
_LIGHT = {"torch", "wall_torch", "glow_lichen", "pumpkin"}
# grew in a cave when it is below the surface: the pond or the roof it needs is gone
_CAVE = {"sugar_cane", "pointed_dripstone"}
_COVER = {
    *("short_grass", "tall_grass", "fern", "large_fern", "dead_bush", "bush", "snow"),
    *("dandelion", "poppy", "blue_orchid", "allium", "azure_bluet", "oxeye_daisy"),
    *("cornflower", "lily_of_the_valley", "red_tulip", "orange_tulip", "white_tulip"),
    *("pink_tulip", "sunflower", "lilac", "rose_bush", "peony", "brown_mushroom"),
    *("red_mushroom", "seagrass", "tall_seagrass", "kelp", "kelp_plant", "moss_carpet"),
    *("firefly_bush", "leaf_litter", "wildflowers", "pink_petals", "short_dry_grass"),
}
# open air this close to something built belongs to the build: it is dug free
NEAR = 2
# a pond is the build's when at least one in this many of its cells touches the build
POND = 8
# ground is only left out unasked when it is most of a hill: this deep, and this much of
# the blocks
DEEP = 3
SHARE = 0.25


def _kind(state: str) -> str:
    name = state.partition("[")[0].removeprefix("minecraft:")
    if name in _AIR:
        return "a"
    if name in _FLUID:
        return "w"
    if name in _SOIL:
        return "s"
    if name in _PICKY:
        return "p"
    if name in _CAVE:
        return "v"
    if name in _LIGHT:
        return "i"
    if name in _FALLS:
        return "f"
    if name in _ROCK or name.endswith("_ore") or name.startswith("infested_"):
        return "g"
    if name.endswith(("_log", "_leaves")) and not name.startswith("stripped_"):
        return "l"
    return "c" if name in _COVER else "b"


class _Box:
    """The box with a rim: ground below it and at its sides, air above."""

    def __init__(self, size, cells, kinds):
        self.sx, self.sy, self.sz = size
        self.row = self.sx + 2
        self.layer = self.row * (self.sz + 2)
        text = "".join(map(kinds.__getitem__, cells))
        rows = [text[i : i + self.sx] for i in range(0, len(text), self.sx)]
        rim = "o" * self.row
        layers = [
            rim + "".join(f"o{r}o" for r in rows[y : y + self.sz]) + rim
            for y in range(0, len(rows), self.sz)
        ]
        # lowest bit first is last in the text
        self.text = ("o" * self.layer + "".join(layers) + "t" * self.layer)[::-1]
        self.steps = (1, self.row, self.layer)

    def where(self, *kinds) -> int:
        table = str.maketrans({k: "1" if k in kinds else "0" for k in "awgfsclbpviot"})
        return int(self.text.translate(table), 2)

    def grow(self, cells: int) -> int:
        """The cells with their six neighbours."""
        out = cells
        for step in self.steps:
            out |= cells << step | cells >> step
        return out

    def sides(self, cells: int) -> int:
        """The cells with their four neighbours in the same layer."""
        return cells | cells << 1 | cells >> 1 | cells << self.row | cells >> self.row

    def broad(self, cells: int) -> int:
        """The cells with at least three of the four beside them among them."""
        x = (cells << 1, cells >> 1)
        z = (cells << self.row, cells >> self.row)
        three = (x[0] & x[1] & (z[0] | z[1])) | (z[0] & z[1] & (x[0] | x[1]))
        return cells & three

    def shrink(self, cells: int) -> int:
        """The cells whose six neighbours are among them."""
        out = cells
        for step in self.steps:
            out &= (cells << step) & (cells >> step)
        return out

    def flood(self, seeds: int, through: int) -> int:
        """What ``seeds`` reach through ``through``."""
        seen = new = seeds & through
        while new:
            new = self.grow(new) & through & ~seen
            seen |= new
        return seen

    def up(self, cells: int) -> int:
        return cells << self.layer

    def down(self, cells: int) -> int:
        return cells >> self.layer

    def below(self, height: int) -> int:
        """Every cell lower than layer ``height`` of the box."""
        return (1 << self.layer * (height + 1)) - 1

    def flags(self, cells: int) -> str:
        """Per cell of the box, in the file's order, "1" where ``cells`` has it."""
        text = bin(cells)[2:].zfill(len(self.text))[::-1]
        return "".join(
            text[start + 1 : start + 1 + self.sx]
            for y in range(1, self.sy + 1)
            for z in range(1, self.sz + 1)
            for start in (y * self.layer + z * self.row,)
        )


def _surface(box: _Box, ground: int) -> int:
    """The layer the ground comes up to in most columns."""
    top = ground & ~box.down(ground)
    counts = Counter(
        {
            y: (top >> (y + 1) * box.layer & ((1 << box.layer) - 1)).bit_count()
            for y in range(box.sy)
        }
    )
    return max(counts, key=lambda y: (counts[y], y))


def left_out(schem) -> tuple[str, int] | None:
    """Which cells are plain ground, "1" per cell in the file's order, and the layer the
    ground comes up to; None when the schematic has no ground to speak of.

    Ground is natural stone and soil that goes on past the box's bottom or sides, in
    more than a wall's thickness: a stone wall on a hill is not the hill. What grows on
    it, ponds the build hardly touches, open air below its surface and closed caves go
    with it, and so do its trees, which would hang over the flat ground: not one that
    stands on the flat, nor one that something built touches. Ground above the surface
    that something built stands on stays, so nothing is left hanging.
    """
    box = _Box(schem.size, schem.cells, [_kind(s) for s in schem.palette])
    rock, rim = box.where("g", "f", "s"), box.where("o")
    light, wood = box.where("i"), box.where("l")
    built = box.where("b", "p") | light
    # cells with something of their own in them (a named chest) are never ground
    core = box.shrink(rock | rim)
    core = box.flood(rim, core | rim) & rock
    # the skin of it: upwards only what is broad, or the first course of a stone wall
    # that stands on it would go too
    skin = box.sides(core) | box.down(core) | (box.up(core) & box.broad(rock | rim))
    ground = box.sides(skin & rock) & rock
    if not ground:
        return None
    surface = _surface(box, ground)
    over = ~box.below(surface + 1)
    low = box.below(surface + 2)
    wild = box.flood((box.up(rock) | box.grow(rim)) & wood, wood)
    wild &= ~box.flood((box.grow(built) | box.up(rock & low) & low) & wood, wood)
    built |= wood & ~wild
    out = ground & ~(box.down(built) & over) | wild

    fluid = box.where("w")
    beside = box.grow(built)
    left = fluid
    while left:
        pond = box.flood(left & -left, fluid)
        if (pond & beside).bit_count() * POND < pond.bit_count():
            out |= pond
        left &= ~pond

    # lights far from the rest go with the cave or the valley they stand in
    close = built & ~light
    for _ in range(NEAR):
        close = box.grow(close)
    air = (box.where("a", "c") | light) & ~close
    outside = box.flood(rim | box.where("t"), air | rim | box.where("t"))
    out |= outside & air & box.below(surface + 1)
    # a cave nothing was built in or beside would be dug free only to be shut again, and
    # so would what is left of a hollow; somebody lit it to keep monsters away, and
    # nobody is ever to see the lights
    hollow = (box.where("a", "c") | light) & ~out
    seen = box.grow(built & ~light) | box.where("t")
    shut = hollow & ~box.flood(seen, hollow | box.where("t"))
    out |= shut & box.below(surface + 1)
    built &= ~out
    # the skin of a slope saved with nothing under it is no thicker than a wall: below
    # the surface nobody sees it, above it soil that nothing built touches is a scrap
    kept = box.where("a", "c", "w") & ~out
    out |= rock & box.below(surface) & ~box.grow(box.grow(built) | kept)
    soil = box.where("s") & ~out
    out |= soil & over & ~box.flood(box.grow(built) & soil, soil)
    out &= ~(box.down(box.where("p")) & rock)
    # sand that stays needs what it lies on, down to something that does not fall
    falls = box.where("f")
    held = falls & over & ~out
    while held:
        held = box.down(held) & over & out
        out &= ~held
        held &= falls
    out |= box.where("v") & box.below(surface)
    cover = box.where("c")
    for _ in range(2):  # tall grass is two high
        out |= cover & box.up(out)
    # a scrap that is shut in, with nothing built in it, could only be tunnelled to
    kept = box.below(box.sy + 1) & ~out & ~rim
    out |= kept & ~box.flood(built | box.where("t"), kept | box.where("t")) & low
    return box.flags(out), surface


def is_hill(schem, flags: str, surface: int) -> bool:
    """The ground is worth leaving out without being asked."""
    air = {i for i, s in enumerate(schem.palette) if _kind(s) == "a"}
    blocks = sum(n for k, n in Counter(schem.cells).items() if k not in air)
    ground = sum(
        1 for f, k in zip(flags, schem.cells, strict=True) if f == "1" and k not in air
    )
    return surface + 1 >= DEEP and ground >= SHARE * blocks
