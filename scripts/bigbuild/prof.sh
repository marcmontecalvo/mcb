#!/bin/zsh
# prof.sh <save> <crew> <ticks>: where the reads of the decisions go
. __S__/env.sh; cd __W__; cp mcb-core/reach/src/main/java/com/vulpine/mcb/core/reach/Effort.java __S__/effort.txt; python3 __S__/prof.py
g :building:testClasses :building:jar :reach:jar > __S__/t.log 2>&1; cp __S__/effort.txt mcb-core/reach/src/main/java/com/vulpine/mcb/core/reach/Effort.java; /usr/bin/grep "error:" -A2 __S__/t.log
BENCH_OPTS="-Dbench.from=__S__/sv/$1 -Dbench.left=0" STALE_OK=1 __S__/bench.sh v2 __W__/tests/fixtures/schematics/mansion-large.build.json $2 $3 > /dev/null 2>&1
python3 __S__/prof2.py
