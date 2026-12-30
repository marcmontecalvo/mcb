import sys,json,collections
sys.path.insert(0,'scripts')
from pathlib import Path
from mclab.bridge import Bridge
from mclab import jobs_client
S='__S__/'
import os,time
b=Bridge(Path(S+f'snap-events-{int(time.time())}.sqlite3'))
s=jobs_client.job_snapshot(b,'live-c52153')
json.dump(s,open(S+'snap.json','w'))
st=s['state']; print({k:v for k,v in st.items() if not isinstance(v,(dict,list)) and v not in (None,0,False)})
for i,x in (st.get('bodies') or {}).items():
    print(i[5:9],x.get('state'),x.get('task'),'zone',x.get('zone'),'placed',x.get('placed'),'idle',x.get('idle_ticks'),'walk',x.get('walk_ticks'),'act',x.get('act_ticks'),'fetch',x.get('fetch_ticks'),x.get('failed'),(x.get('phases') or {}).get(st.get('phase'),{}).get('waits'))
print('short',st.get('shortfall'),'special',st.get('special_items'),'deferred',st.get('deferred_count'),'parts',st.get('parts'))
for d in (st.get('deferred') or [])[:12]: print(d)
