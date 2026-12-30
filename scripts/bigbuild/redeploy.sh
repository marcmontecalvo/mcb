#!/bin/zsh
# redeploy.sh <log>: new mods into my server, and the mansion goes on
. __S__/env.sh; cd __W__; export MCLAB_INSTANCE=mansion
(sh mcb-body/gradlew -p mcb-body assemble --rerun-tasks && sh mcb-lab/gradlew -p mcb-lab assemble --rerun-tasks) > __S__/mods.log 2>&1 || { tail -5 __S__/mods.log; exit 1; }
p=$(pgrep -f "bin/python3 scripts/live-build.py --survival" | head -1); [ -n "$p" ] && kill -INT $p; for i in $(seq 1 30); do kill -0 $p 2>/dev/null || break; sleep 1; done
uv run --locked mclab server stop > __S__/stop.log 2>&1; for i in $(seq 1 45); do uv run --locked mclab server status 2>/dev/null | /usr/bin/grep -qE '"(stopped|exited)"' && break; sleep 2; done
uv run --locked mclab mod-install > __S__/inst.log 2>&1 || { tail -5 __S__/inst.log; exit 1; }
__S__/server.sh
python3 -c "
import subprocess
subprocess.Popen(['caffeinate','-i','uv','run','--locked','python','scripts/live-build.py','--survival','--build','tests/fixtures/schematics/mansion-large.build.json','--origin','100','-60','100','--feet','175','-60','92','--along','x','--bots','10','--check','--go-on','live-c52153'],start_new_session=True,stdout=open('__S__/$1','w'),stderr=subprocess.STDOUT,stdin=subprocess.DEVNULL)"
