"""What planted, stacked, lit and struck blocks cost (mclab.tend); TendCostsTest in
mcb-core/building reads the same table."""

import json
from pathlib import Path

import pytest

from mclab.schematic import state_materials

COSTS = json.loads(Path("tests/fixtures/tend-costs.json").read_text(encoding="utf-8"))
PACK = json.loads(
    Path("knowledge/26.4.1-100311144da6/blocks.json").read_text(encoding="utf-8")
)["blocks"]


@pytest.mark.parametrize("state", COSTS)
def test_costs(state):
    for blocks in (PACK, None):
        items, flag = state_materials(state, blocks)
        assert (dict(items), flag) == (COSTS[state], None)
