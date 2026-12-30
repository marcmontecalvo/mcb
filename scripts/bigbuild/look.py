import json,sys
S='__S__/'
sys.path.insert(0,S); a=sys.argv[1]; sys.argv=['x']
import cells as C
W=json.load(open(S+'world.json'))
x,y,z=map(int,a.split(','))
sh=lambda s:s.replace('minecraft:','').split('[')[0][:14] or 'air'
for dy in (3,2,1,0,-1,-2):
    print('y',y+dy)
    for dz in range(-3,4):
        row=[]
        for dx in range(-3,4):
            w=W.get(f'{x+dx},{y+dy},{z+dz}','minecraft:air'); lx,ly,lz=x+dx-100,y+dy+60,z+dz-100
            p='minecraft:'+C.at(lx,ly,lz) if 0<=lx<C.sx and 0<=ly<C.sy and 0<=lz<C.sz else '?'
            row.append((sh(w) if sh(w)!='air' else '.')+('' if sh(w)==sh(p) else '('+sh(p)+')'))
        print('  z',z+dz,' | '.join(f'{r:22}' for r in row))
