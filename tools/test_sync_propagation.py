import shutil
import tempfile
import unittest
from pathlib import Path

import sync_propagation as s

class VendoredSources(unittest.TestCase):
    def test_unchanged(self):
        upstream, count = s.verify()
        self.assertGreater(count, 100)
        runtime = (s.TARGET / "propagation-runtime/src/main/java/PropagationRuntime.kt").read_text()
        self.assertIn(f'VERSION = "{upstream["version"]}"', runtime)

    def test_detects_edits_and_extra_files(self):
        with tempfile.TemporaryDirectory() as d:
            t = Path(d)
            (t / "a").write_text("1")
            (t / "UPSTREAM.json").write_text('{"url": "%s", "commit": "%s", "version": "x"}' % (s.URL, "0" * 40))
            (t / "SHA256SUMS").write_text(f"{s.digest(b'1')}  a\n")
            self.assertEqual(s.verify(t)[1], 1)
            (t / "a").write_text("2")
            self.assertRaisesRegex(ValueError, "edited here", s.verify, t)
            (t / "a").write_text("1")
            (t / "b").write_text("1")
            self.assertRaisesRegex(ValueError, "file list", s.verify, t)

    def test_no_keys_or_permissions(self):
        for p in s.TARGET.rglob("AndroidManifest.xml"):
            r = p.relative_to(s.TARGET)
            if "build" in r.parts or "androidTest" in r.parts:
                continue
            text = p.read_text()
            self.assertNotIn("uses-permission", text, r)
            self.assertNotIn('exported="true"', text, r)

if __name__ == "__main__":
    unittest.main()
