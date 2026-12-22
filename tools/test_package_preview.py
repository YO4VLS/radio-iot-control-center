import unittest
from package_preview import signer, validate_badging

class PreviewTests(unittest.TestCase):
    def test_identity(self):
        info = {"preview_package": "ro.radioiot.control.preview12", "version_code": 23, "version": "0.22.0"}
        text = "package: name='ro.radioiot.control.preview12' versionCode='23' versionName='0.22.0' platformBuildVersionName='15'\n"
        self.assertEqual(validate_badging(text, info), ("ro.radioiot.control.preview12", "23", "0.22.0"))
        with self.assertRaises(ValueError):
            validate_badging(text.replace("23", "22"), info)
    def test_signer(self):
        line = "Signer #1 certificate SHA-256 digest: " + ("a" * 64) + "\n"
        self.assertEqual(signer(line), "a" * 64)
        with self.assertRaises(ValueError):
            signer(line + line.replace("#1", "#2"))
        with self.assertRaises(ValueError):
            signer("Verifies\n")

if __name__ == "__main__":
    unittest.main()
