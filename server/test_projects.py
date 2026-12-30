import json
from unittest.mock import patch
from core import tx, rows, Problem, put, now
from test_core import Isolated
import projects as p

class Projects(Isolated):
    def test_only_approved_endpoints(self):
        with tx() as db:
            for url in ["http://localhost","https://example.org/secret","https://example.org:443@localhost/"]:
                with self.assertRaises(Problem):p.add(db,dict(name="app",url=url))
            p.add(db,dict(name="Test",repo="owner/repo"))
            self.assertNotIn("ok",p.view(db)[0])
            ident=p.view(db)[0]["id"]
            p.remove(db,ident)
            self.assertEqual(p.view(db),[])

    def test_release_and_recovery(self):
        with tx() as db:
            p.add(db,dict(id="vzhuh",name="A",repo="owner/repo",url="https://example.org"),True)
        with patch("projects.probe",return_value=dict(ok=True,checked=now(),installed="0.6.0")):
            p.check_projects()
        with tx() as db:
            for i in range(3): p.metadata(db,"owner/repo",dict(tag="v0.7.1",published="2026-10-10T00:00:00Z"))
            self.assertTrue(p.view(db)[0]["update"])
            self.assertEqual(len(rows(db,"SELECT * FROM events WHERE kind='release'")),1)
            self.assertIn("lastOk",p.view(db)[0])
            self.assertNotIn("build",p.view(db)[0])
