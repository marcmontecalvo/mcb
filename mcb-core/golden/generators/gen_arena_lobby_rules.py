"""Records the Python lobby: scripts of steps -> reply, refusal, changed snapshot keys, launches."""
import gzip, json, random, sys, tempfile, copy
from pathlib import Path
from mclab.arena_lobby import ArenaLobby, LobbyError
from mclab.arena_kit_directory import KitDirectoryError

from mclab import arena_kit_directory as akd
MODES = sorted(akd.KIT_MODES); PICK = next(m for m in MODES if "class" in m or "picker" in m or "choice" in m)
KITS = [("sword+axe+spear+bow+trident+shield+armor+food+potions", "Full Kit"), ("tank", "Tank"), ("archer", "Archer"), ("mace_diver", "Mace Diver")]

class Kits:
    def __init__(s): s.k = [{"id": i, "name": n, "description": "", "builtin": False, "tags": []} for i, n in KITS]
    def has_kit(s, i): return any(k["id"] == i for k in s.k)
    def list_kits(s, include_compiled=False): return copy.deepcopy(s.k)
    def clone_and_tweak(s, source, name, new_id=None, **kw):
        if not s.has_kit(source): raise KitDirectoryError(f"no kit {source}", code="unknown_kit")
        i = new_id or name.lower().replace(" ", "_")
        k = {"id": i, "name": name, "description": "", "builtin": False, "tags": []}
        s.k.append(k); return copy.deepcopy(k)

class Fleet:
    def __init__(s): s.r = {}; s.fail = set(); s.instant = False
    def bots(s): return [dict(v) for v in s.r.values()]
    def add_bot(s, i, n):
        if i in s.fail: return {"ok": False, "error": f"no room for {i}"}
        s.r[i] = {"id": i, "name": n, "session": "ready" if s.instant else "starting"}; return {"ok": True}
    def remove_bot(s, i): s.r.pop(i, None); return {"ok": True}
    def restart_bot(s, i, n):
        if i in s.fail: return {"ok": False, "error": f"no restart of {i}"}
        if i in s.r: s.r[i].update(name=n, session="ready" if s.instant else "starting")
        return {"ok": True}

class Run:
    def __init__(s):
        s.now = 1000.0; s.fleet = Fleet(); s.launches = []; s.steps = []
        d = Path(tempfile.mkdtemp())
        s.l = ArenaLobby(state_path=d/"l.json", runtime_dir=d, kits=Kits(), fleet=s.fleet, clock=lambda: s.now, countdown_seconds=5.0, on_launch=lambda c: s.launches.append(c))
        s.prev = s.snap(); s.first = copy.deepcopy(s.prev)
    def snap(s):
        v = s.l.snapshot(); v.pop("maps"); return json.loads(json.dumps(v))
    def step(s, **st):
        out = {}
        try:
            op = st["op"]
            if op == "do":
                r = s.l.handle_action(st["actor"], copy.deepcopy(st["payload"]), operator=st.get("operator", False))
                r.pop("lobby"); out["reply"] = r
            elif op == "tick": s.now += st["dt"]; s.l.tick()
            elif op == "fleet":
                s.fleet.fail = set(st.get("fail", s.fleet.fail)); s.fleet.instant = st.get("instant", s.fleet.instant)
                for i in st.get("ready", []):
                    if i in s.fleet.r: s.fleet.r[i]["session"] = "ready"
                for i in st.get("drop", []): s.fleet.r.pop(i, None)
            elif op == "complete": s.l.complete_match(st["recap"])
            elif op == "fail": s.l.fail_match(st["detail"])
        except LobbyError as e: out["error"] = {"code": e.code, "message": str(e), "revision": e.revision}
        except KitDirectoryError as e: out["error"] = {"code": e.code, "message": str(e)}
        n = s.snap()
        out["changed"] = {k: v for k, v in n.items() if s.prev.get(k) != v}
        s.prev = n
        out["status"] = s.l.status_text()
        if s.launches: out["launched"] = json.loads(json.dumps(s.launches)); s.launches.clear()
        s.steps.append({**st, **out}); return out
    def do(s, actor, action, operator=False, **p):
        st = {"op": "do", "actor": actor, "payload": {"action": action, **p}}
        if operator: st["operator"] = True
        return s.step(**st)

