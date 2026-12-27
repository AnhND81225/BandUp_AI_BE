import runpy
import unittest
from pathlib import Path
from uuid import uuid4

module = runpy.run_path(str(Path(__file__).with_name("prepare-rag-dataset.py")))


class Preparation(unittest.TestCase):
    def setUp(self):
        self.rows = [dict(origin=o, group=g, cleared=True, question=f"{o} {g} {n}?",
                          chunks=[] if g == "negative" else [str(uuid4())],
                          answer="Synthetic", sourceRef="test", track="Academic",
                          skillId="test", language="en", mode="GUIDED", purpose="COACH")
                     for o, sizes in module["PLAN"].items()
                     for g, count in zip(module["SKILLS"], sizes) for n in range(count)]

    def batch(self):
        return module["prepare"](self.rows, "Test", "reviewer", "author", True)

    def test_full(self):
        self.assertEqual(200, len(self.batch()["cases"]))
        self.rows.pop()
        self.assertRaises(ValueError, self.batch)

    def test_invalid(self):
        for update in [dict(cleared=False), dict(question=self.rows[1]["question"].upper()), dict(chunks=[])]:
            with self.subTest(update=update):
                original = self.rows[0]
                self.rows[0] = dict(original, **update)
                self.assertRaises(ValueError, self.batch)
                self.rows[0] = original
