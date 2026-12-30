import core as c
from test_core import Isolated
from main import dispatch

class Integration(Isolated):
    def test_api_round_trip(self):
        agent,owner=self.pair("agent"),self.pair()
        def send(who,route,body=None):
            return c.process(*self.request(who,"/v1/"+route,body),dispatch)
        data=dict(metrics=dict(cpu=1,ram=2,disk=21,uptime=22,rx=0,tx=0,ramFree=4,ramTotal=5,
                              diskFree=123,diskTotal=230,version="0.0.9"))
        self.assertIsNone(send(agent,"agent",data)["command"])
        self.assertEqual(send(owner,"sync")["pc"]["version"],"0.0.9")
        ident=send(owner,"action",dict(action="lock"))["id"]
        self.assertEqual(send(agent,"agent",data)["command"]["id"],ident)
        self.assertIsNone(send(agent,"agent",data)["command"])
        data["receipt"]=dict(id=ident,result="ok")
        self.assertEqual(send(agent,"agent",data)["ack"],ident)
        self.assertEqual(send(owner,"sync")["commands"][0]["state"],"done")
        send(owner,"revoke",dict(id=agent["id"]))
        with self.assertRaises(c.Problem):send(agent,"agent",data)

    def test_observer_cannot_control_or_overwrite(self):
        agent,observer,owner=self.pair("agent"),self.pair("observer"),self.pair()
        data=dict(metrics=dict(cpu=1,ram=2,disk=21,uptime=22,rx=0,tx=0,ramFree=4,ramTotal=5,
                              diskFree=123,diskTotal=230,version="0.1.0"))
        for path in ("/v1/sync","/v1/agent","/v1/action"):
            with self.assertRaises(c.Problem):c.process(*self.request(observer,path,data),dispatch)
        response=c.process(*self.request(observer,"/v1/observer",data),dispatch)
        self.assertNotIn("command",response)
        with self.assertRaises(c.Problem):c.process(*self.request(owner,"/v1/action",dict(action="lock")),dispatch)
        c.process(*self.request(agent,"/v1/agent",data),dispatch)
        c.process(*self.request(observer,"/v1/observer",data),dispatch)
        with c.tx() as db:self.assertEqual(c.get(db,"pc")["device"],agent["id"])

    def test_bound_and_alert_role(self):
        owner=self.pair()
        req=self.request(owner,"/v1/alerts",key="alerts")
        self.assertNotIn("pc",c.process(*req,dispatch))
        with self.assertRaises(c.Problem):
            c.process(*self.request(owner,"/v1/settings",dict(settings=dict(ram=230))),dispatch)
