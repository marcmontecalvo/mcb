#!/bin/bash
# js.sh [n]: where the test server's main thread is, over n samples
PID=$(powershell -NoProfile -Command "(Get-NetTCPConnection -LocalPort 25585 -State Listen).OwningProcess" | tr -d '\r')
JS="/d/mcb/runtime/toolchains/jdk/jdk-25.0.4.1+1/bin/jstack.exe"; O=/d/mcb-wt/bb-scratch/js.txt; rm -f $O
for i in $(seq 1 ${1:-60}); do "$JS" $PID 2>/dev/null | command awk '/^"Server thread"/{p=1} p{print} p&&/^$/{exit}' >> $O; done
python - <<'P'
import re,collections
t=open('D:/mcb-wt/bb-scratch/js.txt').read().split('"Server thread"')[1:]
c=collections.Counter(); w=0
for s in t:
    fr=[(a.split('.')[-1],b) for a,b in re.findall(r'at (?:[\w@./]*/)?([\w.$]+)\.([\w$<>]+)\(',s)]
    if any(b in('waitUntilNextTick','managedBlock') for a,b in fr): w+=1; continue
    for x in set(f'{a}.{b}' for a,b in fr): c[x]+=1
print('samples',len(t),'waiting',w)
print(' | '.join(f'{n} {k}' for k,n in c.most_common(60) if not k.startswith(('Minecraft','Thread','Dedicated','HashMap','BodyMod'))))
P
