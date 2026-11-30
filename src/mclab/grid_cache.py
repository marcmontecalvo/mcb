"""Cell predicates and block sets shared by the world memory and its readers."""

AIR_FLUID = "minecraft:empty"
# Every block that falls when unsupported (the knowledge pack's `gravity` flag, plus the
# brushable and dripstone blocks that fall too but the pack does not flag).
FALLING = {
    "minecraft:" + n
    for n in (
        "sand",
        "red_sand",
        "gravel",
        "suspicious_sand",
        "suspicious_gravel",
        "anvil",
        "chipped_anvil",
        "damaged_anvil",
        "dragon_egg",
        "pointed_dripstone",
        *(
            c + "_concrete_powder"
            for c in (
                "white",
                "orange",
                "magenta",
                "light_blue",
                "yellow",
                "lime",
                "pink",
                "gray",
                "light_gray",
                "cyan",
                "purple",
                "blue",
                "brown",
                "green",
                "red",
                "black",
            )
        ),
    )
}
HAZARDS = {
    "minecraft:fire",
    "minecraft:soul_fire",
    "minecraft:cactus",
    "minecraft:magma_block",
    "minecraft:campfire",
    "minecraft:soul_campfire",
    "minecraft:powder_snow",
    "minecraft:sweet_berry_bush",
    "minecraft:wither_rose",
    "minecraft:bubble_column",  # magma-driven columns pull the body down
}
EXCAVATABLE = {  # the map's diggable blocks, and the kit's tool for each
    "minecraft:stone": "minecraft:iron_pickaxe",
    "minecraft:cobblestone": "minecraft:iron_pickaxe",
    "minecraft:dirt": "minecraft:iron_shovel",
    "minecraft:grass_block": "minecraft:iron_shovel",
}


def full_cube(cell):
    return (
        cell is not None
        and cell.get("fluid", AIR_FLUID) == AIR_FLUID
        and any(box == [0, 0, 0, 1, 1, 1] for box in cell.get("collision_boxes", []))
    )


def empty(cell):
    if cell is None or cell.get("fluid", AIR_FLUID) != AIR_FLUID:
        return False
    return cell.get("block") == "minecraft:air" or cell.get("collision_boxes") == []
