"""Read Linux kernel counters, aggregate samples and expose the last snapshots."""
import json
import re
import shutil
import subprocess
from pathlib import Path
from core import check, config, get, put, now, rows, event

SETTINGS = dict(ram=90,disk=90,offline=120,certHours=36,failure=120,quietFrom=23,
                quietTo=8,level=1,quiet=True)
BOUNDS = dict(ram=(40,100),disk=(40,100),offline=(60,1800),certHours=(6,720),
              failure=(60,1800),quietFrom=(0,23),quietTo=(0,23),level=(0,2))

def settings(db):
    return {**SETTINGS,**get(db,"settings",{})}

def change_settings(db,changes):
    check(isinstance(changes,dict) and set(changes)<=SETTINGS.keys())
    for k,v in changes.items():
        check(type(v) is bool if k=="quiet" else type(v) is int and BOUNDS[k][0]<=v<=BOUNDS[k][1])
    s = {**settings(db), **changes}
    put(db,"settings",s)
    event(db,"Настройки уведомлений изменены")
    return s

def track(db, key, failed, label, grace=0, level=2):
    k="state:"+key
    state=get(db,k,{})
    if failed:
        state.setdefault("since",now())
        if not state.get("active") and now()-state["since"]>=grace:
            event(db,label,level,key,True)
            state.update(active=True,label=label)
    else:
        if state.get("active"):
            event(db,"Восстановлено · " + state.get("label",label).split(" · ")[0],1,key,True)
        state={}
    put(db,k,state)

def alert_resources(db):
    s=settings(db)
    for src,label in (("vps","VPS"),("pc","Ноутбук")):
        m=get(db,src)
        if not m: continue
        if src=="pc":
            age=now()-m["ts"]
            track(db,"offline",age>=s["offline"],"Ноутбук · потеряна связь с агентом",0)
            if age>55: continue
        for key,name in (("disk","диск"),("ram","память")):
            track(db,src+key,m[key]>=s[key],label+" / "+name+" · занято "+str(round(m[key]))+"%",s["failure"])

def read(path):
    return Path(path).read_text().strip()

def counters():
    c=[int(n) for n in read("/proc/stat").splitlines()[0].split()[1:9]]
    rx=tx=0
    for line in read("/proc/net/dev").splitlines()[2:]:
        iface,fields=line.strip().split(":")
        if iface=="lo": continue
        cols=fields.split()
        rx+=int(cols[0])
        tx+=int(cols[8])
    return [sum(c), c[3]+c[4],rx,tx,now()]

def percent(used,total):
    return round(max(0,min(100,100*used/total)),1) if total else 0

def linux(previous):
    total,idle,rx,tx,stamp=counters()
    elapsed=max(1,stamp-previous[-1])
    dt=total-previous[0]
    mem={line.split(":")[0]:int(line.split()[1])//1024
         for line in read("/proc/meminfo").splitlines() if ":" in line}
    disk=shutil.disk_usage("/")
    return dict(cpu=percent(dt-(idle-previous[1]),dt),ram=percent(mem["MemTotal"]-mem["MemAvailable"],mem["MemTotal"]),
                ramTotal=mem["MemTotal"],ramFree=mem["MemAvailable"],swapTotal=mem["SwapTotal"],
                swapFree=mem["SwapFree"],disk=percent(disk.used,disk.total),diskTotal=disk.total//1048576,
                diskFree=disk.free//1048576,rx=max(0,(rx-previous[2])//elapsed),tx=max(0,(tx-previous[3])//elapsed),
                rxBytes=rx,txBytes=tx,uptime=int(float(read("/proc/uptime").split()[0])),
                load=read("/proc/loadavg").split()[:3]),[total,idle,rx,tx,stamp]

def units():
    allow={}
    for item in config().get("units",[]):
        name=item["name"]
        if re.fullmatch(r"[a-zA-Z0-9_@.-]{1,80}\.service", name) and not name.startswith("-"):
            allow[name]=item
    return allow

