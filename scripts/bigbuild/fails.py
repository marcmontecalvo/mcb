import re,html,glob,sys
n=int(sys.argv[1]) if len(sys.argv)>1 else 400
for f in glob.glob('mcb-core/*/build/test-results/test/*.xml'):
    s=open(f,errors='replace').read()
    for m in re.finditer(r'<testcase name="([^"]+)"[^>]*>\s*<failure message="([^"]*)"',s): print(f.split('.')[-2],m[1],'|',html.unescape(m[2])[:n])
