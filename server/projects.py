"""Opt-in probes. Never follow redirects, send credentials or resolve user-supplied paths."""
import http.client
import json
import re
import secrets
import ssl
import socket
from urllib.parse import urlsplit
from core import check, config, tx, now, get, put, event, encode, rows
from monitor import track, settings

REPO=re.compile(r"[a-zA-Z0-9][a-zA-Z0-9-]{0,38}/[a-zA-Z0-9][a-zA-Z0-9_.-]{0,80}")
VERSION=re.compile(r"v?(\d{1,5})\.(\d{1,5})\.(\d{1,5})(?:\.(\d{1,5}))?")
STATES=("queued","in_progress","completed","waiting","pending","success","failure","cancelled","skipped",
        "timed_out","action_required","neutral","stale","startup_failure")
def version(v):
    found=VERSION.fullmatch(str(v))
    return tuple(int(n or 0) for n in found.groups()) if found else None

def valid_url(url):
    p=urlsplit(url)
    return (p.scheme=="https" and p.hostname and not p.username and not p.password
            and not p.query and not p.fragment and not p.netloc.endswith(":")
            and re.fullmatch(r"[a-zA-Z0-9.-]+(:[0-9]{1,5})?",p.netloc)
            and re.fullmatch(r"[/a-zA-Z0-9._-]{0,100}",p.path))

def add(db, data, trusted=False):
    name,repo,url=[data.get(k,"") for k in ("name","repo","url")]
    check(all(isinstance(x,str) for x in (name,repo,url)))
    unit=data.get("unit","") if trusted else ""
    check(re.fullmatch(r"[\w .()+-]{1,36}",name) and name.strip() and (url or repo or unit))
    check(not repo or REPO.fullmatch(repo))
    check(not url or valid_url(url) and (trusted or url in config().get("checks",[])), "url_not_allowed")
    check(db.execute("SELECT COUNT(*) FROM projects").fetchone()[0]<12,"limit")
    check(not db.execute("SELECT id FROM projects WHERE name=?",(name,)).fetchone(),"exists",409)
    ident=data["id"] if trusted else secrets.token_hex(6)
    db.execute("INSERT INTO projects(id,name,repo,url,unit,origin) VALUES(?,?,?,?,?,?)",
               (ident,name,repo,url,unit,"local" if trusted else "phone"))
    event(db,"Добавлен проект · "+name)
    return {"ok":True}

def initialize(db):
    for project in config().get("projects",[]):
        if not db.execute("SELECT 1 FROM projects WHERE id=?",(project["id"],)).fetchone():
            add(db,project,True)
        else:
            db.execute("UPDATE projects SET name=?,repo=?,url=?,unit=? WHERE id=? AND origin='local'",
                (project["name"],project.get("repo",""),project.get("url",""),project.get("unit",""),project["id"]))

def remove(db, ident):
    check(db.execute("DELETE FROM projects WHERE id=? AND origin='phone'",(ident,)).rowcount,"forbidden",403)
    event(db,"Проект исключён из мониторинга")
    return {"ok":True}

def fetch(url, kind="head"):
    if not valid_url(url) and kind!="github": raise ValueError()
    p=urlsplit(url)
    con=http.client.HTTPSConnection(p.hostname,p.port or 443,timeout=5,context=ssl.create_default_context())
    try:
        con.connect()
        until=int(ssl.cert_time_to_seconds(con.sock.getpeercert()["notAfter"]))
        path=p.path or "/"
        con.request("HEAD" if kind=="head" else "GET",path+("?"+p.query if p.query else ""),
                    headers={"User-Agent":"Pult-Monitor","Accept":"application/json"})
        response=con.getresponse()
        data=None
        if response.status==200 and kind!="head":
            content=response.read(524289)
            if len(content)>524288: raise ValueError()
            data=json.loads(content)
        return response.status,until,data
    finally:
        con.close()

def probe(url,ident):
    data={"ok":False,"checked":now()}
    try:
        status,until,info=fetch(url,"info" if ident=="vzhuh" else "head")
        data.update(http=status,cert=until,ok=200<=status<400)
        if ident=="vzhuh":
            data["ok"]=status==200 and isinstance(info,dict) and info.get("app")=="vzhuh"
            if data["ok"] and version(info.get("version")): data["installed"]=info["version"]
        if ident=="self": data["ok"]=status==404
    except (OSError,ValueError,TypeError,http.client.HTTPException):
        pass
    return data

