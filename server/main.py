import threading
import time
import sys
import core as c
import projects
import actions
import monitor as m

def dispatch(db,device,path,data):
    if path=="/v1/observer":
        last=c.get(db,"pc",{})
        if last.get("observer") or c.now()-last.get("ts",0)>55:
            metrics=m.clean_pc(data["metrics"])
            metrics.update(observer=True,device=device,apps=[],processes=[])
            m.sample(db,"pc",metrics)
            m.alert_resources(db)
        return {"ts":c.now(),"api":1}
    if path=="/v1/agent":
        metrics=m.clean_pc(data["metrics"])
        metrics["device"]=device
        m.sample(db,"pc",metrics)
        result={"ts":c.now(),"api":1}
        if "receipt" in data:result["ack"]=actions.ack(db,device,data["receipt"])
        if isinstance(data.get("github"),dict):
            for repo,meta in list(data["github"].items())[:12]:
                projects.metadata(db,repo,meta,True)
        result["command"]=actions.take(db,device)
        m.alert_resources(db)
        return result
    if path=="/v1/sync":
        return dict(api=1,version=c.VERSION,ts=c.now(),pc=c.get(db,"pc"),pcState=m.status(db),
            vps=c.get(db,"vps"),tls=c.get(db,"tls"),services=c.get(db,"services",[]),
            projects=projects.view(db),settings=m.settings(db),checks=c.config().get("checks",[]),
            events=c.rows(db,"SELECT * FROM events ORDER BY id DESC LIMIT 50"),
            commands=c.rows(db,"SELECT id,action,arg,created,state,result,expires FROM commands ORDER BY created DESC LIMIT 20"),
            devices=c.rows(db,"SELECT id,role,created,seen FROM devices WHERE revoked=0 ORDER BY created DESC"),
            notifications=c.rows(db,"SELECT * FROM events WHERE notify=1 ORDER BY id DESC LIMIT 60"))
    if path=="/v1/alerts":
        after=data.get("after",0)
        c.check(type(after) is int and 0<=after<2**62)
        return dict(settings=m.settings(db),events=c.rows(db,
                    "SELECT id,ts,level,message FROM events WHERE notify=1 AND id>? ORDER BY id LIMIT 60",after))
    if path=="/v1/history":return m.history(db,data["src"],data["hours"])
    if path=="/v1/settings":return m.change_settings(db,data["settings"])
    if path=="/v1/project":return projects.add(db,data)
    if path=="/v1/remove":return projects.remove(db,data["id"])
    if path=="/v1/action":return actions.create(db,device,data)
    if path=="/v1/confirm":return actions.confirm(db,device,data)
    if path=="/v1/revoke":
        c.check(device!=data["id"])
        c.revoke(db,data["id"])
        return dict(ok=True)
    raise c.Problem(404,"not_found")

def report(what,e):
    print(what,type(e).__name__,file=sys.stderr,flush=True)

def sampler():
    baseline=m.counters()
    time.sleep(1)
    count=0
    while True:
        try:
            stats,baseline=m.linux(baseline)
            service=m.services()
            with c.tx() as db:
                m.sample(db,"vps",stats)
                m.store_services(db,service)
                m.alert_resources(db)
                if count%10==0:m.prune(db)
            count+=1
        except Exception as e:report("sampler",e)
        time.sleep(30)

def task(func,interval,delay):
    time.sleep(delay)
    while True:
        try:func()
        except Exception as e:report(func.__name__,e)
        time.sleep(interval)

if __name__=="__main__":
    c.init()
    with c.tx() as db:
        projects.initialize(db)
        c.event(db,"Сервер Пульта "+c.VERSION+" запущен",0,"system")
        actions.expire(db)
    threading.Thread(target=sampler,daemon=True).start()
    for f,seconds,delay in ((projects.check_projects,60,5),(projects.check_releases,600,10),(actions.run_vps,3,0)):
        threading.Thread(target=task,args=(f,seconds,delay),daemon=True).start()
    c.serve(dispatch)
