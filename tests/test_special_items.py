"""What a build needs that no bot can make, in words a player reads."""

import pytest

from mclab import special_items

RELIC = 'minecraft:stone{"minecraft:custom_name":"Relic"}'
BANNER = (
    'minecraft:blue_banner{"minecraft:banner_patterns":'
    '[{"color":"white","pattern":"minecraft:border"}]}'
)


def test_only_items_with_data_of_their_own_are_special():
    build = {"materials": {"minecraft:stone": 9, RELIC: 1, BANNER: 2}}
    assert special_items.needed(build) == {RELIC: 1, BANNER: 2}
    assert special_items.needed({}) == {}


@pytest.mark.parametrize(
    "key, words",
    [
        ("minecraft:oak_log", "oak log"),
        (RELIC, 'stone "Relic"'),
        (BANNER, "patterned blue banner"),
        (
            'minecraft:diamond_sword{"minecraft:custom_name":{"text":"Sl",'
            '"extra":["ayer"]},"minecraft:enchantments":{"minecraft:sharpness":5}}',
            'enchanted diamond sword "Slayer"',
        ),
        (
            'minecraft:decorated_pot{"minecraft:pot_decorations":{"front":"a"}}',
            "decorated pot with sherds",
        ),
        ('minecraft:potion{"minecraft:potion_contents":{}}', "special potion"),
        ('minecraft:stone{"minecraft:custom_name":["A","b"]}', 'stone "Ab"'),
    ],
)
def test_a_key_reads_as_words(key, words):
    assert special_items.describe(key) == words


def test_a_long_list_is_cut_and_counted():
    items = {f'minecraft:stone{{"minecraft:custom_name":"{i}"}}': 1 for i in range(8)}
    text = special_items.listed(items)
    assert text.startswith('1 stone "0", 1 stone "1"')
    assert text.endswith(" and 2 more kinds")


def test_what_is_left_is_summed_over_the_cells():
    rows = [
        {"cell": "1,2,3", "item": RELIC, "count": 1},
        {"cell": "1,2,4", "item": RELIC, "count": 2},
    ]
    assert special_items.missing({"special_left": rows}) == {RELIC: 3}
    assert special_items.missing({}) == {}
