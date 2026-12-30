import sqlite3,zlib,glob,json,collections,re
D=sorted(glob.glob('D:/mcb-wt/big-builds/results/companion/2026123*T*/'))[-1]
R=[]
for f in glob.glob(D+'events-B*.sqlite3'):
    db=sqlite3.connect('file:'+f+'?mode=ro',uri=True); cur=None; s=None
    for k,p in db.execute("select kind,payload from events where kind in('walk_finished','plan_accepted','place_block_done') order by sequence"):
        d=json.loads(zlib.decompress(p)); x=d['data']
        if k=='plan_accepted' and x['purpose']=='build':
            if s is None: s=tuple(map(int,re.findall(r'-?\d+',x['start'])[:3]))
        elif k=='walk_finished':
            if x.get('purpose')!='build': s=None; cur=None; continue
            e=[float(v) for v in re.search(r'end=([-\d.,]+)',x['detail']).group(1).split(',')]; t=int(re.search(r'ticks=(\d+)',x['detail']).group(1))
            if x['ok'] and s: cur=[t,abs(e[0]-s[0])+abs(e[2]-s[2]),e[1]-s[1],0,collections.Counter()]; R.append(cur)
            s=None
        elif k=='place_block_done' and cur: cur[3]+=1; cur[4][x.get('placed','').split('[')[0][10:]]+=1
T=sum(r[0] for r in R); print(len(R),'walks',T,'ticks',sum(r[3] for r in R),'blocks')
def tab(name,key):
    g=collections.defaultdict(lambda:[0,0,0])
    for r in R: a=g[key(r)]; a[0]+=1; a[1]+=r[0]; a[2]+=r[3]
    print(name); [print('  ',k,'walks',v[0],'ticks%% %.0f'%(100*v[1]/T),'blocks/walk %.1f'%(v[2]/v[0]),'ticks/walk %.0f'%(v[1]/v[0]),'ticks/block %.1f'%(v[1]/max(1,v[2]))) for k,v in sorted(g.items())]
b=lambda v,s:next((i for i in s if v<=i),999)
tab('distance',lambda r:b(r[1],(0,2,4,8,16,32,64)))
tab('height',lambda r:max(-20,min(20,round(r[2]/3)*3)))
tab('blocks',lambda r:b(r[3],(0,1,2,4,8,16,32,64)))
