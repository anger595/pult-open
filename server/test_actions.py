from unittest.mock import patch
from core import tx, get, put, now, Problem, rows, revoke
from test_core import Isolated
import actions as a

class Commands(Isolated):
    def setUp(self):
        super().setUp()
        self.owner=self.pair()["id"]
        self.agent=self.pair("agent")["id"]
        with tx() as db:put(db,"pc",dict(device=self.agent,ts=now(),apps=["notepad"]))

    def test_denied(self):
        with tx() as db:
            for name,arg in [("shell","whoami"),("start","cmd"),("sleep","60 &"),("restart","ssh.service"),("lock","anything")]:
                with self.assertRaises(Problem):a.create(db,self.owner,dict(action=name,arg=arg))

    def test_confirm_replay(self):
        with tx() as db:
            pending=a.create(db,self.owner,dict(action="shutdown"))
            self.assertIsNone(a.take(db,self.agent))
            args=dict(id=pending["id"],action="shutdown",accept=True)
            with self.assertRaises(Problem):a.confirm(db,"other",args)
            a.confirm(db,self.owner,args)
            with self.assertRaises(Problem):a.confirm(db,self.owner,args)
            item=a.take(db,self.agent)
            self.assertIsNone(a.take(db,self.agent))
            for i in range(2):a.ack(db,self.agent,dict(id=item["id"],result="ok"))
            self.assertEqual(len(rows(db,"SELECT * FROM commands WHERE state='done'")),1)

    def test_expired_after_disconnect(self):
        with tx() as db:
            a.create(db,self.owner,dict(action="lock"))
            with patch("actions.now",return_value=now()+90):
                self.assertIsNone(a.take(db,self.agent))
                a.expire(db)
            self.assertEqual(rows(db,"SELECT state FROM commands")[0]["state"],"rejected")

    def test_revoke_cancels(self):
        with tx() as db:
            a.create(db,self.owner,dict(action="sleep",arg="0"))
            revoke(db,self.owner)
            self.assertIsNone(a.take(db,self.agent))

    def test_service_exact_list(self):
        with patch("actions.units",return_value={"test.service":{"user":True,"restart":True}}):
            with tx() as db:a.create(db,self.owner,dict(action="restart",arg="test.service"))
            with patch("actions.subprocess.run") as run:
                a.run_vps(); a.run_vps()
                self.assertEqual(run.call_count,1)
                self.assertEqual(run.call_args.args[0],["/usr/bin/systemctl","--user","restart","test.service"])
