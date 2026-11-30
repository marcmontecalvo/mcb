from mclab import grid_cache

CUBE = {"block": "minecraft:stone", "collision_boxes": [[0, 0, 0, 1, 1, 1]]}
AIR = {"block": "minecraft:air"}
GRASS = {"block": "minecraft:short_grass", "collision_boxes": []}
SLAB = {"block": "minecraft:oak_slab", "collision_boxes": [[0, 0, 0, 1, 0.5, 1]]}
WATER = {
    "block": "minecraft:water",
    "fluid": "minecraft:water",
    "collision_boxes": [],
}


def test_only_dry_cells_with_no_collision_are_empty():
    assert grid_cache.empty(AIR) and grid_cache.empty(GRASS)
    assert not any(map(grid_cache.empty, (None, CUBE, SLAB, WATER)))


def test_only_dry_whole_boxes_are_full_cubes():
    assert grid_cache.full_cube(CUBE)
    wet = {**CUBE, "fluid": "minecraft:water"}
    assert not any(map(grid_cache.full_cube, (None, AIR, SLAB, WATER, wet)))


def test_the_flags_agree_with_the_predicates():
    for cell in (None, AIR, GRASS, SLAB, WATER, CUBE):
        flags = grid_cache.classify(cell)
        assert bool(flags & grid_cache.EMPTY) == grid_cache.empty(cell)
        assert bool(flags & grid_cache.FULL) == grid_cache.full_cube(cell)


def test_each_block_the_map_prices_as_diggable_names_its_tool():
    assert set(grid_cache.EXCAVATABLE.values()) == {
        "minecraft:iron_pickaxe",
        "minecraft:iron_shovel",
    }
    assert not grid_cache.EXCAVATABLE.keys() & grid_cache.FALLING
