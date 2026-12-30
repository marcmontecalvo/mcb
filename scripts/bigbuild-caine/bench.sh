#!/bin/bash
# bench.sh <name> <plan> <crew> <ticks> [box]; options in BENCH_OPTS. Runs a snapshot of the compiled classes.
. /d/mcb-wt/bb-scratch/env.sh
D=$S/snap-$1; rm -rf "$D"; mkdir -p "$D"; CP=""; n=0
while IFS= read -r p || [ -n "$p" ]; do p=${p%$'\r'}
  case "$p" in *big-builds*) n=$((n+1)); u=$(cygpath -u "$p"); cp -R "$u" "$D/$n-$(basename "$u")"; p=$(cygpath -w "$D/$n-$(basename "$u")");; esac
  CP="$CP;$p"; done < $S/cp.txt
mapfile -t SP < <(tr -d '\r' < $S/sp.txt)
echo "-cp" > "$D/args"; echo "\"${CP#;}\"" | sed 's/\\/\\\\/g' >> "$D/args"
exec "$(cygpath -u "$JAVA_HOME")/bin/java" -Xmx${HEAP:-3g} -XX:+UseParallelGC -XX:ParallelGCThreads=4 "${SP[@]}" $BENCH_OPTS "@$(cygpath -w "$D/args")" com.vulpine.mcb.core.build.CarriedInBench "$2" "$3" "$4" "${5:-}" > $S/$1.log 2>&1
