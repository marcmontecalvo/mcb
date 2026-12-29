"""The tops of the columns of a saved world: python tops.py <region folder> <out.gz> x0 z0 x1 z1"""
import gzip,struct,sys,zlib,glob,os
def nbt(b):
    i=0
    def rd(t):
        nonlocal i
        def u(f,n):
            nonlocal i
            v=struct.unpack_from('>'+f,b,i)[0]; i+=n; return v
        if t==1:return u('b',1)
        if t==2:return u('h',2)
        if t==3:return u('i',4)
        if t==4:return u('q',8)
        if t==5:return u('f',4)
        if t==6:return u('d',8)
        if t==7:
            n=u('i',4); v=b[i:i+n]; i+=n; return v
        if t==8:
            n=u('H',2); v=b[i:i+n].decode('utf8','replace'); i+=n; return v
        if t==9:
            k=u('b',1); n=u('i',4); return [rd(k) for _ in range(n)]
        if t==10:
            d={}
            while True:
                k=u('b',1)
                if k==0:return d
                n=rd(8); d[n]=rd(k)
        if t==11:
            n=u('i',4); v=struct.unpack_from(f'>{n}i',b,i); i+=4*n; return v
        if t==12:
            n=u('i',4); v=struct.unpack_from(f'>{n}Q',b,i); i+=8*n; return v
    i=3+struct.unpack_from('>H',b,1)[0]
    return rd(10)
def unpack(longs,bits,k):
    per=64//bits; return longs[k//per]>>(bits*(k%per))&((1<<bits)-1)
src,out,x0,z0,x1,z1=sys.argv[1],sys.argv[2],*map(int,sys.argv[3:7])
W=x1-x0+1; D=z1-z0+1
tops=[-128]*(W*D); kind=[0]*(W*D); names=['?']; seen=0
for f in glob.glob(src+'/r.*.mca'):
    rx,rz=map(int,os.path.basename(f).split('.')[1:3])
    if (rx*512>x1 or rx*512+511<x0 or rz*512>z1 or rz*512+511<z0): continue
    data=open(f,'rb').read()
    for n in range(1024):
        off=int.from_bytes(data[4*n:4*n+3],'big')*4096
        if not off: continue
        cx=rx*32+n%32; cz=rz*32+n//32
        if cx*16>x1 or cx*16+15<x0 or cz*16>z1 or cz*16+15<z0: continue
        L=int.from_bytes(data[off:off+4],'big'); c=data[off+4]; raw=data[off+5:off+4+L]
        if c==4: raise SystemExit('lz4')
        t=nbt(zlib.decompress(raw) if c==2 else gzip.decompress(raw) if c==1 else raw)
        hm=t.get('Heightmaps',{}).get('MOTION_BLOCKING')
        if t.get('status')!='minecraft:full' or not hm: continue
        seen+=1
        sec={s['Y']:s.get('block_states') for s in t['sections']}
        for k in range(256):
            x=cx*16+k%16; z=cz*16+k//16
            if not(x0<=x<=x1 and z0<=z<=z1): continue
            y=unpack(hm,9,k)-64-1
            bs=sec.get(y>>4); p=bs['palette']; j=0
            if len(p)>1:
                bits=max(4,(len(p)-1).bit_length()); j=unpack(bs['data'],bits,((y&15)<<8)|k)
            s=p[j]
            if isinstance(s,dict) and '' in s: s=s['']
            if isinstance(s,str): s={'id':s}
            if 'id' not in s: raise SystemExit(repr(s))
            name=s['id']; pr=s.get('properties')
            if pr: name+='['+','.join(f'{a}={b}' for a,b in sorted(pr.items()))+']'
            if name not in names: names.append(name)
            m=(x-x0)*D+(z-z0); tops[m]=y+1; kind[m]=names.index(name)
blob='\n'.join([f'{x0} {z0} {W} {D}',*names]).encode()+b'\n\n'
blob+=b''.join(struct.pack('>hB',a,b) for a,b in zip(tops,kind))
open(out,'wb').write(gzip.compress(blob,9,mtime=0))
print(seen,'chunks',len(names),'names',os.path.getsize(out),'bytes, unknown',sum(t==-128 for t in tops),'of',W*D)
from collections import Counter
print(Counter(names[k].split('[')[0] for k in kind).most_common(12)); g=[t for t in tops if t>-128]; print(min(g),max(g))