RECAP = {"winner": "red", "outcome": "won", "reason": "last_team", "seconds": 20, "players": [], "kit_assignment": {"Ann": "tank"}}
runs = {}
def script(f):
    r = Run(); f(r); runs[f.__name__] = r; return r

@script
def two_people_play_and_rematch(r):
    r.do("Ann","status"); r.do("Ann","menu"); r.do("Ann","play"); r.do("Ben","join",team="blue"); r.do("Ben","join",team="blue"); r.do("Ben","join",team="Red"); r.do("Ben","join",team="blue")
    r.do("Ann","ready"); r.do("Ann","ready_toggle"); r.do("Ann","ready_toggle"); r.do("Ben","ready",seen_revision=1); r.do("Ben","ready")
    r.do("Ben","map",map="duel"); r.do("Cat","play"); r.do("Cat","watch"); r.step(op="tick",dt=2.0); r.do("Ben","unready"); r.do("Ben","ready"); r.do("Ann","reopen"); r.do("Ann","ready"); r.do("Ben","ready")
    r.step(op="tick",dt=5.5); r.do("Ann","leave"); r.do("Ann","play_again"); r.do("Ann","teams"); r.do("Ann","ready"); r.do("Ann","watch"); r.do("Dan","watch",queue_next=False); r.do("Ann","unready"); r.do("Ann","reopen")
    r.step(op="complete",recap=RECAP); r.do("Ben","rematch"); r.do("Ann","rematch"); r.do("Cat","ready"); r.step(op="tick",dt=6.0); r.step(op="fail",detail=" no room "); r.do("Ann","change_teams"); r.do("Ann","leave"); r.do("Ben","leave"); r.do("Cat","leave"); r.do("Cat","leave")
@script
def host_rules(r):
    r.do("Ann","map",map="duel"); r.do("Op","map",operator=True,map="duel"); r.do("Ann","play"); r.do("Ben","play"); r.do("Cat","play")
    for a in ("cycle_map","cycle_mode","cycle_respawns","toggle_uneven"):
        for _ in range(7): r.do("Ann",a)
        r.do("Ben",a); r.do("Op",a,operator=True)
    r.do("Ben","host",target="Ben"); r.do("Ann","host",target="Zed"); r.do("Ann","transfer_host",player="ben"); r.do("Ann","uneven",allow="on"); r.do("Ben","uneven",allow="on"); r.do("Ben","uneven",value=False); r.do("Ben","leave")
    r.do("bad name","play"); r.do("Ann","join"); r.do("Ann","join",team="pink"); r.do("Ann","nope"); r.do("Ann","map",map="nope"); r.do("Ann","mode",mode="nope"); r.do("Ann","map",map="vault"); r.do("Ann","mode",mode="teams"); r.do("Ann","mode",mode="race")
    r.do("Ann","map",map="crossroads",expected_revision=1); r.do("Ann","play")
@script
def bots(r):
    r.do("Ann","play"); r.do("Ann","bot_add"); r.do("Ann","bot_add",team="red",name="Scout"); r.do("Ann","bot_add",team="auto"); r.do("Ann","bot_add",team="blue",name="Ann"); r.do("Ann","bot_add",team="blue",name="x"); r.do("Ann","bot_add",team="blue",name="Scout"); r.do("Ben","bot_add")
    r.do("Ann","ready"); r.step(op="fleet",ready=["default","mcbot2"]); r.step(op="tick",dt=1.0); r.step(op="fleet",ready=["mcbot3"]); r.step(op="tick",dt=1.0); r.do("Ann","bot_add"); r.do("Ann","unready")
    r.do("Ann","bot_rename",bot="scout",name="Hunter"); r.do("Ann","bot_rename",bot="Hunter",to="MCBot"); r.do("Ann","bot_rename",bot="none",name="Hunter2"); r.do("Ann","bot_rename",bot="mcbot2",name="Ann"); r.do("Ann","bot_rename",bot="mcbot2",name="a b")
    r.do("Ann","bot_move",bot="Hunter",team="blue"); r.do("Ann","bot_move",bot="Hunter",team="blue"); r.do("Ann","bot_move",bot="Hunter",team="pink")
    r.step(op="fleet",fail=["mcbot4","mcbot2"]); r.do("Ann","bot_add",team="green"); r.do("Ann","ready"); r.do("Ann","bot_retry",bot="mcbot4"); r.step(op="fleet",fail=[],instant=True); r.do("Ann","bot_retry",bot="mcbot4"); r.do("Ann","ready"); r.step(op="tick",dt=1.0)
    r.do("Ann","reopen"); r.step(op="fleet",drop=["mcbot2"],fail=["mcbot2"]); r.step(op="tick",dt=1.0); r.step(op="tick",dt=16.0); r.step(op="fleet",fail=[]); r.step(op="tick",dt=1.0); r.step(op="tick",dt=16.0)
    r.do("Ann","bot_remove",bot="Hunter"); r.do("Ann","bot_remove"); r.do("Ann","bot_remove"); r.do("Ann","bot_remove"); r.do("Ann","bot_remove"); r.do("Ann","bot_remove",bot="x")
