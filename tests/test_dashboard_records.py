"""The lab page's saved runs: every checkout's runs, found, named and compared."""

import json
from urllib.parse import quote

import pytest
from run_fixtures import make_run
from test_dashboard_phase2 import get, local_dashboard, post

from mclab import dashboard, run_records

A, B, C = "20261119T133618892664Z", "20261120T133618892664Z", "20261121T133618892664Z"


@pytest.fixture
def page(tmp_path, monkeypatch):
    monkeypatch.setattr(dashboard, "ROOT", tmp_path)
    make_run(tmp_path, A, result="fail")
    make_run(tmp_path, B, result="pass")
    make_run(tmp_path, C, result="pass", start=[0, 64, 0])
    run_records.sync(tmp_path)
    with local_dashboard() as (base, _server, handler):
        yield base, handler.token, tmp_path


def ask(base, path):
    status, _headers, body = get(base, path)
    return status, json.loads(body)


def test_the_page_lists_saved_runs_newest_first_and_finds_words(page):
    base, _token, _root = page
    status, value = ask(base, "/api/runs")
    assert status == 200 and value["total"] == 3
    assert [r["run"] for r in value["runs"]] == [C, B, A]
    row = value["runs"][-1]
    assert (row["short"], row["outcome"], row["placed"], row["total"]) == (
        "1119-133618",
        "fail",
        40,
        50,
    )
    assert "config" not in row and "cases" not in row  # a list, not the records
    _, value = ask(base, "/api/runs?find=" + quote("house-large fail"))
    assert [r["run"] for r in value["runs"]] == [A]
    _, value = ask(base, "/api/runs?last=1")
    assert len(value["runs"]) == 1 and value["total"] == 3


def test_the_page_compares_runs_and_says_when_the_tasks_differ(page):
    base, _token, _root = page
    status, value = ask(base, f"/api/runs/compare?run={A}&run={B}")
    assert status == 200 and value["same_task"]
    assert value["sections"][0]["title"] == "Setup"
    status, value = ask(base, f"/api/runs/compare?run={A}&run={C}")
    assert status == 200 and "different tasks" in value["why_not"]
    status, value = ask(base, f"/api/runs/compare?run={B}")
    assert [r["run"] for r in value["runs"]] == [A, B]  # with the one before it
    status, value = ask(base, "/api/runs/compare?run=nothing")
    assert status == 400 and "nothing" in value["error"]
    assert ask(base, "/api/runs/compare")[0] == 400


def test_a_run_gets_a_name_only_from_the_page_itself(page):
    base, token, root = page
    body = {"run": A, "name": "before the fix", "note": "roof"}
    status, value = post(base, token, "/api/runs/mark", body)
    assert status == 200 and value["name"] == "before the fix"
    assert run_records.load_all(root)[0]["note"] == "roof"
    assert post(base, "wrong", "/api/runs/mark", body)[0] == 403
    status, value = post(base, token, "/api/runs/mark", {**body, "run": "../x"})
    assert status == 400
    status, value = post(base, token, "/api/runs/mark", {"run": A, "name": 5})
    assert status == 400
