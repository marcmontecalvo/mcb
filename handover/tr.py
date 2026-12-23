import json,sys
d=json.load(open(sys.argv[1]))
def walk(o,p=''):
    if isinstance(o,dict):
        for k,v in o.items(): walk(v,p+'.'+k)
    elif isinstance(o,list):
        print(p,'list',len(o), json.dumps(o)[:int(sys.argv[2])])
    else: print(p,json.dumps(o)[:200])
t=d.get('trials') or d.get('results') or d
print(list(d)[:20])
walk(t[int(sys.argv[3])] if isinstance(t,list) else t)
