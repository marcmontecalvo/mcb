# usage: cycle.sh <server pid> <host pid>
S=/private/tmp/claude-501/s/454419242024/scratchpad; cd /Users/marc/repos/mcb-wt/abilities; export MCLAB_INSTANCE=play-abil
L=/Users/marc/repos/mcb/runtime/instances/play-abil/server/logs/latest.log
sh $S/gr.sh mcb-body build -x test -q 2>&1 | tail -15 || exit 1
kill -TERM $2; sleep 3; uv run --locked mclab server stop 2>&1 | tail -2
while kill -0 $1 2>/dev/null; do sleep 1; done
I=$(stat -f %i $L)
uv run --locked mclab mod-install 2>&1 | tail -1
uv run --locked mclab server start --accept-eula 2>&1 | tail -1
n=0; until [ "$(stat -f %i $L)" != "$I" ] && /usr/bin/grep -q 'Done (' $L; do sleep 2; n=$((n+1)); [ $n -gt 60 ] && { echo server not up; exit 1; }; done
nohup uv run --locked python -m mclab.companion_host > $S/host.log 2>&1 </dev/null &
sleep 12; pgrep -fl 'mclab.companion_host' | cut -c1-90; tail -2 $S/host.log | cut -c1-200
