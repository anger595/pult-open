"""Short-lived, single dispatch commands. A lost response never causes a retry."""
import secrets
import subprocess
from core import check, event, get, now, rows, tx
from monitor import units,status

POWER=("reboot","shutdown")
SLEEP=("0","5","15","30","60","120")
APPS=("paint","notepad")
LABEL=dict(lock="Блокировка",sleep="Сон от сети",reboot="Перезагрузка",shutdown="Выключение",
           start="Открыть",stop="Закрыть",restart="Перезапуск службы")

def finish(db,ident,state,result):
    row=db.execute("SELECT action,arg FROM commands WHERE id=?",(ident,)).fetchone()
    db.execute("UPDATE commands SET state=?,result=?,finished=? WHERE id=?",(state,result,now(),ident))
    event(db,LABEL[row["action"]]+" "+row["arg"]+" · "+dict(done="выполнено",rejected="отклонено",error="ошибка")[state],
          1 if state=="done" else 2,"action", state=="error")

def expire(db):
    for r in rows(db,"SELECT id,state FROM commands WHERE expires<=? AND state IN ('confirm','waiting','sent')",now()):
        sent=r["state"]=="sent"
        finish(db,r["id"],"error" if sent else "rejected","unconfirmed" if sent else "expired")

def permitted(action,arg):
    if action=="restart":
        u=units().get(arg,{})
        return u.get("user") and u.get("restart") and arg!="pult.service"
    if action=="sleep":return arg in SLEEP
    if action in ("start","stop"):return arg in APPS
    return (action=="lock" or action in POWER) and arg==""

def create(db,owner,data):
    name,arg=data.get("action"),data.get("arg","")
    check(isinstance(name,str) and isinstance(arg,str) and permitted(name,arg),"not_allowed",403)
    target="vps"
    if name!="restart":
        row=db.execute("SELECT id FROM devices WHERE role='agent' AND revoked=0").fetchone()
        check(row and status(db)=="online" and get(db,"pc",{}).get("device")==row[0],"offline",409)
        target=row[0]
        if name in ("start","stop"):check(arg in get(db,"pc")["apps"],"not_allowed",403)
    recent=db.execute("""SELECT 1 FROM commands WHERE target=? AND (state IN ('confirm','waiting','sent')
                     OR created>? OR (action=? AND arg=? AND created>?))""",(target,now()-4,name,arg,now()-20)).fetchone()
    check(not recent,"busy",409)
    ident=secrets.token_hex(16)
    state="confirm" if name in POWER else "waiting"
    db.execute("INSERT INTO commands VALUES(?,?,?,?,?,?,?,?,?,0)",
               (ident,owner,target,name,arg,now(),now()+45,state,""))
    event(db,LABEL[name]+" "+arg+" · запрос "+owner[:6])
    return dict(id=ident,state=state)

def confirm(db,owner,data):
    ident=data.get("id")
    row=db.execute("SELECT * FROM commands WHERE id=? AND owner=? AND state='confirm' AND expires>?",
                   (ident,owner,now())).fetchone()
    check(row and row["action"] in POWER and row["action"]==data.get("action"),"expired",409)
    if data.get("accept") is not True:
        finish(db,ident,"rejected","cancel")
        return {"state":"rejected"}
    check(status(db)=="online","offline",409)
    db.execute("UPDATE commands SET state='waiting',expires=? WHERE id=?",(now()+45,ident))
    event(db,"Подтверждено · "+LABEL[row["action"]])
    return {"state":"waiting"}

def take(db,target):
    row=db.execute("""SELECT id,action,arg,expires FROM commands WHERE target=? AND state='waiting'
                      AND expires>? ORDER BY created LIMIT 1""",(target,now()+2)).fetchone()
    if not row:return None
    if not permitted(row["action"],row["arg"]):
        finish(db,row["id"],"rejected","not_allowed")
        return None
    db.execute("UPDATE commands SET state='sent' WHERE id=?",(row["id"],))
    return dict(row)

def ack(db,agent,receipt):
    check(isinstance(receipt,dict))
    ident,code=receipt.get("id"),receipt.get("result")
    row=db.execute("SELECT state FROM commands WHERE id=? AND target=?",(ident,agent)).fetchone()
    check(row and code in ("ok","scheduled","not_allowed","expired","failed","not_running","user_input","uncertain"),
          "bad_receipt")
    if row["state"]=="sent":
        state="done" if code in ("ok","scheduled") else ("rejected" if code in ("not_allowed","expired","not_running") else "error")
        finish(db,ident,state,code)
    return ident

def run_vps():
    with tx() as db:
        expire(db)
        cmd=take(db,"vps")
    if not cmd:return
    state,result="rejected","expired"
    if cmd["expires"]>now() and cmd["action"]=="restart" and permitted("restart",cmd["arg"]):
        try:
            subprocess.run(["/usr/bin/systemctl","--user","restart",cmd["arg"]],check=True,
                            timeout=18,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
            state,result="done","ok"
        except (OSError,subprocess.SubprocessError):
            state,result="error","failed"
    with tx() as db:finish(db,cmd["id"],state,result)
