#!/bin/zsh
# samp.sh <from> <crew> <ticks> <delay> <samples> [box]: resume, sample, print the hot paths and the pace
. __S__/env.sh; cd __W__
g :building:testClasses :building:jar :reach:jar :sim:jar :supply:jar :base:jar > $S/t.log 2>&1 || { /usr/bin/grep -A3 "error:" $S/t.log | head; exit 1; }
P=$PWD/tests/fixtures/schematics/mansion-large.build.json
(BENCH_OPTS="-Dbench.from=$S/sv/$1 -Dbench.trace=b0,b1,b2,b3,b4,b5,b6,b7" $S/bench.sh t4 $P $2 $3 $6 &); sleep $4
for i in $(seq 1 $5); do PP=$(pgrep -f snap-t4 | tail -1); [ -z "$PP" ] && break; $JAVA_HOME/bin/jstack $PP 2>/dev/null | awk '/^"main"/{p=1} p&&/^$/{exit} p'; echo ---; done > $S/stacks.txt
python3 - <<'P'
import collections,re
t=open('__S__/stacks.txt').read().split('---')
paths=collections.Counter()
for s in t:
    fr=[re.sub(r'^(?:com\.vulpine\.mcb\.core\.)','',m) for m in re.findall(r'at ([^\n]+)',s)]
    fr=[re.sub(r'\(.*?:(\d+)\)',r':\1',x) for x in fr if 'build.' in x or 'reach.Batch' in x or 'reach.WalkBack.m' in x or 'reach.Walks' in x or 'nav.' in x or 'supply.' in x]
    fr=[x for x in fr if 'BuildJob' not in x and 'CarriedIn' not in x and 'Metered' not in x and 'ambda' not in x][::-1]
    paths[' > '.join(x.replace('build.','') for x in fr[3:10])]+=1
print(len(t),'samples')
for p,n in paths.most_common(12): print(n,p)
P
while pgrep -f snap-t4 >/dev/null; do sleep 1; done
/usr/bin/grep -E "^T |^END" $S/t4.log | cut -c1-130; python3 $S/tr.py $S/t4.log $3 | cut -c1-260
