import sqlite3,sys,json,zlib,gzip
f,lo,hi=sys.argv[1],int(sys.argv[2]),int(sys.argv[3]); pat=sys.argv[4].split(',') if len(sys.argv)>4 else None
def dec(b):
    if isinstance(b,str): return b
    for d in (lambda x:x.decode(),lambda x:zlib.decompress(x).decode(),lambda x:gzip.decompress(x).decode()):
        try: return d(b)
        except Exception: pass
    try:
        import zstandard; return zstandard.ZstdDecompressor().decompress(b,max_output_size=10**8).decode()
    except Exception as e: return repr(b[:60])
c=sqlite3.connect(f'file:{f}?mode=ro',uri=True)
for t,k,p in c.execute('select tick,kind,payload from events where tick between ? and ? order by sequence',(lo,hi)):
    if pat and not any(x in (k or '') for x in pat): continue
    print(t,k,dec(p)[:int(sys.argv[5]) if len(sys.argv)>5 else 500])
