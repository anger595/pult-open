import json
import base64
import secrets
import tempfile
import unittest
from pathlib import Path
import core as c

class Isolated(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)
        c.HOME = Path(self.dir.name)
        c.DB = c.HOME/"test.db"
        c.CONFIG = c.HOME/"config.json"
        c.init()

    def pair(self, role="phone"):
        with c.tx() as db:
            return c.pair(db, dict(role=role,code=c.issue(db,role)))

    def request(self, who, path="/v1/sync", data=None, key="key", when=None):
        raw = json.dumps(data or {}).encode()
        dev,stamp,nonce=who["id"],str(when or c.now()),secrets.token_hex(16)
        sign=c.signed(base64.b64decode(who[key]),path,dev,stamp,nonce,raw)
        return path,dict(zip(("X-Device","X-Time","X-Nonce","X-Sign"),(dev,stamp,nonce,sign))),raw

class Authentication(Isolated):
    def test_one_time_expired_and_role(self):
        with c.tx() as db:
            code=c.issue(db,"phone")
            with self.assertRaises(c.Problem): c.pair(db,dict(role="agent",code=code))
            c.pair(db,dict(role="phone",code=code))
            with self.assertRaises(c.Problem): c.pair(db,dict(role="phone",code=code))
            with self.assertRaises(c.Problem): c.pair(db,dict(role="phone",code=c.issue(db,"phone",-1)))

    def test_wrong_key_replay_scope_revoke(self):
        ok=lambda *args: True
        device=self.pair()
        req=self.request(device)
        self.assertTrue(c.process(*req,ok))
        for bad in (req,self.request(device,key="alerts"),self.request(device,"/v1/agent"),
                    self.request(device,when=c.now()-65),self.request(self.pair("agent"))):
            with self.assertRaises(c.Problem): c.process(*bad,ok)
        self.assertTrue(c.process(*self.request(device,"/v1/alerts",key="alerts"),ok))
        with c.tx() as db: c.revoke(db,device["id"])
        with self.assertRaises(c.Problem): c.process(*self.request(device),ok)

    def test_legacy_and_throttle(self):
        device=self.pair()
        self.assertTrue(c.process(*self.request(device,data={"client":"0.0.9"}), lambda *x: True))
        with self.assertRaisesRegex(c.Problem,"api_version"):
            c.process(*self.request(device,data={"api":2}),lambda *x: True)
        rate=c.Throttle()
        for i in range(8): rate.check("test",True)
        with self.assertRaisesRegex(c.Problem,"slow_down"): rate.check("test",True)
