#!/bin/bash
# again.sh: stop my driver and my test server, install the built mods, go on with the job. Kills only the driver's own pids.
cd /d/mcb-wt/big-builds; export MCLAB_SHARED_RUNTIME='D:\mcb\runtime' MCLAB_INSTANCE=tower
powershell -NoProfile -Command "Get-CimInstance Win32_Process -Filter \"Name='uv.exe' or Name='python.exe'\" | ? { \$_.CommandLine -match 'scripts/live-build.py.*tower-large.*--go-on live-3f7a64' } | % { Stop-Process -Id \$_.ProcessId -Force -ErrorAction SilentlyContinue; 'driver '+\$_.ProcessId }"
uv run --locked mclab server stop 2>&1 | command tail -n 1
for i in $(seq 25); do uv run --locked mclab server status 2>/dev/null | grep -q '"stopped"' && break; sleep 1; done
uv run --locked mclab server status | head -2
uv run --locked mclab mod-install 2>&1 | command tail -n 2 | cut -c1-200
n=$(ls ../bb-scratch/tower-live-*.log | wc -l); cp ../bb-scratch/tower-live.log ../bb-scratch/tower-live-$((n+1)).log
powershell -NoProfile -Command "\$env:PYTHONUNBUFFERED='1'; Start-Process uv -ArgumentList 'run','--locked','python','scripts/live-build.py','--survival','--build','tests/fixtures/schematics/tower-large.build.json','--origin','100','-60','100','--feet','145','-60','92','--along','x','--bots','10','--check','--go-on','live-3f7a64' -WindowStyle Hidden -RedirectStandardOutput D:/mcb-wt/bb-scratch/tower-live.log -RedirectStandardError D:/mcb-wt/bb-scratch/tower-live.err"
