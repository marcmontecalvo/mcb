import json,base64,zlib,gzip,sys
d=json.load(open('tests/fixtures/schematics/mansion-large.build.json'))
raw=base64.b64decode(d['blocks'])
for f in (zlib.decompress,gzip.decompress,lambda b:b):
    try: b=f(raw); break
    except Exception: pass
sx,sy,sz=d['size'];n=sx*sy*sz
import struct
w=len(b)//n
cells=list(b) if w==1 else struct.unpack('<%dH'%n,b)
P=d['palette']
def at(x,y,z): return P[cells[(y*sz+z)*sx+x]].replace('minecraft:','')
if __name__=='__main__':
    x0,y0,z0,x1,y1,z1=map(int,sys.argv[1].split(','))
    for y in range(y0,y1+1):
        print('y',y)
        for z in range(z0,z1+1): print('  z',z,' | '.join(at(x,y,z)[:46] for x in range(x0,x1+1)))
