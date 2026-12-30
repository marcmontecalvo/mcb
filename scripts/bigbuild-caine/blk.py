# blk.py x,y,z [r]: blocks round a cell, from the test server's last save
import sys,struct,zlib,gzip,time,os
R='D:/mcb/runtime/instances/tower/server/world/dimensions/minecraft/overworld/region/'
def nbt(b):
    p=0
    def u(f):
        nonlocal p; v=struct.unpack_from('>'+f,b,p)[0]; p+=struct.calcsize('>'+f); return v
    def st():
        nonlocal p; n=u('H'); v=b[p:p+n].decode('utf-8','replace'); p+=n; return v
    def pay(t):
        nonlocal p
        if t in(1,2,3,4,5,6): return u(' bhiqfd'[t])
        if t==7: n=u('i'); p+=n; return b[p-n:p]
        if t==8: return st()
        if t==9: k=u('b'); n=u('i'); return [pay(k) for _ in range(n)]
        if t==10:
            d={}
            while (k:=u('b')): 
                n=st(); d[n]=pay(k)
            return d
        n=u('i'); f='i' if t==11 else 'q'; s=struct.calcsize('>'+f)*n; v=struct.unpack_from(f'>{n}{f}',b,p); p+=s; return v
    t=u('b'); st(); return pay(t)
C={}
def chunk(cx,cz):
    if (cx,cz) in C: return C[cx,cz]
    f=open(R+f'r.{cx>>5}.{cz>>5}.mca','rb'); i=((cx&31)+(cz&31)*32)*4; f.seek(i); o=int.from_bytes(f.read(4),'big')
    f.seek((o>>8)*4096); n,k=struct.unpack('>ib',f.read(5)); d=f.read(n-1)
    d=zlib.decompress(d) if k==2 else gzip.decompress(d) if k==1 else d
    C[cx,cz]={s['Y']:s for s in nbt(d)['sections']}; return C[cx,cz]
def block(x,y,z):
    s=chunk(x>>4,z>>4).get(y>>4)
    if not s or 'block_states' not in s: return 'air'
    b=s['block_states']; pal=b['palette']
    if 'data' not in b: e=pal[0]
    else:
        n=max(4,(len(pal)-1).bit_length()); per=64//n; i=((y&15)*16+(z&15))*16+(x&15)
        e=pal[((b['data'][i//per]&(2**64-1))>>(i%per*n))&(2**n-1)]
    if isinstance(e,dict) and '' in e: e=e['']
    if isinstance(e,str): return e.replace('minecraft:','')
    q=e.get('properties') or e.get('Properties') or {}
    return (e.get('id') or e.get('Name')).replace('minecraft:','')+('['+','.join(f'{k}={v}' for k,v in sorted(q.items()) if v not in('false','none'))+']' if q else '')
if __name__=='__main__':
    x,y,z=map(int,sys.argv[1].split(',')); r=int(sys.argv[2]) if len(sys.argv)>2 else 1
    print('saved',time.ctime(os.path.getmtime(R+f'r.{x>>9}.{z>>9}.mca')))
    for yy in range(y+3,y-3,-1):
        print('y',yy)
        for zz in range(z-r,z+r+1): print('  z',zz,' '.join((('*' if (xx,yy,zz)==(x,y,z) else '')+block(xx,yy,zz))[:46].ljust(46) for xx in range(x-r,x+r+1)))
