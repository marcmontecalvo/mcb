import sys,json
sys.path[:0]=['src','D:/mcb-wt/bb-scratch']
import blk
from mclab import build_plan
p=json.load(open('tests/fixtures/schematics/tower-large.build.json'))
ok=n=0; top=-99
for (x,y,z),s in build_plan.Template.from_build(p,(100,-60,100),0).cells.items():
    if s.split('[')[0] in('minecraft:air','air'): continue
    n+=1
    if y>40: continue
    if blk.block(x,y,z).split('[')[0]==s.split('[')[0].replace('minecraft:',''): ok+=1; top=max(top,y)
print('right blocks in the save',ok,'of',n,'highest y',top)
