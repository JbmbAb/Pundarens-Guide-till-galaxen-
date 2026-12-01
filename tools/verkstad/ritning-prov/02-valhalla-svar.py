# Steg 2 (etapp 5, ruttritning): kör appens frågor (Fragor.kt) mot offlinepaketets Valhalla och sparar svaren som testdata.
import json, os, sys
from valhalla import Actor
a = Actor(os.environ.get("VALHALLA_JSON", "/workspace/verkstad/ut/valhalla/valhalla.json"))
src, dst = sys.argv[1], sys.argv[2]
os.makedirs(dst, exist_ok=True)
for name in sorted(os.listdir(src)):
    req = open(os.path.join(src, name)).read()
    try:
        ans = a.trace_route(req) if name.startswith("trace") else a.route(req)
    except Exception as e:
        print(name, "FEL", e); continue
    j = json.loads(ans)
    routes = j.get("routes") or j.get("matchings") or []
    print(name, j.get("code"), "rutter/matchningar:", len(routes), "längd:", [round(r["distance"]) for r in routes],
          "steg:", [sum(len(l["steps"]) for l in r["legs"]) for r in routes])
    open(os.path.join(dst, name), "w").write(json.dumps(j, ensure_ascii=False, separators=(",", ":")))
