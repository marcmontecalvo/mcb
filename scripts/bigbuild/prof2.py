import collections
S='__S__/'
d=collections.Counter(); n=0; q=collections.Counter()
for l in open(S+'v2.log'):
    if l.startswith('RP'):
        n+=1
        f=l.split()[1:][::-1]
        g=[x for x in f if x.split(':')[0] in('Batch','StandPlan','Scout','WaysOut','ScaffoldMoves','Egress','Scaffolder','WayOut','ShutIn')]
        d[' > '.join(g[:9])]+=1
print(n)
for a,k in d.most_common(22): print(k,a)
