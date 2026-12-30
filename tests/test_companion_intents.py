"""The intents as the MCP server reads them from the mod, and who asks. What arguments
an intent takes and who may ask it is the mod's to say (tests in mcb-core/orders)."""

import json

import pytest

from mclab import companion_intents as ci
from mclab import paths


def tool(name):
    (found,) = [t for t in ci.tool_schemas() if t["name"] == name]
    return found


def test_every_intent_has_a_tool_schema_with_a_description():
    assert [t["name"] for t in ci.tool_schemas()] == list(ci.INTENTS)
    for t in ci.tool_schemas():
        assert set(t) == {"name", "description", "input_schema"} and t["description"]
        assert t["input_schema"]["type"] == "object"
        assert t["input_schema"]["additionalProperties"] is False


def test_job_intents_and_instant_intents():
    jobs = {
        "goto",
        "follow",
        "guard",
        "gather",
        "give",
        "store",
        "build",
        "device",
        "attack",
        "help",
        "portal",
    }
    assert ci.JOB_INTENTS == jobs
    assert ci.INSTANT_INTENTS == set(ci.INTENTS) - jobs
    for name in jobs - {"help"}:  # it joins a job that is under way
        assert {"when", "log"} <= set(ci.INTENTS[name]["properties"])


def test_the_tools_say_what_a_model_must_know():
    assert "#minecraft:logs" in tool("gather")["description"]
    assert "hunt" in tool("gather")["description"]
    assert "porkchop" in tool("gather")["description"]
    for word in ("killed", "lost", "invulnerable", "owner", "arena", "won"):
        assert word in tool("attack")["description"]


def test_the_tools_name_every_device_and_all_it_can_do():
    folder = paths.ROOT / "mcb-core/redstone/src/main/resources/mcb/devices"
    does = set()
    for file in sorted(folder.glob("*.json")):
        for intent in ("device", "build"):
            assert file.stem in tool(intent)["description"]
        controls = json.loads(file.read_text("utf-8"))["controls"]
        does |= {"on", "off"} if "switches" in controls else set()
        does |= {"load"} if "input" in controls else set()
        does |= {"empty"} if "outputs" in controls else set()
        does |= set(controls.get("words", {}))
    assert does == set(ci.INTENTS["device"]["properties"]["do"]["enum"])


def test_an_actor_reads_as_it_is_written():
    actor = ci.Actor("chat", name="Marc", uuid="u1", position=(1.5, 64.0, -2.25))
    assert ci.Actor.from_dict(actor.to_dict()) == actor
    with pytest.raises(ValueError, match="source"):
        ci.Actor("telepathy")
