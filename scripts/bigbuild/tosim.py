import json,gzip,sys,collections
sys.path.insert(0,'src')
from mclab import boxed
from mclab.knowledge import load_vanilla_pack
S='__S__/'
W=json.load(open(S+'world.json')); O=(100,-60,100); F=(0,64,0)
sh=lambda x,y,z:[x-O[0]+F[0],y-O[1]+F[1],z-O[2]+F[2]]
blocks=collections.defaultdict(list)
for k,v in W.items():
    if 'shulker_box' in v: continue
    blocks[v].append(sh(*map(int,k.split(','))))
P=json.load(gzip.open('__R__/runtime/instances/mansion/server/world/mcb-projects/live-c52153.progress.json.gz'))['progress']
tri=lambda l:[c for i in range(0,len(l),3) for c in sh(*l[i:i+3])]
P['scaffolds']={k:tri(v) for k,v in P['scaffolds'].items()}
bx=[P['boxes'][i:i+3] for i in range(0,len(P['boxes']),3)]
P['boxes']=tri(P['boxes']); P['elapsed']=0; P['milestones']={'site_ready':0}
plan=json.load(open('tests/fixtures/schematics/mansion-large.build.json'))
pack=load_vanilla_pack(); loads=boxed.boxes(boxed.bill(plan,pack),pack)
print(str(loads[0])[:300])
print(len(loads),len(bx),P['scaffolds'].keys())
stock=[]
def pairs(l):
    out=[]
    def walk(o):
        if isinstance(o,dict):
            i=o.get('id') or o.get('item'); n=o.get('count')
            if isinstance(i,str) and n and 'shulker' not in i: out.append((i,n)); return
            for v in o.values(): walk(v)
        elif isinstance(o,list):
            for v in o: walk(v)
    walk(json.loads(l['item'].split('shulker_box',1)[1])); return out
for i in range(len(bx)):
    l=loads[i] if i<len(loads) else {}
    c=collections.Counter()
    items=pairs(l)
    for k,n in items: c[k]+=n
    stock.append(dict(c))
KIT={"minecraft:iron_pickaxe":1,"minecraft:iron_axe":1,"minecraft:iron_shovel":1,"minecraft:iron_hoe":1,"minecraft:shears":1,"minecraft:cooked_beef":64,"minecraft:scaffolding":128,"minecraft:dirt":64}
bodies={f'b{i}':[40+6*i,64,-14] for i in range(10)}
json.dump(dict(blocks=blocks,boxes=[sh(*b) for b in bx],stock=stock,bodies=bodies,bags={b:KIT for b in bodies},progress=P),open(S+'live.json','w'))
