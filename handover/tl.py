import sqlite3,zlib,json,sys
db,a,b,mx=sys.argv[1],int(sys.argv[2]),int(sys.argv[3]),int(sys.argv[4]);want=set(sys.argv[5].split(','))if len(sys.argv)>5 else None
c=sqlite3.connect('file:%s?mode=ro'%db,uri=True)
for t,k,p in c.execute("select type,kind,payload from events where type in ('server_event','request')"):
    if want and k not in want: continue
    try:p=zlib.decompress(p)
    except Exception:pass
    j=json.loads(p);tk=j.get('tick',-1)
    if t=='server_event' and not a<=tk<=b: continue
    if t=='request' and not want: continue
    print(tk,k,json.dumps(j.get('data',j),separators=(',',':'))[:mx])
