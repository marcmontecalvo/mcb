import json,sys
d=json.load(open(sys.argv[1]))
for r in d['runs']:
    print(r['seconds'], r['winner'])
    bs=r['bots']; it=bs.items() if isinstance(bs,dict) else enumerate(bs)
    for k,b in it:
        print('  ',k,{x:b.get(x) for x in('team','died','killed_by','hurt_by','hits','damage','picks','job_state','error')})
