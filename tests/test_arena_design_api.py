"""The dashboard's arena form: the mod lays the arena out, the lab saves the plan."""

import json

import pytest

from mclab import arena_design_api as api
from mclab.arena.client import ArenaError

PLAN = {"name": "my_pit", "size": [40, 12, 28], "fills": []}


class Mod:
    def __init__(self, plan=PLAN, problems=(), error=None):
        self.answer = {"design": "custom", "plan": plan, "problems": list(problems)}
        self.error, self.asked = error, []

    def plan(self, design, params=None):
        self.asked.append((design, params))
        if self.error:
            raise self.error
        return self.answer


def test_create_asks_the_mod_and_saves_its_plan(tmp_path):
    mod = Mod()
    form = {"name": "my_pit", "width": 36}
    status, made = api.create(form, lambda: mod, tmp_path)
    assert status == 200 and mod.asked == [("custom", form)]
    assert made == {
        "name": "my_pit",
        "path": "arenas/my_pit.json",
        "plan": PLAN,
        "size": [40, 12, 28],
    }
    assert json.loads((tmp_path / "my_pit.json").read_text("utf-8")) == PLAN


def test_create_never_overwrites_a_plan(tmp_path):
    (tmp_path / "my_pit.json").write_text("mine", "utf-8")
    status, answer = api.create({"name": "my_pit"}, Mod, tmp_path)
    assert status == 400 and "already exists" in answer["error"]
    assert (tmp_path / "my_pit.json").read_text("utf-8") == "mine"


@pytest.mark.parametrize(
    "error, status, text",
    [
        (ArenaError("bad_params", "width must be 20..60"), 400, "width must be 20..60"),
        (ArenaError("server_not_running", "no state"), 503, "arena server is not"),
        (ArenaError("unknown_design", "no custom"), 400, "mcarena mod-install"),
    ],
)
def test_a_refusal_says_why_and_saves_nothing(tmp_path, error, status, text):
    got, answer = api.create({"name": "my_pit"}, lambda: Mod(error=error), tmp_path)
    assert got == status and text in answer["error"]
    assert not list(tmp_path.iterdir())


def test_a_plan_with_problems_is_not_saved(tmp_path):
    mod = Mod(problems=["light: 3 floor cells are darker than 8"])
    status, answer = api.create({"name": "my_pit"}, lambda: mod, tmp_path)
    assert status == 400 and "light: 3" in answer["error"]
    assert not list(tmp_path.iterdir())


def test_the_forms_options_come_from_the_generated_file():
    status, options = api.options()
    assert status == 200 and "stone_bricks" in options["floors"]
    assert set(options) == {"floors", "walls", "covers", "limits", "defaults"}
    assert set(options["limits"]) < set(options["defaults"])


def test_the_options_file_is_not_an_arena():
    from mclab import play_runs

    assert "options" not in play_runs.arena_names()
