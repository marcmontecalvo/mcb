import sys,json,time
sys.path.insert(0,'scripts')
from pathlib import Path
from mclab.bridge import Bridge
from mclab import jobs_client
d=Path('D:/mcb-wt/bb-scratch/snaps'); d.mkdir(exist_ok=True)
for f in d.glob('*.sqlite3*'):
    try: f.unlink()
    except OSError: pass
b=Bridge(d/f'{int(time.time())}.sqlite3')
s=jobs_client.job_snapshot(b,sys.argv[1]); st=s['state']; json.dump(s,open(d/'snap.json','w'))
print({k:v for k,v in st.items() if not isinstance(v,(dict,list)) and v not in (None,0,False)})
for i,x in (st.get('bodies') or {}).items():
    print(i[5:9],x.get('state'),x.get('task'),x.get('cell'),'placed',x.get('placed'),'idle',x.get('idle_ticks'),'walk',x.get('walk_ticks'),'act',x.get('act_ticks'),'fetch',x.get('fetch_ticks'),x.get('failed'))
print('short',str(st.get('shortfall'))[:300],'deferred',st.get('deferred_count'))
