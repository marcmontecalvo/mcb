import sys,json,time,importlib.util
sys.path.insert(0,'scripts')
from pathlib import Path
from mclab import jobs_client
spec=importlib.util.spec_from_file_location('lb','scripts/live-build.py'); lb=importlib.util.module_from_spec(spec); spec.loader.exec_module(lb)
S='__S__/'
f=Path(S+f'dump-{int(time.time())}'); f.mkdir()
bot=lb.Bot(f,'Looker',(60,-60,40)); bot.enter(True)
w={}
try:
    for box in jobs_client.dump_boxes([[98,-61,98],[270,-18,243]]):
        d=jobs_client.region_dump(bot.bridge,box)
        for c in d['cells']: w[f'{c[0]},{c[1]},{c[2]}']=c[3]
        bot.beat()
finally: bot.leave()
json.dump(w,open(S+'world.json','w')); print(len(w))
