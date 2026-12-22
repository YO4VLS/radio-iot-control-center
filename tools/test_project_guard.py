import hashlib
import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
import project_guard as g


class GuardTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        p = self.root / "versions/v0.22/Backlog.md"
        p.parent.mkdir(parents=True)
        p.write_text("test data")
        self.path = p
        item = {"path": "versions/v0.22/Backlog.md", "version": "v0.22",
                "size": p.stat().st_size, "sha256": hashlib.sha256(p.read_bytes()).hexdigest(), "changes": []}
        self.item = item
        (self.root / "versions/manifest.json").write_text(json.dumps([item]))
        (self.root / "versions/SHA256SUMS").write_text(item["sha256"] + "  v0.22/Backlog.md\n")
        (self.root / "versions/README.md").write_text("[list](v0.22/Backlog.md)\n")
        gradle = self.root / "app/build.gradle.kts"
        gradle.parent.mkdir()
        gradle.write_text('defaultConfig { applicationId = "ro.radioiot.control"; versionCode = 23; versionName = "0.22.0" }\napplicationIdSuffix = ".preview12"\n')
    def tearDown(self):
        self.temp.cleanup()
    def test_metadata(self):
        result = g.metadata(self.root)
        self.assertEqual(result["backlog"], "BACKLOG-v0.22.md")
        self.assertEqual(result["preview_package"], "ro.radioiot.control.preview12")
    def test_integrity(self):
        self.assertEqual(len(g.archive_check(self.root)), 1)
        self.path.write_text("tampered!")
        with self.assertRaisesRegex(ValueError, "integrity mismatch"):
            g.archive_check(self.root)
    def test_inventory(self):
        self.path.with_name("unlisted.md").write_text("extra")
        with self.assertRaisesRegex(ValueError, "inventory mismatch"):
            g.archive_check(self.root)
    def test_unsafe_manifest_path(self):
        item = dict(self.item, path="versions/../private.md")
        (self.root / "versions/manifest.json").write_text(json.dumps([item]))
        with self.assertRaisesRegex(ValueError, "unsafe"):
            g.read_manifest(self.root)
    def test_old_manifest_immutable(self):
        old = dict(self.item, sha256="0" * 64)
        with patch.object(g, "git", side_effect=["", json.dumps([old])]):
            with self.assertRaisesRegex(ValueError, "modified or deleted"):
                g.change_check(self.root, "1" * 40, g.metadata(self.root), {self.item["path"]: self.item})
    def test_source_requires_list(self):
        with patch.object(g, "git", side_effect=["", json.dumps([self.item]), "app/src/main/Example.kt\n"]):
            with self.assertRaisesRegex(ValueError, "CHANGELOG"):
                g.change_check(self.root, "1" * 40, g.metadata(self.root), {self.item["path"]: self.item})
    def test_sensitive_filenames(self):
        self.assertTrue(g.sensitive("dev-signing/debug.jks"))
        self.assertTrue(g.sensitive("some/.env.local"))
        self.assertFalse(g.sensitive("native/driver/libusb/.private/README.txt"))
        self.assertFalse(g.sensitive(".env.example"))

if __name__ == "__main__":
    unittest.main()