@script
def kits_and_settings(r):
    r.do("Ann","play"); r.do("Ben","play")
    r.do("Ann","kit",kit="tank"); r.do("Ann","kit",kit="archer",team="red"); r.do("Ann","kit",kit="archer",slot="1"); r.do("Ann","kit",kit="nope!"); r.do("Ann","kit",kit="random"); r.do("Ann","kit",kit="sword+bow",weapon_material="diamond",armor_material="netherite"); r.do("Ann","kit",kit="tank",weapon_material="wood")
    for m in (*MODES,"nope"): r.do("Ann","kit_mode",mode=m)
    r.do("Ann","kit_pool",pool=["tank","archer"]); r.do("Ann","kit_pool",pool=["nope"]); r.do("Ann","kit_pool",pool="tank"); r.do("Ann","kit_pool",pool=[]); r.do("Ann","kit_pool",pool=["tank","archer"]); r.do("Ann","kit_reroll",enabled="on"); r.do("Ann","kit_reroll",value=False)
    r.do("Ann","kit_mode",mode=PICK); r.do("Ben","kit_pick",kit="mace_diver"); r.do("Ben","kit_pick",kit="tank"); r.do("Ben","kit_pick",kit="nope"); r.do("Ben","kit_pick",kit="tank",target="Ann"); r.do("Ann","kit_pick",kit="archer",target="Ben"); r.do("Ann","kit_pick",kit="archer",target="red"); r.do("Zed","kit_pick",kit="tank"); r.do("Ann","kit_mode",mode="uniform"); r.do("Ben","kit_pick",kit="tank"); r.do("Ann","kit_pick",kit="tank")
    r.do("Ann","kit_clone_tweak",source_id="tank",new_name="My Tank"); r.do("Ann","kit_clone_tweak",source_id="none",new_name="My Tank"); r.do("Ben","kit_clone_tweak",source_id="tank",new_name="B"); r.do("Ann","kit_clone_tweak",source_id="tank",new_name="Two",add_to_pool=False)
    for m,c in (("player",3),("team",5),("elimination",0),("nope",1),("player",0),("player",100),("elimination",2)): r.do("Ann","respawns",respawn_mode=m,respawn_count=c)
    r.do("Ann","settings"); r.do("Ann","settings",mode="waves",waves="true",lives="player:3",kit_mode=PICK,kit="tank",reroll="on",uneven="on",team_kit_red="archer",team_kit_blue="random"); r.do("Ann","settings",team_kit_pink="tank"); r.do("Ann","settings",team_kit_blue="zip"); r.do("Ann","settings",kit="current",team_kit_blue="",mode="")
    r.do("Ann","settings",mode="race",waves=False); r.do("Ann","settings",mode="teams",waves="none"); r.do("Ann","settings",lives="x"); r.do("Ann","settings",kit_mode="x"); r.do("Ann","settings",kit="x"); r.do("Ann","settings",mode="x"); r.do("Ben","settings",lives="team:2")
    r.do("Ann","waves",preset="mixed-10"); r.do("Ann","waves",preset="nope"); r.do("Ann","waves",waves=[{"mobs":{"minecraft:zombie":3}}]); r.do("Ann","waves",waves=[{"mobs":{"zombie":3}}]); r.do("Ann","waves",preset="none"); r.do("Ann","waves",waves=[]); r.do("Ann","waves"); r.do("Ann","mode",mode="teams")
