import json
from dataclasses import replace

import pytest

from mclab import awareness
from mclab.awareness import Awareness

STANDARD = {
    "horizontal_radius_blocks": 64,
    "vertical_radius_blocks": 48,
    "entity_radius_blocks": 64,
    "entity_vertical_radius_blocks": 64,
    "entity_visibility": "visible",
    "schema_version": 2,
}


def test_one_standard_awareness_and_its_payload_round_trips():
    # One mode is left: the body reads the live world in reach of these radii (the
    # route reader) and senses entities in their box. No preset names a mode.
    assert Awareness().payload() == STANDARD
    assert Awareness.from_payload(json.loads(json.dumps(STANDARD))) == Awareness()


@pytest.mark.parametrize(
    "key,value",
    [
        ("horizontal_radius_blocks", 0),
        ("horizontal_radius_blocks", 65),
        ("vertical_radius_blocks", 0),
        ("vertical_radius_blocks", -2),
        ("vertical_radius_blocks", 65),
        ("entity_radius_blocks", 0),
        ("entity_radius_blocks", 65),
        ("entity_vertical_radius_blocks", 0),
        ("entity_vertical_radius_blocks", 65),
        ("schema_version", 1),
        ("schema_version", 3),
        ("entity_visibility", "all"),
        ("entity_visibility", []),
    ],
)
def test_reject_bad_values(key, value):
    with pytest.raises(ValueError):
        replace(Awareness(), **{key: value})


@pytest.mark.parametrize("value", [True, "16", 16.0, None])
def test_reject_coercion(value):
    with pytest.raises(ValueError):
        Awareness(horizontal_radius_blocks=value)


def test_full_height_and_unoccluded_entities_are_allowed():
    chosen = Awareness(vertical_radius_blocks=-1, entity_visibility="unoccluded")
    assert Awareness.from_payload(chosen.payload()) == chosen


@pytest.mark.parametrize("change", ["extra", "missing", "not_object", "old_schema"])
def test_exact_profile_schema(change):
    value = Awareness().payload()
    if change == "extra":
        value["full_server_access"] = True
    elif change == "missing":
        del value["entity_visibility"]
    elif change == "old_schema":
        # A schema-1 profile named a preset and a scan budget; both are gone.
        value |= {
            "schema_version": 1,
            "preset": "sections",
            "update_interval_ticks": 5,
            "extra_scan_cells_per_update": 32768,
            "extra_scan_budget_ms": 10,
        }
    else:
        value = []
    with pytest.raises(ValueError, match="schema fields"):
        Awareness.from_payload(value)


def test_the_presets_and_the_live_sensor_check_are_gone():
    assert not hasattr(Awareness, "resolve")
    assert not hasattr(Awareness, "sensor_profile")
    assert not hasattr(awareness, "check")
