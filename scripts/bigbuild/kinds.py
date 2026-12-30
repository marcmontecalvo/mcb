import re,collections,sys
c=collections.Counter(); ex={}
for l in open(sys.argv[1]):
    m=re.match(r'LEFT Cell\[x=(-?\d+), y=(\d+), z=(-?\d+)\] (\S+) (.*)',l)
    if not m: continue
    if m[4]=='PLACE': k=('PLACE',m[5].split()[0], re.sub(r'minecraft:|\[.*','',next(w for w in m[5].split() if w.startswith('minecraft:'))))
    else: k=(m[4],re.sub(r'\[.*','',m[5].split()[0]))
    c[k]+=1; ex.setdefault(k,[]).append(','.join(m.groups()[:3]))
for k,n in c.most_common(40): print(n,k,ex[k][:3])
