"""The same command surface is used in PowerShell and VS Code tasks."""

import argparse
import json
import subprocess
import sys
from datetime import UTC, datetime
from pathlib import Path
from uuid import uuid4

from mclab import backends, bootstrap, modbuild, server
from mclab.paths import (
    ROOT,
    RUNTIME,
    SERVER,
    config,
    config_ports,
    lock,
    read_json,
    write_json,
)


def doctor() -> dict:
    settings = config()
    checks = []
    try:
        result = subprocess.run(
            [str(bootstrap.java()), "-version"],
            capture_output=True,
            text=True,
            timeout=10,
            check=True,
        )
        checks.append(
            {
                "check": "project_jdk",
                "ok": 'version "25.' in result.stderr,
                "observed": result.stderr.splitlines()[0],
            }
        )
    except (OSError, RuntimeError, subprocess.SubprocessError) as error:
        checks.append({"check": "project_jdk", "ok": False, "error": str(error)})
    for name, artifact in lock()["artifacts"].items():
        path = RUNTIME / "downloads" / artifact["name"]
        checks.append(
            {
                "check": "checksum:" + name,
                "ok": path.exists() and bootstrap.sha256(path) == artifact["sha256"],
            }
        )
    for key in config_ports(settings):
        checks.append(
            {
                "check": key,
                "available": server.port_free(settings[key]),
                "port": settings[key],
            }
        )
    for name, relative in {
        "minecraft_server": "server.jar",
        "fabric_launcher": "fabric-server-launch.jar",
        "carpet": "mods/" + lock()["artifacts"]["carpet"]["name"],
        "fabric_api": "mods/" + lock()["artifacts"]["fabric_api"]["name"],
    }.items():
        path = SERVER / relative
        checks.append(
            {
                "check": "installed:" + name,
                "ok": path.exists()
                and bootstrap.sha256(path) == lock()["artifacts"][name]["sha256"],
            }
        )
    checks.append({"check": "installed:project_mods", "ok": modbuild.installed()})
    checks.append(
        {
            "check": "eula",
            "ok": (SERVER / "eula.txt").exists()
            and "eula=true" in (SERVER / "eula.txt").read_text().splitlines(),
        }
    )
    properties = SERVER / "server.properties"
    checks.append(
        {
            "check": "continuous_ticks_when_empty",
            "ok": properties.exists()
            and "pause-when-empty-seconds=-1" in properties.read_text().splitlines(),
        }
    )
    result = {"schema_version": 1, "checks": checks, "server": server.status()}
    write_json(ROOT / "results/doctor.json", result)
    return result


