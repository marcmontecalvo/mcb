import sqlite3,sys,zlib,json
c=sqlite3.connect('file:'+sys.argv[1]+'?mode=ro',uri=True)
a,b,n=int(sys.argv[2]),int(sys.argv[3]),int(sys.argv[4])
for k,p in c.execute("select kind,payload from events where type='server_event' order by sequence"):
    try:p=zlib.decompress(p)
    except Exception:pass
    try:e=json.loads(p)
    except Exception:continue
    t=e.get('tick',-1)
    if a<=t<=b and k not in('received','trial_done'):print(t,k,json.dumps(e.get('data'))[:n])
