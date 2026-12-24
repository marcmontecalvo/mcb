import json
import shutil
from pathlib import Path

import pytest

from mclab.knowledge import KnowledgePackError, load_pack

MINI = Path(__file__).parent / "fixtures" / "knowledge" / "mini"
M = "minecraft:"


def test_lookups_are_immutable():
    k = load_pack(MINI)

    with pytest.raises(TypeError):
        k.items[M + "stick"] = {}  # type: ignore[index]
    with pytest.raises(TypeError):
        k.items[M + "stick"]["stack"] = 1  # type: ignore[index]


def test_unsupported_schema_fails_clearly(tmp_path):
    bad = tmp_path / "pack"
    shutil.copytree(MINI, bad)
    (bad / "items.json").write_text(
        json.dumps({"schema": 2, "items": {}}), encoding="utf-8"
    )

    with pytest.raises(KnowledgePackError, match="unsupported schema 2"):
        load_pack(bad)


def test_missing_file_fails_clearly(tmp_path):
    bad = tmp_path / "pack"
    shutil.copytree(MINI, bad)
    (bad / "blocks.json").unlink()

    with pytest.raises(KnowledgePackError, match="blocks.json"):
        load_pack(bad)
