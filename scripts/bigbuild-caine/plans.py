import sqlite3,zlib,glob,json,collections,sys
D=sorted(glob.glob('D:/mcb-wt/big-builds/results/companion/20261230T1*/'))[-1]
T=collections.Counter();dur=[];small=[];steps=collections.Counter();st=collections.Counter();lo,hi=10**9,0
for f in glob.glob(D+'events-B*.sqlite3'):
    c=sqlite3.connect('file:'+f+'?mode=ro',uri=True); a={}
    for k,p in c.execute("select kind,payload from events where kind in ('plan_accepted','plan_finished','native_step_failed','walk_finished') order by sequence"):
        d=json.loads(zlib.decompress(p)); t=d['tick']; x=d['data']; lo=min(lo,t);hi=max(hi,t)
        if k=='plan_accepted': a[x['plan_id']]=t
        elif k=='plan_finished' and x['plan_id'] in a:
            w=t-a[x['plan_id']]; dur.append((w,x['expanded'],x['status'])); st[x['status']]+=w
        elif k=='native_step_failed': steps[x.get('reason')]+=1
        else: T[x.get('why')]+=1
dur.sort(); n=len(dur)
print(D,'ticks',lo,hi,'plans',n,'total plan ticks',sum(d[0] for d in dur),'median',dur[n//2][0],'p90',dur[n*9//10][0],'max',dur[-1])
print('by status',st); print('small plans (<=300 nodes) mean ticks',sum(d[0] for d in dur if d[1]<=300)/max(1,sum(d[1]<=300 for d in dur)),'share of ticks',sum(d[0] for d in dur if d[1]<=300))
print('steps failed',steps.most_common(6)); print('walks',T.most_common(8))
