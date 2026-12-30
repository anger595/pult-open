"""Pult v1. A local HTTP server behind the dedicated TLS listener."""
import base64
import collections
import hashlib
import hmac
import json
import os
from pathlib import Path
import re
import secrets
import sqlite3
import sys
import threading
import time
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

VERSION = "0.1.1"
HOME = Path(os.environ.get("PULT_HOME", Path.home()/".local/share/pult"))
CONFIG = HOME/"config.json"
DB = HOME/"pult.db"

SCHEMA = """
CREATE TABLE IF NOT EXISTS codes(digest TEXT PRIMARY KEY, role TEXT UNIQUE, until INTEGER);
CREATE TABLE IF NOT EXISTS devices(id TEXT PRIMARY KEY, role TEXT, secret BLOB, alerts BLOB,
 created INTEGER, seen INTEGER DEFAULT 0, revoked INTEGER DEFAULT 0);
CREATE TABLE IF NOT EXISTS nonces(device TEXT, nonce TEXT, stamp INTEGER, PRIMARY KEY(device,nonce));
CREATE TABLE IF NOT EXISTS events(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER,
 level INTEGER, kind TEXT, message TEXT, notify INTEGER);
CREATE TABLE IF NOT EXISTS kv(k TEXT PRIMARY KEY, v TEXT);
CREATE TABLE IF NOT EXISTS samples(src TEXT, ts INTEGER, cpu REAL, ram REAL, disk REAL,
 rx REAL, tx REAL, PRIMARY KEY(src,ts));
CREATE TABLE IF NOT EXISTS hourly AS SELECT * FROM samples WHERE 0;
CREATE UNIQUE INDEX IF NOT EXISTS bucket ON hourly(src,ts);
CREATE TABLE IF NOT EXISTS commands(id TEXT PRIMARY KEY, owner TEXT, target TEXT, action TEXT,
 arg TEXT, created INTEGER, expires INTEGER, state TEXT, result TEXT, finished INTEGER DEFAULT 0);
CREATE INDEX IF NOT EXISTS command_time ON commands(created);
CREATE TABLE IF NOT EXISTS projects(id TEXT PRIMARY KEY, name TEXT, repo TEXT, url TEXT, unit TEXT,
 origin TEXT, data TEXT DEFAULT '{}');
"""

class Problem(Exception):
    def __init__(self, status, code):
        self.status, self.code = status, code
        super().__init__(code)

def check(condition, code="invalid", status=400):
    if not condition:
        raise Problem(status, code)

def now():
    return int(time.time())

def encode(obj):
    return json.dumps(obj, ensure_ascii=False, separators=(",", ":"), allow_nan=False)

def b64(data):
    return base64.b64encode(data).decode("ascii")

@contextmanager
def tx():
    db = sqlite3.connect(DB, timeout=6)
    db.row_factory = sqlite3.Row
    try:
        db.execute("BEGIN IMMEDIATE")
        yield db
        db.commit()
    finally:
        db.close()

def init():
    os.umask(0o077)
    HOME.mkdir(mode=0o700, parents=True, exist_ok=True)
    with sqlite3.connect(DB) as db:
        db.execute("PRAGMA journal_mode=WAL")
        db.executescript(SCHEMA)
    db.close()

def config():
    return json.loads(CONFIG.read_text(encoding="utf-8-sig")) if CONFIG.exists() else {}

def get(db, k, default=None):
    row = db.execute("SELECT v FROM kv WHERE k=?", (k,)).fetchone()
    return json.loads(row[0]) if row else default

def put(db, k, v):
    db.execute("INSERT OR REPLACE INTO kv VALUES(?,?)", (k, encode(v)))

def rows(db, sql, *args):
    return [dict(row) for row in db.execute(sql, args)]

def event(db, message, level=0, kind="audit", notify=False):
    db.execute("INSERT INTO events(ts,level,kind,message,notify) VALUES(?,?,?,?,?)",
               (now(), level, kind, message, int(notify)))

def digest(code):
    return hashlib.sha256(code.encode("ascii")).hexdigest()

def issue(db, role, ttl=600):
    check(role in ("agent", "phone", "observer"))
    code = base64.b32encode(secrets.token_bytes(10)).decode()
    db.execute("INSERT OR REPLACE INTO codes VALUES(?,?,?)", (digest(code), role, now()+ttl))
    return code

def revoke(db, device):
    row = db.execute("SELECT role FROM devices WHERE id=? AND revoked=0", (device,)).fetchone()
    check(row, "unknown_device", 404)
    db.execute("UPDATE devices SET secret=NULL, alerts=NULL, revoked=? WHERE id=?", (now(),device))
    db.execute("""UPDATE commands SET state='rejected',result='revoked',finished=?
                   WHERE state IN ('confirm','waiting') AND (owner=? OR target=?)""", (now(),device,device))
    event(db, "Отозван доступ · " + device[:6], 1, "access", True)

def pair(db, data):
    code, role = data.get("code"), data.get("role")
    check(isinstance(code,str) and re.fullmatch("[A-Z2-7]{16}",code)
          and role in ("agent","phone","observer"), "pair_failed", 403)
    deleted = db.execute("DELETE FROM codes WHERE digest=? AND role=? AND until>?",
                         (digest(code), role, now()))
    check(deleted.rowcount == 1, "pair_failed", 403)
    if role in ("agent","observer"):
        for old in rows(db, "SELECT id FROM devices WHERE role=? AND revoked=0",role):
            revoke(db, old["id"])
    key = secrets.token_bytes(32)
    alerts = secrets.token_bytes(32) if role=="phone" else None
    device = secrets.token_hex(12)
    db.execute("INSERT INTO devices(id,role,secret,alerts,created) VALUES(?,?,?,?,?)",
               (device,role,key,alerts,now()))
    label={"agent":"агент","phone":"телефон","observer":"наблюдатель загрузки"}[role]
    event(db, "Подключён "+label+" · " + device[:6],1,"access",True)
    result = dict(id=device, key=b64(key), api=1, server=VERSION, ts=now())
    if alerts:
        result["alerts"] = b64(alerts)
    return result

