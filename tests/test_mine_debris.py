"""Bots that fetch what the world eater laid bare: done when those pieces are gone."""

import pytest
from test_nether_dig import load


@pytest.fixture(scope="module")
def miner():
    return load("mine-debris")


class Pit:
    """A hole with some pieces. A round takes some of them, and more from the walls."""

    def __init__(self, seen, rounds):
        self.there, self.rounds, self.held, self.asked = set(seen), rounds, 0, []

    def left(self):
        return sorted(self.there)

    def go(self, want):
        self.asked.append(want)
        taken, extra = self.rounds.pop(0)
        self.there -= set(taken)
        self.held += len(taken) + extra
        return "DONE"


A, B, C = (1, 10, 1), (2, 20, 2), (3, 50, 3)


def test_pieces_from_the_walls_do_not_count_for_those_in_the_hole(miner):
    pit = Pit([A, B, C], [([A, B], 1), ([C], 0)])
    assert miner.rounds(pit.left, lambda: pit.held, pit.go) == ([], ["DONE", "DONE"])
    assert pit.asked == [3, 4]


def test_a_round_that_brings_in_nothing_is_the_last(miner):
    pit = Pit([A, B, C], [([A], 0), ([], 0)])
    left, ended = miner.rounds(pit.left, lambda: pit.held, pit.go)
    assert left == [B, C] and len(ended) == 2


def test_more_from_the_walls_is_no_reason_to_stop(miner):
    pit = Pit([A], [([], 1), ([A], 0)])
    assert miner.rounds(pit.left, lambda: pit.held, pit.go)[0] == []
