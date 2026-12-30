import json,sys
S='__S__/'
sys.path.insert(0,S); args=sys.argv[1:]; sys.argv=['x']
import cells as C
W=json.load(open(S+'world.json'))
N={(0,0,0):'self',(0,0,-1):'N',(0,0,1):'S',(-1,0,0):'W',(1,0,0):'E',(0,1,0):'up',(0,-1,0):'down'}
for a in args:
    x,y,z=map(int,a.split(',')); y0=y
    print('==',a)
    for d,n in N.items():
        lx,ly,lz=x+d[0],y+d[1]-64,z+d[2]
        w=W.get(f'{lx+100},{ly-60},{lz+100}','air').replace('minecraft:','')
        p=C.at(lx,ly,lz) if 0<=lx<C.sx and 0<=ly<C.sy and 0<=lz<C.sz else '?'
        print(f'   {n:5} has {w[:58]:58} drawn {p[:70]}')