@script
def mobs(r):
    r.do("Ann","play"); r.do("Ann","mob_add",team="red",mob="zombie",count=3); r.do("Ann","mob_add",team="blue",mob="minecraft:Skeleton"); r.do("Ann","mob_add",team="blue",mob="wither_skeleton",count=2,kit="tank"); r.do("Ann","mob_add",team="blue",mob=""); r.do("Ann","mob_add",team="blue",mob="ender_dragon"); r.do("Ann","mob_add",team="blue",mob="b@d"); r.do("Ann","mob_add",team="pink",mob="zombie"); r.do("Ann","mob_add",team="red",mob="zombie",count=0); r.do("Ann","mob_add",team="red",mob="zombie",count=500)
    r.do("Ann","mob_move",group_id="m-1",team="blue"); r.do("Ann","mob_move",group_id="m-9",team="blue"); r.do("Ann","mob_move",group_id="m-1",team="pink"); r.do("Ann","mob_remove",group_id="m-1"); r.do("Ann","mob_remove",group_id="m-1"); r.do("Ann","ready"); r.do("Ann","map",map="vault"); r.do("Ann","reopen"); r.do("Ann","map",map="vault"); r.do("Ann","map",map="duel")
@script
def automated(r):
    r.do("lab","launch_automated"); r.step(op="fleet",instant=True); r.do("lab","bot_add",operator=True,team="red"); r.do("lab","launch_automated"); r.do("lab","bot_add",operator=True,team="blue"); r.do("lab","launch_automated"); r.do("lab","launch_automated"); r.do("Ann","play"); r.do("Ann","watch"); r.step(op="complete",recap={"winner":None}); r.do("lab","launch_automated")
@script
def full_house(r):
    r.do("Ann","play"); r.do("Ann","map",map="duel"); r.step(op="fleet",instant=True)
    for i in range(4): r.do("Ann","bot_add")
    r.do("Ben","play"); r.do("Ben","join",team="red"); r.do("Ben","watch",queue_next=True); r.do("Ann","ready"); r.step(op="tick",dt=5.0); r.do("Cat","watch"); r.step(op="complete",recap=RECAP); r.do("Ann","bot_remove"); r.do("Ben","play"); r.do("Ann","map",map="hall"); r.do("Ann","play")