def services():
    result=[]
    for name,item in units().items():
        user=item.get("user",False)
        cmd=["/usr/bin/systemctl"]+(["--user"] if user else [])
        try:
            output=subprocess.check_output(cmd+["show","-p","ActiveState,NRestarts,Result,LoadState",name],
                      stderr=subprocess.DEVNULL,text=True,timeout=4)
            fields=dict(line.split("=",1) for line in output.splitlines() if "=" in line)
        except (OSError,subprocess.SubprocessError):
            fields={}
        state=fields.get("ActiveState","unknown") if fields.get("LoadState")=="loaded" else "unknown"
        result.append(dict(name=name,user=user,state=state,restarts=int(fields.get("NRestarts",0)),
                           result=fields.get("Result","unknown"),control=bool(user and item.get("restart",False))))
    return result

def store_services(db,items):
    put(db,"services",items)
    for s in items:
        track(db,"unit:"+s["name"],s["state"]!="active",
              s["name"]+" · служба недоступна",settings(db)["failure"])

def number(value,minimum=0,maximum=10**16):
    check(type(value) in (float,int) and minimum<=value<=maximum,"metrics")
    return value

def clean_pc(m):
    check(isinstance(m,dict),"metrics")
    out={k:number(m.get(k),0,100) for k in ("cpu","ram","disk")}
    for k in ("rx","tx","uptime","ramTotal","ramFree","diskFree","diskTotal"):
        out[k]=number(m.get(k))
    for k in ("cpuTemp","gpuTemp","battery","sleepAC","sleepDC"):
        if m.get(k) is not None:
            out[k]=number(m[k],0,{"battery":100,"cpuTemp":140,"gpuTemp":140}.get(k,604800))
    if type(m.get("ac")) is bool: out["ac"]=m["ac"]
    out["version"]=m.get("version","") if re.fullmatch(r"\d+\.\d+\.\d+",str(m.get("version",""))) else "?"
    out["disks"]=[]
    for d in m.get("disks",[])[:16]:
        if re.fullmatch("[A-Z]:",d["name"]):
            out["disks"].append(dict(name=d["name"],total=number(d["total"]),free=number(d["free"])))
    out["processes"]=[]
    for p in m.get("processes",[])[:8]:
        out["processes"].append(dict(name=re.sub(r"[^\w .()-]","",p["name"])[:36],mb=number(p["mb"]),
                                     cpu=number(p.get("cpu",0),0,100)))
    out["apps"]=[x for x in m.get("apps",[]) if x in ("notepad","paint")]
    return out

def sample(db,src,m):
    t=now()
    put(db,src,dict(m,ts=t))
    db.execute("INSERT OR REPLACE INTO samples VALUES(?,?,?,?,?,?,?)",
               (src,t,m["cpu"],m["ram"],m["disk"],m["rx"],m["tx"]))

def prune(db):
    t=now()
    cutoff=(t-86400)//3600*3600
    db.execute("""INSERT OR REPLACE INTO hourly
                  SELECT src,ts/3600*3600,avg(cpu),avg(ram),avg(disk),avg(rx),avg(tx)
                  FROM samples WHERE ts<? GROUP BY src,ts/3600""",(cutoff,))
    db.execute("DELETE FROM samples WHERE ts<?",(cutoff,))
    db.execute("DELETE FROM hourly WHERE ts<?",(t-8*86400,))
    db.execute("DELETE FROM events WHERE ts<?",(t-30*86400,))
    db.execute("DELETE FROM events WHERE id <= (SELECT max(id) FROM events)-5000")
    db.execute("DELETE FROM commands WHERE created<?",(t-30*86400,))
    db.execute("DELETE FROM nonces WHERE stamp<?",(t-180,))
    db.execute("DELETE FROM codes WHERE until<?",(t,))

def history(db,src,period):
    check(src in ("pc","vps") and type(period) is int and period in (1,24,168))
    step={1:60,24:600,168:3600}[period]
    return dict(step=step,ts=now(),points=rows(db,"""SELECT (ts / ?)*? AS t, round(avg(cpu),1) AS cpu,
           round(avg(ram),1) AS ram,round(avg(disk),1) AS disk,round(avg(rx)) AS rx,round(avg(tx)) AS tx
           FROM (SELECT * FROM samples UNION ALL SELECT * FROM hourly)
           WHERE src=? AND ts>=? GROUP BY t ORDER BY t""",step,step,src,now()-period*3600))

def status(db):
    pc=get(db,"pc")
    if pc is None: return "unknown"
    age=now()-pc["ts"]
    if age<=55: return "online"
    if age<settings(db)["offline"]: return "stale"
    return "offline"
