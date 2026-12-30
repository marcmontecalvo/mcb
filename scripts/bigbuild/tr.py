import sys,re,collections
f,end=sys.argv[1],int(sys.argv[2])
cur={};tot=collections.defaultdict(collections.Counter)
for l in open(f):
    m=re.match(r'TR (\d+) (b\d) at (?:Cell\[[^\]]*\]|null) (.*?) \{',l)
    if not m: continue
    t,b,s=int(m[1]),m[2],m[3]
    k=re.sub(r'-?\d+,-?\d+,-?\d+','P',s); k=re.sub(r'for (\d+)',lambda x:'for '+('0' if x[1]=='0' else '1-2' if int(x[1])<3 else '3+'),k); k=re.sub(r'zone \d+:\d+','zone',k)
    if b in cur: tot[b][cur[b][1]]+=t-cur[b][0]
    cur[b]=(t,k)
for b in cur: tot[b][cur[b][1]]+=end-cur[b][0]
for b in sorted(tot): print(b,', '.join(f'{k}={n}' for k,n in tot[b].most_common(9)))
