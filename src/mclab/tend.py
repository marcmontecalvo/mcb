"""What a block costs that no single click makes: candles stacked, crops and tall plants
grown with bone meal, fires and portals struck. The body's own rules are ``Tend`` in
``mcb-core/base``; ``tests/fixtures/tend-costs.json`` holds both to the same bill."""

import math

BONE_MEAL = "bone_meal"
_TALL = {"tall_grass": "short_grass", "large_fern": "fern", "tall_seagrass": "seagrass"}
_COUNT = {
    "sea_pickle": "pickles",
    "turtle_egg": "eggs",
    "snow": "layers",
    "pink_petals": "flower_amount",
    "wildflowers": "flower_amount",
    "leaf_litter": "segment_amount",
}
_CROPS = {  # the ages one bone meal is worth
    "wheat": 2,
    "carrots": 2,
    "potatoes": 2,
    "beetroots": 0.5,
    "melon_stem": 2,
    "pumpkin_stem": 2,
    "cocoa": 1,
    "sweet_berry_bush": 1,
    "torchflower_crop": 1,
    "pitcher_crop": 1,
}
_PIECES = {  # the same plant by another name, for what of it is not its tip
    "kelp_plant": "kelp",
    "weeping_vines_plant": "weeping_vines",
    "twisting_vines_plant": "twisting_vines",
    "bamboo_sapling": "bamboo",
    "big_dripleaf_stem": "big_dripleaf",
}
_STRUCK = ("fire", "soul_fire", "nether_portal")
_STEM_GROWN = 7
_TREE_MEALS = 6
FLINT = "minecraft:flint_and_steel"
FLINT_USES = 64


def cost(short: str, props: dict[str, str]) -> tuple[str | None, dict[str, int]] | None:
    """The block put down first (None: nothing is) and what is used on it after that, by
    names without a namespace; None for a block that is simply placed."""
    if short in _STRUCK:
        return None, {}
    if props.get("half") == "upper" and (short in _TALL or short == "pitcher_crop"):
        return None, {}
    if short in _PIECES:
        return _PIECES[short], {}
    if short in _TALL:
        return _TALL[short], {BONE_MEAL: 1}
    if short.endswith("_sapling") and props.get("grown") == "true":
        return short, {BONE_MEAL: _TREE_MEALS}
    if short.startswith("attached_"):
        return short.removeprefix("attached_"), {BONE_MEAL: math.ceil(_STEM_GROWN / 2)}
    if short.endswith("candle_cake"):
        return "cake", {short.removesuffix("_cake"): 1}
    if short in _CROPS:
        meals = math.ceil(int(props.get("age", 0)) / _CROPS[short])
        return short, {BONE_MEAL: meals} if meals else {}
    if short in ("cave_vines", "cave_vines_plant"):
        lit = props.get("berries") == "true"
        return "cave_vines", {BONE_MEAL: 1} if lit else {}
    if short == "end_portal_frame":
        return short, {"ender_eye": 1} if props.get("eye") == "true" else {}
    count = "candles" if short.endswith("candle") else _COUNT.get(short)
    if count is not None:
        more = int(props.get(count, 1)) - 1
        return short, {short: more} if more else {}
    return None


def strikes(short: str, props: dict[str, str]) -> bool:
    """Lit with flint and steel (a campfire burns from the start)."""
    if short in _STRUCK:
        return True
    lit = props.get("lit") == "true" and props.get("waterlogged") != "true"
    return lit and short.endswith(("candle", "candle_cake"))
