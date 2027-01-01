from pathlib import Path
from tempfile import TemporaryDirectory
from unittest import TestCase

from verify_matrix import verify_tests


class MatrixReportTest(TestCase):
    def test_empty_or_skipped_report_cannot_pass(self):
        with TemporaryDirectory() as folder:
            path = Path(folder)
            with self.assertRaises(ValueError):
                verify_tests(path, "client")
            report = path / "TEST-legacy.xml"
            report.write_text('<testsuite tests="1" errors="0" skipped="1" failures="0"/>')
            with self.assertRaises(ValueError):
                verify_tests(path, "client")
            report.write_text('<testsuite tests="3" errors="0" skipped="1" failures="0"/>')
            self.assertEqual(3, verify_tests(path, "client")["tests"])
            with self.assertRaisesRegex(ValueError, "SharedArchitectureTest"):
                verify_tests(path, "fabric")
