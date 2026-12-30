#!/bin/bash
# live.sh: pace and crew of the live build
cd /d/mcb-wt/big-builds; export MCLAB_SHARED_RUNTIME='D:\mcb\runtime' MCLAB_INSTANCE=${I:-tower}
command tail -n 4 ../bb-scratch/${L:-tower-live}.log | cut -c1-120; command tail -n 2 ../bb-scratch/${L:-tower-live}.err | cut -c1-200
PYTHONPATH=scripts timeout 50 uv run --locked python ../bb-scratch/snap.py $1 2>&1 | command tail -n 13 | cut -c1-240
powershell -NoProfile -Command "\$o=Get-CimInstance Win32_OperatingSystem; 'free {0:n1} commit free {1:n1}' -f (\$o.FreePhysicalMemory/1MB),(\$o.FreeVirtualMemory/1MB)"
