import json,sys
d=json.load(open(sys.argv[1]))
def rows(o):
    if isinstance(o,dict):
        if 'end' in o and 'killed' in o: yield o; return
        for v in o.values(): yield from rows(v)
    elif isinstance(o,list):
        for v in o: yield from rows(v)
for r in rows(d):
    print({k:str(r[k])[:160] for k in ('end','killed','survived','seconds','health','hits','shots','picks','ends','kill_types','hurt_by','failures') if k in r})
