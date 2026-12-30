import re
p='mcb-core/reach/src/main/java/com/vulpine/mcb/core/reach/Effort.java'; s=open(p).read()
m=re.search(r'(void add\(\) \{)',s)
s=s.replace(m[1],m[1]+'''
        if (++N % 20000 == 0) {
            StringBuilder b = new StringBuilder("RP ");
            for (StackTraceElement f : new Throwable().getStackTrace()) {
                String n = f.getFileName();
                if (n == null || !f.getClassName().contains("mcb") || n.startsWith("Effort") || n.startsWith("ReachWorld") || n.startsWith("Metered") || n.startsWith("RouteGeo") || n.startsWith("RouteMo")) continue;
                if (n.startsWith("SimBuild") || n.startsWith("BuildJob")) break;
                b.append(n.replace(".java", "")).append(':').append(f.getLineNumber()).append(' ');
            }
            System.out.println(b);
        }''',1)
i=s.index('{',s.index('class Effort'))+1
s=s[:i]+'\n    static long N;'+s[i:]
open(p,'w').write(s)
