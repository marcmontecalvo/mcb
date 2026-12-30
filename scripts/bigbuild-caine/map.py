# map.py x0,x1 z0,z1 y0,y1: one letter per block, floors from the top
import sys,blk
a,b,c=[tuple(map(int,s.split(','))) for s in sys.argv[1:4]]
def l(n):
    return '.' if n.startswith('air') else 's' if n.startswith('scaff') else '#' if 'concrete' in n or n in('smooth_stone','stone_bricks') else '_' if 'slab' in n else 'L' if 'stairs' in n else 'p' if 'pane' in n else '?'
for y in range(c[1],c[0]-1,-1):
    print('y',y)
    for z in range(b[0],b[1]+1): print('  %4d '%z+''.join(l(blk.block(x,y,z)) for x in range(a[0],a[1]+1)))
