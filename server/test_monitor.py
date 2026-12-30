import unittest
from unittest.mock import patch
from test_core import Isolated
from core import now,tx,rows,get
import monitor as m

class Metrics(Isolated):
    def test_disconnect_and_return(self):
        with tx() as db:
            self.assertEqual(m.status(db),"unknown")
            t=now()
            m.sample(db,"pc",dict(cpu=32,ram=50,disk=32,rx=0,tx=4))
            self.assertEqual(m.status(db),"online")
            with patch("monitor.now",return_value=t+65):
                self.assertEqual(m.status(db),"stale")
            with patch("monitor.now",return_value=t+130):
                self.assertEqual(m.status(db),"offline")
                m.alert_resources(db)
                m.alert_resources(db)
                self.assertEqual(get(db,"pc")["ts"],t)
                m.sample(db,"pc",dict(cpu=19,ram=50,disk=38,rx=0,tx=5))
                m.alert_resources(db)
                self.assertEqual(m.status(db),"online")
            self.assertEqual(len(rows(db,"SELECT * FROM events")),2)

    def test_retention_and_history(self):
        with tx() as db:
            base=now()
            for age in [10,100,900,93600,99000,900000]:
                with patch("monitor.now",return_value=base-age):
                    m.sample(db,"vps",dict(cpu=32,ram=50,disk=32,rx=10,tx=4))
            m.prune(db)
            self.assertEqual(len(rows(db,"SELECT * FROM hourly")),2)
            self.assertEqual(len(m.history(db,"vps",1)["points"]),3)
            self.assertEqual(len(m.history(db,"vps",24)["points"]),len({(base-age)//600 for age in [10,100,900]}))
            self.assertGreaterEqual(len(m.history(db,"vps",168)["points"]),3)
