"""Check the APK verifier against simulated Git states without altering project tags."""
import re
import unittest

from verify import version_pattern


class VersionContractTest(unittest.TestCase):
    def matches(self, version, tag="", clean=True):
        return re.fullmatch(version_pattern("6.13.1", tag, clean), version) is not None

    def test_untagged(self):
        self.assertTrue(self.matches("6.13.1-dev-20261221.1234"))
        self.assertFalse(self.matches("6.13.1"))
        self.assertFalse(self.matches("6.13.1-dev-20261221"))

    def test_tag_with_changes(self):
        self.assertTrue(self.matches("6.13.1-dev-20261221.1234", "v6.13.1", False))
        self.assertFalse(self.matches("6.13.1", "v6.13.1", False))

    def test_exact_clean_tag(self):
        self.assertTrue(self.matches("6.13.1", "v6.13.1"))
        self.assertFalse(self.matches("6.13.1-dev-20261221.1234", "v6.13.1"))

    def test_mismatched_clean_tag(self):
        with self.assertRaises(SystemExit):
            self.matches("6.13.1", "v6.13.0")


if __name__ == "__main__":
    unittest.main()
