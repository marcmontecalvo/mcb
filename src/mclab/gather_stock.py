"""Which of what the body holds is spoken for (Java: ``HeldStock``).

What is held counts first toward the wants that name it, so only what is over them is
free to be used up.
"""

from __future__ import annotations

from collections.abc import Iterable, Mapping
from typing import NamedTuple


class HeldStock(NamedTuple):
    kept: Mapping[str, int]  # how many of each held item the wants keep
    # the part of `kept` that no want names the item for: held for a group, and never
    # taken from stock
    aside: Mapping[str, int]


FREE = HeldStock({}, {})

# a want for any of some items: (the items, how many of them together)
Quota = tuple[tuple[str, ...], int]


def held_stock(
    wants: Mapping[str, int],
    quotas: Iterable[Quota],
    held: Mapping[str, int],
    carried: Mapping[str, int] | None = None,
) -> HeldStock:
    """What `wants`, by item, and `quotas` keep of what is `held`. A group counts only
    what is `carried` (all of `held` unless given)."""
    carried = held if carried is None else carried
    kept = {i: n for i, want in wants.items() if (n := min(held.get(i, 0), want)) > 0}
    aside: dict[str, int] = {}
    for members, count in quotas:
        # A member asked for by name serves its group too; the rest of the quota
        # comes from the largest stocks.
        left = count - sum(kept.get(i, 0) for i in members)
        for item in sorted(members, key=lambda i: (-carried.get(i, 0), i)):
            more = min(carried.get(item, 0) - kept.get(item, 0), left)
            if more <= 0:
                continue
            kept[item] = kept.get(item, 0) + more
            aside[item] = aside.get(item, 0) + more
            left -= more
    return HeldStock(kept, aside)