ACT = ["play","watch","join","leave","ready","ready_toggle","unready","reopen","rematch","change_teams","map","cycle_map","mode","cycle_mode","waves","kit","kit_mode","kit_pool","kit_reroll","kit_pick","respawns","cycle_respawns","uneven","toggle_uneven","host","bot_add","bot_rename","bot_move","bot_remove","bot_retry","mob_add","mob_move","mob_remove","settings"]
W = [6,2,8,2,8,8,1,1,2,1,3,1,2,1,2,3,3,2,1,4,2,1,1,1,1,5,2,2,1,1,3,1,1,4]
def fuzz(seed, n=70):
    g = random.Random(seed); r = Run(); r.step(op="fleet", instant=g.random()<.5)
    T = ["red","blue","green","yellow","pink"]; P = ["Ann","Ben","Cat"]; K = [k for k,_ in KITS]+["nope","random"]
    for _ in range(n):
        ph = r.prev["phase"]; x = g.random()
        if ph == "running":
            if x < .4: r.step(op="complete", recap=RECAP); continue
            if x < .5: r.step(op="fail", detail="boom"); continue
        elif x < (.6 if ph == "countdown" else .15): r.step(op="tick", dt=g.choice([1.0,3.0,20.0])); continue
        elif x < .2: r.step(op="fleet", ready=list(r.fleet.r)[:2], drop=[i for i in r.fleet.r if g.random()<.15], fail=[i for i in ("default","mcbot2","mcbot3") if g.random()<.2]); continue
        a = g.choices(ACT, W)[0]; p = {}; who = g.choice(P)
        if g.random() < .55 and r.prev["host"]: who = r.prev["host"]
        names = [b["name"] for b in r.prev["bots"].values()] if isinstance(r.prev["bots"], dict) else [b["name"] for b in r.prev["bots"]]
        bot = g.choice(names + ["mcbot2"])
        if a == "join": p["team"] = g.choice(T)
        elif a == "map": p["map"] = g.choice(["duel","hall","crossroads","vault","crash_site"])
        elif a == "mode": p["mode"] = g.choice(["teams","waves","race"])
        elif a == "waves": p.update(g.choice([{"preset":"mixed-10"},{"preset":"none"},{},{"waves":[{"mobs":{"minecraft:zombie":4}}]},{"waves":[]}]))
        elif a == "kit": p["kit"] = g.choice(K); p.update(g.choice([{}, {}, {"team": g.choice(T)}]))
        elif a == "kit_mode": p["mode"] = g.choice(MODES)
        elif a == "kit_pool": p["pool"] = g.sample(K[:4], g.randint(0,3))
        elif a == "kit_reroll": p["enabled"] = g.random()<.5
        elif a == "kit_pick": p["kit"] = g.choice(K[:4]); p.update(g.choice([{}, {}, {"target": g.choice(P+T[:2]+names)}]))
        elif a == "respawns": p["respawn_mode"], p["respawn_count"] = g.choice([("elimination",0),("player",2),("team",4)])
        elif a == "uneven": p["allow"] = g.random()<.5
        elif a == "host": p["target"] = g.choice(P)
        elif a == "bot_add": p.update(g.choice([{}, {"team": g.choice(T)}]))
        elif a == "bot_rename": p.update(bot=bot, name=g.choice(["Scout","Hunter","Ann","MCBot3"]))
        elif a == "bot_move": p.update(bot=bot, team=g.choice(T))
        elif a == "bot_remove": p.update(g.choice([{}, {"bot": bot}]))
        elif a == "bot_retry": p["bot"] = bot
        elif a == "mob_add": p.update(team=g.choice(T), mob=g.choice(["zombie","cave_spider"]), count=g.choice([1,2,9]))
        elif a in ("mob_move","mob_remove"): p["group_id"] = f"m-{g.randint(1,3)}"; p["team"] = g.choice(T)
        elif a == "settings":
            for k, vs in (("mode",["teams","waves","race"]),("waves",["true","false"]),("lives",["elimination","player:3","team:9"]),("kit_mode",MODES),("team_kit_red",K),("team_kit_blue",K),("kit",K),("reroll",["true","false"]),("uneven",["true","false"])):
                if g.random() < .4: p[k] = g.choice(vs)
        if a == "ready" and g.random() < .1: p["seen_revision"] = 1
        r.do(who, a, operator=g.random()<.05, **p)
    runs[f"fuzz_{seed}"] = r
for seed in range(1, int(sys.argv[2]) + 1): fuzz(seed)
out = {"kits": [{"id": i, "name": n} for i, n in KITS], "maps": Run().l.snapshot()["maps"], "countdown_seconds": 5.0,
       "runs": [{"name": n, "first": r.first, "steps": r.steps} for n, r in runs.items()]}
raw = json.dumps(out, separators=(",", ":"), ensure_ascii=False).encode()
Path(sys.argv[1]).write_bytes(gzip.compress(raw, 9, mtime=0))
from collections import Counter
c = Counter((s.get("payload", {}).get("action", s["op"]), "ok" if "reply" in s or s["op"] != "do" else s["error"]["code"]) for r in runs.values() for s in r.steps)
print(len(raw), Path(sys.argv[1]).stat().st_size, sum(len(r.steps) for r in runs.values()))
print(" ".join(f"{a}:{k}={n}" for (a, k), n in sorted(c.items())))
print({p: sum(1 for r in runs.values() for s in r.steps if s["changed"].get("phase") == p) for p in ("open","countdown","running","recap")})
msgs = Counter(__import__("re").sub(r"\d+", "#", s["error"]["message"])[:90] for r in runs.values() for s in r.steps if "error" in s)
Path(sys.argv[1] + ".msgs.txt").write_text("\n".join(f"{n} {m}" for m, n in msgs.most_common()))
