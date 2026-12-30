import sqlite3,zlib,glob,json,sys
D=sorted(glob.glob('D:/mcb-wt/big-builds/results/companion/2026123*T*/'))[-1]
f=sorted(glob.glob(D+f'events-{sys.argv[1]}_*.sqlite3'))[-1]; n=int(sys.argv[2])
c=sqlite3.connect('file:'+f+'?mode=ro',uri=True); rows=[]
for k,p in c.execute("select kind,payload from events where kind not in('heartbeat','order','received','region_dump_part','job_foreign','job_no_stance','policy_sample','route_progress') order by sequence desc limit ?",(n,)):
    d=json.loads(zlib.decompress(p)); x=d.get('data',d); x.pop('inventory',None); x.pop('collision_boxes',None); rows.append((d.get('tick'),k,json.dumps(x)[:300]))
for r in reversed(rows): print(*r)