def main() -> int:
    if sys.argv[1:2] == ["run"]:
        from mclab.run_launch import main as launch_main

        return launch_main(sys.argv[2:])
    if sys.argv[1:2] == ["runs"]:
        from mclab.run_history import main as runs_main

        return runs_main(sys.argv[2:])
    if sys.argv[1:2] == ["ladder"]:
        from mclab.combat_ladder import main as ladder_main

        return ladder_main(sys.argv[2:])
    if sys.argv[1:2] == ["arena"]:
        from mclab.arena_cli import main as arena_main

        return arena_main(sys.argv[2:])
    if sys.argv[1:2] == ["qual"]:
        from mclab import qualification_battery

        return qualification_battery.qual(sys.argv[2:])
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("run", help="launch a shared run config (run --help)")
    sub.add_parser("qual", help="every live check, then a table (qual --help)")
    sub.add_parser("runs", help="build/gather attempts per build key (runs --help)")
    sub.add_parser("ladder", help="the mob ladder per mob, crew and kit (--help)")
    sub.add_parser("companion-service", help="run the in-game /mcb command listener")
    sub.add_parser("bootstrap")
    sub.add_parser("doctor")
    sub.add_parser("mod-install")
    models = sub.add_parser("models").add_subparsers(dest="operation", required=True)
    models.add_parser("probe").add_argument("--backend")
    inst = sub.add_parser("instance", help="extra lab servers: create | list | remove")
    inst_sub = inst.add_subparsers(dest="operation", required=True)
    inst_sub.add_parser("create").add_argument("name")
    inst_sub.add_parser("list")
    inst_sub.add_parser("remove").add_argument("name")
    srv = sub.add_parser("server").add_subparsers(dest="operation", required=True)
    srv.add_parser("start").add_argument("--accept-eula", action="store_true")
    srv.add_parser("stop")
    srv.add_parser("status")
    schem = sub.add_parser("schematic").add_subparsers(dest="operation", required=True)
    convert = schem.add_parser("convert")
    convert.add_argument("input", type=Path)
    convert.add_argument("-o", "--output", type=Path)
    convert.add_argument("--knowledge", type=Path, help="knowledge/<pack_id>")
    convert.add_argument(
        "--trees",
        choices=("grown", "drawn"),
        default="grown",
        help="grown: a survival build grows natural trees from saplings (default); "
        "drawn: it copies every log and leaf",
    )
    convert.add_argument(
        "--ground",
        choices=("auto", "keep", "leave"),
        default="auto",
        help="the ground it was cut out with: keep (built too), leave (what is there "
        "stays) or auto (left out when it is a whole hill)",
    )
    args = parser.parse_args()
    try:
        match args.command:
            case "instance":
                from mclab import instances

                match args.operation:
                    case "create":
                        result = {
                            "config": instances.create(args.name),
                            "use": f"$env:MCLAB_INSTANCE='{args.name}'",
                        }
                    case "list":
                        result = instances.listing()
                    case _:
                        instances.remove(args.name)
                        result = {"removed": args.name}
            case "companion-service":
                from mclab import companion_service

                companion_service.run()
            case "schematic":
                from mclab import schematic

                output = args.output or args.input.with_suffix(".build.json")
                built = schematic.convert(
                    args.input, output, args.knowledge, args.ground, args.trees
                )
                for item, count in built["materials"].items():
                    print(f"{count:>7}  {item}")
                for old, new in built.get("renamed", {}).items():
                    print(f"  RENAMED {old} -> {new}")
                for flag in built["flags"]:
                    print(f"  FLAG {flag['count']}x {flag['state']}: {flag['how']}")
                result = {
                    "output": str(output),
                    "size": built["size"],
                    "grown_trees": len(built.get("trees", ())),
                    "palette_entries": len(built["palette"]),
                }
                if "ground" in built:
                    result["ground"] = (
                        f"left out; set layer {built['ground']} (counted from 0) "
                        "level with the ground, or convert with --ground keep"
                    )
            case "bootstrap":
                server.assert_stopped()
                result = bootstrap.bootstrap()
            case "doctor":
                result = doctor()
            case "mod-install":
                result = modbuild.install()
            case "models":
                specs = read_json(ROOT / "config/backends.json")["backends"]
                if args.backend:
                    specs = [s for s in specs if s["name"] == args.backend]
                    if len(specs) != 1:
                        raise ValueError("Select exactly one configured backend")
                outcomes = backends.probe_config(specs)
                result = {
                    "schema_version": 1,
                    "run_id": "probe-" + uuid4().hex[:12],
                    "status": "not_ready"
                    if any(o["status"] == "not_ready" for o in outcomes)
                    else "complete"
                    if outcomes
                    else "skipped_no_configured_backends",
                    "backends": outcomes,
                }
                write_json(ROOT / "results/provider_probes/latest.json", result)
                stamp = datetime.now(UTC).strftime("%Y%m%dT%H%M%S%fZ")
                write_json(ROOT / "results/provider_probes" / (stamp + ".json"), result)
            case "server":
                if args.operation == "start":
                    result = server.start(args.accept_eula)
                else:
                    result = (
                        server.stop() if args.operation == "stop" else server.status()
                    )
        print(json.dumps(result, indent=2))
        if args.command == "doctor":
            return 0 if all(c.get("ok", True) for c in result["checks"]) else 1
        if args.command == "models":
            return 1 if result["status"] == "not_ready" else 0
        return 0
    except (OSError, ValueError, RuntimeError) as error:
        print(json.dumps({"error": str(error)}), file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