def signed(key, path, device, stamp, nonce, body):
    head = f"v1\n{path}\n{device}\n{stamp}\n{nonce}\n".encode("ascii")
    return b64(hmac.digest(key, head + body, "sha256"))

def authenticate(db, path, headers, body):
    dev,stamp,nonce,sig = (headers.get("X-"+k,"") for k in ("Device","Time","Nonce","Sign"))
    check(re.fullmatch("[0-9a-f]{24}",dev) and re.fullmatch("[0-9]{10}",stamp)
          and re.fullmatch("[a-f0-9]{32}",nonce) and re.fullmatch("[a-zA-Z0-9+/]{43}=",sig),
          "unauthorized",401)
    check(abs(now()-int(stamp)) <= 60, "clock",401)
    row = db.execute("SELECT * FROM devices WHERE id=? AND revoked=0", (dev,)).fetchone()
    check(row is not None, "unauthorized",401)
    role={"/v1/agent":"agent","/v1/observer":"observer"}.get(path,"phone")
    check(row["role"]==role, "forbidden",403)
    key = row["alerts"] if path == "/v1/alerts" else row["secret"]
    check(hmac.compare_digest(signed(key,path,dev,stamp,nonce,body),sig), "unauthorized",401)
    added = db.execute("INSERT OR IGNORE INTO nonces VALUES(?,?,?)", (dev,nonce,now()))
    check(added.rowcount, "replay",409)
    db.execute("UPDATE devices SET seen=? WHERE id=?", (now(),dev))
    return dev

class Throttle:
    def __init__(self):
        self.lock = threading.Lock()
        self.by_ip = collections.OrderedDict()

    def check(self, ip, pairing=False):
        with self.lock:
            tick = time.monotonic()
            key = (ip,pairing)
            history = self.by_ip.pop(key,collections.deque())
            self.by_ip[key] = history
            if len(self.by_ip)>2048:
                self.by_ip.popitem(last=False)
            while history and tick-history[0] > (300 if pairing else 60):
                history.popleft()
            check(len(history)<(8 if pairing else 150), "slow_down",429)
            history.append(tick)

def process(path, headers, raw, dispatch):
    try:
        data = json.loads(raw.decode("utf8"), parse_constant=lambda _: None)
    except (ValueError,RecursionError):
        raise Problem(400,"invalid")
    check(isinstance(data,dict))
    check(data.get("api",1)==1,"api_version",426)
    with tx() as db:
        if path == "/v1/pair":
            return pair(db,data)
        device = authenticate(db,path,headers,raw)
        # Keep a nonce spent even when authorization succeeds but the action fails.
        db.execute("SAVEPOINT action")
        try:
            return dispatch(db,device,path,data)
        except Problem as exc:
            db.execute("ROLLBACK TO action")
            error = exc
    raise error

class Api(BaseHTTPRequestHandler):
    server_version = "Pult"
    sys_version = ""
    limit = Throttle()

    def log_message(self,*args):
        pass

    def do_POST(self):
        self.connection.settimeout(12)
        try:
            self.limit.check(self.headers.get("X-Real-IP", "local"), self.path=="/v1/pair")
            length = self.headers.get("Content-Length","")
            check(length.isdigit() and len(length)<=5 and 1<int(length)<=49152,"size",413)
            check(not self.headers.get("Transfer-Encoding"))
            raw = self.rfile.read(int(length))
            check(len(raw)==int(length))
            answer = process(self.path,self.headers,raw,self.server.dispatch)
            code, content = 200, encode(answer)
        except Problem as e:
            code,content = e.status, encode({"error":e.code})
        except (ValueError,TypeError,KeyError,OverflowError,RecursionError):
            code,content = 400, '{"error":"invalid"}'
        except Exception as e:
            print("request:",type(e).__name__, file=sys.stderr)
            code,content = 500, '{"error":"server_error"}'
        try:
            payload = content.encode()
            self.send_response(code)
            self.send_header("Content-Type","application/json; charset=utf-8")
            self.send_header("Content-Length",str(len(payload)))
            self.send_header("Cache-Control","no-store")
            self.end_headers()
            self.wfile.write(payload)
        except OSError:
            pass

def serve(dispatch):
    httpd = ThreadingHTTPServer(("127.0.0.1",18627),Api)
    httpd.dispatch = dispatch
    httpd.serve_forever()

def cli():
    init()
    args = sys.argv[1:]
    with tx() as db:
        if len(args)==2 and args[0]=="pair":
            print(issue(db,args[1]))
        elif args==["devices"]:
            for row in rows(db,"SELECT id,role,seen,revoked FROM devices"):
                print(row["role"],row["id"], "revoked" if row["revoked"] else "active",row["seen"])
        elif len(args)==2 and args[0]=="revoke":
            revoke(db,args[1])
        elif args==["test-alert"]:
            event(db,"Пульт · тестовое уведомление",1,"test",True)
            print("OK")
        elif args==["endpoint"]:
            print(config()["endpoint"])
        else:
            sys.exit("pult pair phone | pair agent | pair observer | devices | revoke ID | endpoint | test-alert")

if __name__=="__main__":
    cli()
