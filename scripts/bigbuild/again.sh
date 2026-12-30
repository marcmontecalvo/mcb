#!/bin/zsh
# again.sh <log>
. __S__/env.sh; cd __W__; export MCLAB_INSTANCE=mansion
python3 -c "
import subprocess
subprocess.Popen(['caffeinate','-i','uv','run','--locked','python','scripts/live-build.py','--survival','--build','tests/fixtures/schematics/mansion-large.build.json','--origin','100','-60','100','--feet','175','-60','92','--along','x','--bots','10','--check','--again','live-c52153'],start_new_session=True,stdout=open('__S__/$1','w'),stderr=subprocess.STDOUT,stdin=subprocess.DEVNULL)"
