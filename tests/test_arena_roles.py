import json

import pytest

from mclab import arena_roles as roles


def test_the_raid_preset_has_a_kit_for_every_role_within_the_give_limit():
    kits = roles.load_role_kits("raid")
    assert set(kits) == set(roles.ROLES)
    for give in kits.values():
        assert 1 <= len(give) <= roles.MAX_GIVE
        items = {g["item"] for g in give}
        # the full kit: a sword, a bow and its arrows, a trident, armour and a shield
        assert {
            "minecraft:netherite_sword",
            "minecraft:bow",
            "minecraft:trident",
        } <= items
        assert "minecraft:shield" in items
        assert "minecraft:netherite_chestplate" in items


def test_the_medic_carries_heals_to_throw_and_looses_weakness_arrows_first():
    medic = roles.load_role_kits("raid")["medic"]
    heals = [
        g for g in medic
        if g["item"] == "minecraft:splash_potion"
        and g.get("potion") == "minecraft:strong_healing"
    ]  # fmt: skip
    assert len(heals) >= 8
    arrows = [g for g in medic if g["item"].endswith("arrow")]
    assert arrows[0]["item"] == "minecraft:tipped_arrow"
    assert arrows[0]["potion"] == "minecraft:long_weakness"


def test_parse_roles_reads_name_equals_role_and_refuses_the_rest():
    assert roles.parse_roles(["MCBot=vanguard", "mcbot3=Medic"]) == {
        "MCBot": "vanguard",
        "mcbot3": "medic",
    }
    assert roles.parse_roles(None) == {}
    with pytest.raises(ValueError, match="NAME=ROLE"):
        roles.parse_roles(["MCBot"])
    with pytest.raises(ValueError, match="healer"):
        roles.parse_roles(["MCBot=healer"])
    with pytest.raises(ValueError, match="twice"):
        roles.parse_roles(["MCBot=vanguard", "mcbot=striker"])


def test_player_kits_give_each_named_player_the_kit_of_its_role():
    kits = {"vanguard": [{"item": "minecraft:shield", "count": 1}], "medic": []}
    got = roles.player_kits({"MCBot": "vanguard"}, kits)
    assert got == {"MCBot": [{"item": "minecraft:shield", "count": 1}]}
    got["MCBot"].append({"item": "x"})  # a copy: the preset is not changed
    assert kits["vanguard"] == [{"item": "minecraft:shield", "count": 1}]
    with pytest.raises(ValueError, match="striker"):
        roles.player_kits({"MCBot": "striker"}, kits)


def test_load_role_kits_reads_a_file_and_checks_its_entries(tmp_path):
    good = tmp_path / "k.json"
    good.write_text(
        json.dumps({"roles": {"striker": [{"item": "minecraft:bow", "count": 1}]}}),
        encoding="utf-8",
    )
    assert roles.load_role_kits(str(good)) == {
        "striker": [{"item": "minecraft:bow", "count": 1}]
    }
    bad = tmp_path / "bad.json"
    bad.write_text(
        json.dumps({"roles": {"striker": [{"item": "bow", "count": 0}]}}),
        encoding="utf-8",
    )
    with pytest.raises(ValueError, match="count"):
        roles.load_role_kits(str(bad))
    unknown = tmp_path / "unknown.json"
    unknown.write_text(json.dumps({"roles": {"bard": []}}), encoding="utf-8")
    with pytest.raises(ValueError, match="bard"):
        roles.load_role_kits(str(unknown))
    with pytest.raises(ValueError, match="no role kits"):
        roles.load_role_kits("no-such-preset")


def test_default_roles_lead_with_the_first_bot_and_make_the_last_of_three_the_medic():
    assert roles.default_roles(["MCBot", "MCBot2", "MCBot3"]) == {
        "MCBot": "vanguard",
        "MCBot2": "striker",
        "MCBot3": "medic",
    }
    assert roles.default_roles(["MCBot", "MCBot2"]) == {
        "MCBot": "vanguard",
        "MCBot2": "striker",
    }
    assert roles.default_roles(["MCBot"]) == {"MCBot": "vanguard"}
    assert roles.default_roles([]) == {}
