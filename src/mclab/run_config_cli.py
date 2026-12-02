"""CLI adapter for the shared run contract; parser defaults never override presets."""

import argparse
import json
import sys
from pathlib import Path

from mclab.paths import ROOT
from mclab.run_config import resolve_config


def parse_run(parser, test, argv=None):
    """Return a legacy runner namespace and the JSON-compatible resolved snapshot."""
    parser.add_argument("--run-config", type=Path, help="shared JSON run config")
    parser.add_argument("--preset", help="preset name in config/presets")
    parser.add_argument(
        "--print-config", action="store_true", help="resolve and print without running"
    )
    for action in parser._actions:
        if action.dest != "help":
            action.default = argparse.SUPPRESS
            action.required = False
    explicit = vars(parser.parse_args(argv))
    source = explicit.pop("run_config", None)
    preset = explicit.pop("preset", None)
    print_config = explicit.pop("print_config", False)
    overrides = {
        "run": {
            name: str(value) if isinstance(value, Path) else value
            for name, value in explicit.items()
        }
    }
    try:
        base = json.loads(source.read_text(encoding="utf-8")) if source else None
        config = resolve_config(test, preset=preset, base=base, overrides=overrides)
        from mclab.run_launch import prepare_config

        config = prepare_config(config)
        run = config["run"]
        if run["start"] is None and (test == "gather" or not run.get("resume")):
            raise ValueError("--start is required without --resume")
    except (OSError, ValueError, TypeError) as error:
        parser.error(str(error))
    if print_config:
        print(json.dumps(config, indent=2, allow_nan=False))
        parser.exit()
    values = {key: value for key, value in run.items() if key not in {"test", "gather"}}
    for key in ("build", "resume"):
        if values.get(key) is not None:
            values[key] = ROOT / values[key]
    return argparse.Namespace(**values), config


def invocation():
    return sys.argv[1:]