def public_github(repo):
    result={}
    if not REPO.fullmatch(repo): return {}
    base="https://api.github.com/repos/"+repo
    for route,key in (("/releases/latest","release"),("/actions/runs?per_page=1","build")):
        try:
            code,_,data=fetch(base+route,"github")
            if code!=200:continue
            if key=="release":
                result.update(tag=data["tag_name"],published=data["published_at"])
            else:
                runs=data.get("workflow_runs",[])
                result["build"]=(runs[0].get("conclusion") or runs[0]["status"]) if runs else "none"
        except (OSError,ValueError,TypeError,KeyError,http.client.HTTPException): pass
    return result

def metadata(db, repo, data, private=False):
    if not isinstance(repo,str) or not REPO.fullmatch(repo) or not isinstance(data,dict):return
    for p in rows(db,"SELECT * FROM projects WHERE repo=?",repo):
        d=json.loads(p["data"])
        tag=data.get("tag")
        if isinstance(tag,str) and re.fullmatch(r"[\w.+-]{1,60}",tag) and re.fullmatch(
                r"\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ",str(data.get("published",""))):
            if d.get("tag")!=tag and (d.get("tag") or (version(d.get("installed")) and version(tag)
                                                   and version(tag)>version(d["installed"]))):
                event(db,p["name"]+" · вышел релиз "+tag,1,"release",True)
            d.update(tag=tag,published=data["published"],releaseTs=now())
        if data.get("build") in STATES+("none",):d.update(build=data["build"],buildTs=now())
        if private and data.get("noRelease") is True and not d.get("tag"):
            d.update(noRelease=True,releaseTs=now())
        if private: d["cliTs"]=now()
        else: d["githubTs"]=now()
        db.execute("UPDATE projects SET data=? WHERE id=?", (encode(d),p["id"]))

def view(db):
    items=[]
    for p in rows(db,"SELECT * FROM projects ORDER BY rowid"):
        data=json.loads(p.pop("data"))
        installed,latest=version(data.get("installed")),version(data.get("tag"))
        if installed and latest: data["update"]=latest>installed
        if data.get("checked",0)<now()-180: data.pop("ok",None)
        if data.get("releaseTs",0)<now()-10800: data.pop("update",None)
        items.append({**p,**data})
    return items

def certificate(db,key,label,data):
    if data.get("cert"):
        track(db,"cert:"+key,data["cert"]-now()<3600*settings(db)["certHours"],
              label+" / HTTPS · скоро истечёт сертификат",0,1)

def check_projects():
    cfg=config()
    with tx() as db:
        work=rows(db,"SELECT * FROM projects")
        units={s["name"]:s["state"] for s in get(db,"services",[])}
    if cfg.get("endpoint"):
        info=probe(cfg["endpoint"],"self")
        with tx() as db:
            put(db,"tls",info)
            certificate(db,"self","Пульт",info)
            track(db,"tls",not info["ok"],"Пульт / HTTPS · ошибка проверки",settings(db)["failure"])
    for p in work:
        unit=p["unit"]
        if p["url"] and (p["origin"]=="local" or p["url"] in cfg.get("checks",[])):
            info=probe(p["url"],p["id"])
        elif unit:info=dict(checked=now(),ok=units.get(unit)=="active")
        else:continue
        if unit:info["ok"]=info["ok"] and units.get(unit)=="active"
        with tx() as db:
            row=db.execute("SELECT data FROM projects WHERE id=?",(p["id"],)).fetchone()
            if not row:continue
            d=json.loads(row[0])
            d.update(info)
            if info["ok"]:d["lastOk"]=now()
            db.execute("UPDATE projects SET data=? WHERE id=?",(encode(d),p["id"]))
            if p["url"]:
                certificate(db,p["id"],p["name"],info)
                if not unit or units.get(unit)=="active":
                    track(db,"web:"+p["id"],not info["ok"],p["name"]+" · нет ответа HTTPS",settings(db)["failure"])

def check_releases():
    with tx() as db: work=rows(db,"SELECT repo,data FROM projects WHERE repo!=''")
    for p in work:
        d=json.loads(p["data"])
        if max(d.get("githubTs",0),d.get("cliTs",0))>now()-3600:continue
        info=public_github(p["repo"])
        with tx() as db: metadata(db,p["repo"],info)
