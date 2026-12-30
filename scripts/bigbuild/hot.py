import collections,re,sys
t=open('__S__/st.txt').read().split('=====')
c=collections.Counter(); paths=collections.Counter()
for s in t:
    f=[re.sub(r'\(.*?:(\d+)\)',r':\1',m).split('com.vulpine.mcb.core.')[-1] for m in re.findall(r'at ([^\n]+)',s)]
    f=[x for x in f if 'ambda' not in x and 'java' not in x]
    for x in set(re.sub(r':\d+','',y) for y in f): c[x]+=1
    paths[' > '.join(f[:5][::-1])]+=1
print(len(t),'samples')
for k,v in c.most_common(45): print(v,k)
print()
for k,v in paths.most_common(8): print(v,k)
