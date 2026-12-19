import json

from mclab.search_caps import NEAR_MANHATTAN, cap_hits, main, verdict


def events(tmp_path, plans):
    """plans: (plan_id, goal, status, expanded, node_limit), in the Java event shape."""
    rows = [{"type": "hello", "monotonic_ns": 0}]
    for i, (pid, goal, status, expanded, limit) in enumerate(plans):
        rows.append(
            {
                "type": "server_event",
                "monotonic_ns": 1_000_000_000 * (i + 1),
                "payload": {
                    "type": "plan_accepted",
                    "data": {
                        "plan_id": pid,
                        "start": "0,64,0",
                        "goal": ",".join(str(c) for c in goal),
                        "node_limit": limit,
                        "edits": True,
                        "place_supply": 12,
                        "excluded": 0,
                    },
                },
            }
        )
        rows.append(
            {
                "type": "server_event",
                "monotonic_ns": 2_000_000_000 * (i + 1),
                "payload": {
                    "type": "plan_finished",
                    "data": {
                        "plan_id": pid,
                        "status": status,
                        "expanded": expanded,
                        "length": 0,
                    },
                },
            }
        )
    f = tmp_path / "events.jsonl"
    f.write_text("\n".join(json.dumps(r, separators=(",", ":")) for r in rows) + "\n")
    return f


def test_near_hit_is_violation(tmp_path):
    f = events(tmp_path, [("p1", [1, 64, 0], "incomplete", 10000, 10000)])
    (hit,) = cap_hits(f)
    assert hit.near and hit.seconds == 2.0 and hit.manhattan == 1
    assert hit.edits is True and hit.place_supply == 12 and hit.node_limit == 10000
    assert "edits=on" in hit.describe() and "place_supply=12" in hit.describe()
    assert verdict([hit])[0].startswith("VIOLATION 1 near")
    assert main([str(f)]) == 1


def test_far_hit_listed_not_failed(tmp_path):
    far = [NEAR_MANHATTAN + 1, 64, 0]
    f = events(tmp_path, [("p1", far, "incomplete", 4000, 4000)])
    hits = cap_hits(f)
    text, detail = verdict(hits)
    assert not hits[0].near and text.startswith("NONE") and len(detail) == 1
    assert main([str(f)]) == 0


def test_found_and_non_cap_incomplete_ignored(tmp_path):
    f = events(
        tmp_path,
        [
            ("p1", [1, 64, 0], "reached", 10000, 10000),
            ("p2", [1, 64, 0], "found", 10000, 10000),
            ("p3", [1, 64, 0], "incomplete", 500, 10000),
        ],
    )
    assert cap_hits(f) == []
    assert verdict([]) == ("NONE", [])


def test_a_finish_without_an_accepted_plan_is_ignored(tmp_path):
    f = events(tmp_path, [("p1", [1, 64, 0], "incomplete", 10000, 10000)])
    kept = [ln for ln in f.read_text().splitlines() if "plan_accepted" not in ln]
    f.write_text("\n".join(kept) + "\n")
    assert cap_hits(f) == []


def test_a_plan_searched_on_the_way_is_judged_from_where_it_began(tmp_path):
    # The navigator searches the next route while the body walks the one it has
    # (route_prefetch_started); a cap hit there is as much a cap hit, and says so.
    f = events(tmp_path, [("p1", [1, 64, 0], "incomplete", 10000, 10000)])
    f.write_text(f.read_text().replace('"plan_accepted"', '"route_prefetch_started"'))
    (hit,) = cap_hits(f)
    assert hit.near and hit.on_the_way and hit.manhattan == 1
    assert "on the way" in hit.describe()
    assert main([str(f)]) == 1


def test_a_plan_the_body_waited_on_is_not_on_the_way(tmp_path):
    f = events(tmp_path, [("p1", [1, 64, 0], "incomplete", 10000, 10000)])
    (hit,) = cap_hits(f)
    assert not hit.on_the_way and "on the way" not in hit.describe()
