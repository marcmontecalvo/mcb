import sys,json
from mclab import build_plan
p=json.load(open(f'tests/fixtures/schematics/{sys.argv[1]}.build.json')); o=tuple(map(int,sys.argv[2].split(','))); x,y,z=map(int,sys.argv[3].split(',')); r=int(sys.argv[4])
c=build_plan.Template.from_build(p,o,0).cells
for yy in range(y+3,y-3,-1):
    print('y',yy)
    for zz in range(z-r,z+r+1): print('  z',zz,' '.join(('*' if (xx,yy,zz)==(x,y,z) else '')+c.get((xx,yy,zz),'.').replace('minecraft:','')[:34].ljust(34) for xx in range(x-r,x+r+1)))
