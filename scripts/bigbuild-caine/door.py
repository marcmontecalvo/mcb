import re,html,sys
s=open(sys.argv[1],encoding='utf-8').read()
for m in re.finditer(r'<testcase name="([^"]*)"[^>]*time="([\d.]+)"(/>|>\s*<failure message="([^"]*))',s):
    t=html.unescape(m[4] or ''); print(m[1],m[2],'ok' if not t else re.findall(r'stop=\w+|done=\d+|elapsed_ticks=\d+',t)[:3])
