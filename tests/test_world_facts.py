from test_spatial_memory import identity

from mclab.place_graph import Knowledge
from mclab.spatial_memory import MapArchive


def knowledge(tmp_path):
    return Knowledge(MapArchive(tmp_path / "map.db", identity()))


def test_put_supersedes_and_get(tmp_path):
    k = knowledge(tmp_path)
    k.put("structure", "a", {"phase": "build"}, region=[[0, 0, 0], [1, 1, 1]])
    k.put("structure", "a", {"phase": "done"}, region=[[0, 0, 0], [1, 1, 1]])
    assert [f["value"] for f in k.all("structure")] == [{"phase": "done"}]
    assert k.get("structure", "a")["value"] == {"phase": "done"}
    assert k.get("entrance", "a") is None
    k.drop("structure", "a")
    assert k.get("structure", "a") is None


def test_containing_and_near_use_the_box(tmp_path):
    k = knowledge(tmp_path)
    k.put("structure", "a", {}, region=[[0, 0, 0], [4, 4, 4]])
    assert [f["subject"] for f in k.containing("structure", (2, 2, 2))] == ["a"]
    assert k.containing("structure", (5, 2, 2)) == []
    assert k.near("structure", (7, 2, 2), 3)
    assert not k.near("structure", (9, 2, 2), 3)
