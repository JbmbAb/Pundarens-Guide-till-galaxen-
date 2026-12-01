# Steg 1 (etapp 5, ruttritning): en riktig gångväg i Orsa ur offlinepaketets Valhalla, gjord till ett "fingerdrag" med darr.
import json, math, os, random, sys
from valhalla import Actor
a = Actor(os.environ.get("VALHALLA_JSON", "/workspace/verkstad/ut/valhalla/valhalla.json"))
def decode(s, prec=6):
    idx=lat=lon=0; out=[]
    while idx < len(s):
        for which in (0,1):
            shift=res=0
            while True:
                b=ord(s[idx])-63; idx+=1; res|=(b&0x1f)<<shift; shift+=5
                if b<0x20: break
            d=~(res>>1) if res&1 else res>>1
            if which==0: lat+=d
            else: lon+=d
        out.append((lat/1e6, lon/1e6))
    return out
req={"locations":[{"lat":61.1180,"lon":14.6040},{"lat":61.1265,"lon":14.6250}],"costing":"pedestrian","format":"osrm"}
r=json.loads(a.route(json.dumps(req)))
g=decode(r["routes"][0]["geometry"])
print("rutt", r["routes"][0]["distance"], "m", len(g), "punkter")
random.seed(7)
# Var ~15:e meter, med upp till 8 m darr åt sidan.
out=[]; acc=0; prev=g[0]; out.append(g[0])
for p in g[1:]:
    d=math.hypot((p[0]-prev[0])*111320,(p[1]-prev[1])*111320*math.cos(math.radians(p[0])))
    acc+=d; prev=p
    if acc>=15:
        acc=0
        out.append((p[0]+random.uniform(-8,8)/111320, p[1]+random.uniform(-8,8)/(111320*math.cos(math.radians(p[0])))))
out.append(g[-1])
open(sys.argv[1] if len(sys.argv) > 1 else "orsa-finger.txt","w").write("\n".join(f"{la:.6f},{lo:.6f}" for la,lo in out)+"\n")
print(len(out),"fingerpunkter")
