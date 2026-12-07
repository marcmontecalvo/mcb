"""TeamsView: who is on whose team, from one ``GET /teams`` snapshot."""

from mclab.team_view import TeamsView

SNAPSHOT = {
    "arena": "duel",
    "mode": "teams",
    "match_id": "m1",
    "teams": {
        "blue": {"members": ["MCBot", "MCBot2"]},
        "red": {"members": ["Ann", "Bob"]},
    },
}


def test_it_reads_the_match_and_the_rosters():
    view = TeamsView(SNAPSHOT)
    assert (view.arena, view.mode, view.match_id) == ("duel", "teams", "m1")
    assert view.team_names() == ["blue", "red"]
    assert view.members_of("red") == ["Ann", "Bob"] and view.members_of("x") == []


def test_team_lookups_ignore_case_and_unknown_names():
    view = TeamsView(SNAPSHOT)
    assert view.team_of("mcbot2") == "blue" and view.team_of("Zed") is None
    assert view.team_of(None) is None
    assert view.same_team("MCBot", "mcbot2") and not view.same_team("MCBot", "Ann")
    assert not view.same_team("Zed", "Yan")


def test_teammates_and_enemies_exclude_the_asker_and_its_own_team():
    view = TeamsView(SNAPSHOT)
    assert view.teammates_of("MCBot") == ["MCBot2"]
    assert view.enemies_of("MCBot") == ["Ann", "Bob"]
    assert view.teammates_of("Zed") == [] and view.enemies_of("Zed") == []


def test_no_snapshot_is_no_teams():
    for view in (TeamsView(), TeamsView({"teams": {"a": None}})):
        assert view.team_of("MCBot") is None
    assert TeamsView().team_names() == []
