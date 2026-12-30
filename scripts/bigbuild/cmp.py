import json,importlib.util,collections,sys
sys.path.insert(0,'scripts')
spec=importlib.util.spec_from_file_location('lb','scripts/live-build.py'); lb=importlib.util.module_from_spec(spec); spec.loader.exec_module(lb)
S='__S__/'
W=json.load(open(S+'world.json')); plan=json.load(open('tests/fixtures/schematics/mansion-large.build.json'))
cells=lb.mended(lb.build_plan.Template.from_build(plan,(100,-60,100),0).cells)
air='minecraft:air'; c=collections.Counter(); ex={}
for p,want in cells.items():
    now=W.get(','.join(map(str,p)),air)
    if lb.state_matches(want,now) or (want in lb.AIRS and now in lb.AIRS): continue
    n=lambda s:s.split('[')[0].replace('minecraft:','')
    k=(n(want),n(now)); c[k]+=1; ex.setdefault(k,[]).append((p,want[10:80],now[10:80]))
print(len(cells),sum(c.values()))
for k,v in c.most_common(): print(v,k,ex[k][:9])
