#!/bin/zsh
# starts my server detached and waits until it runs
export MCLAB_INSTANCE=mansion; cd __W__
python3 -c "
import subprocess
subprocess.Popen(['uv','run','--locked','mclab','server','start','--accept-eula'],start_new_session=True,stdout=open('__S__/srv.log','w'),stderr=subprocess.STDOUT,stdin=subprocess.DEVNULL)"
for i in $(seq 1 60); do uv run --locked mclab server status 2>/dev/null | /usr/bin/grep -q '"running"' && { echo running; exit 0; }; sleep 2; done; echo "not running"
