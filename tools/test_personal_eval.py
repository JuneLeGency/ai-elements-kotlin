"""Offline report checks. No model or credentials required."""
from pathlib import Path
import runpy
import unittest
from xml.etree import ElementTree as ET


runner = runpy.run_path(str(Path(__file__).with_name("evaluate-live-harness.py")))
metrics = runner["personal_metrics"]


class PersonalReportTest(unittest.TestCase):
    def test_summary_retains_failures_but_times_only_successes(self):
        case = "hostFilteredBrief"
        rows = [dict(case=case, status="pass", seconds=2.0, input=10),
                dict(case=case, status="failure", seconds=10.0, input=15)]
        report = runner["personal_report"]("test", rows)
        self.assertEqual(25, report["input"])
        self.assertEqual({"passed": 1, "trials": 2, "medianSuccessSeconds": 2.0}, report["byCase"][case])

    def test_rejects_double_counting_and_unknown_usage_overflow(self):
        for data in ("reviewedProfileAcrossChats 1 2 3 4", "other 1 0 3 4",
                     "reviewedProfileAcrossChats 1 0 3 4\nPERSONAL_EVAL reviewedProfileAcrossChats 1 0 3 4"):
            with self.assertRaises(ValueError):
                metrics(ET.fromstring(f"<testsuite><system-out>PERSONAL_EVAL {data}</system-out></testsuite>"))

    def test_adaptive_report_excludes_other_suites_and_preserves_missing_usage(self):
        name = "localGuideFragmentToCalculator"
        root = ET.fromstring(f"""<testsuite><system-out>private response
ADAPTIVE_EVAL {name} 5 1 300 70
PERSONAL_EVAL hostFilteredBrief 3 0 30 20</system-out></testsuite>""")
        values = metrics(root, adaptive=True)
        self.assertEqual({name: dict(requests=5, unknown=1, input=300, output=70)}, values)
        result = runner["personal_report"]("local", [dict(case=name, status="pass", seconds=2, **values[name])],
                                           runner["ADAPTIVE"])
        self.assertEqual(1, result["unknown"])
        self.assertEqual(5, len(result["byCase"]))
        self.assertNotIn("private", str(result))

    def test_only_allowlisted_numeric_evidence_is_exported(self):
        root = ET.fromstring("""<testsuite><system-out>private prompt
PERSONAL_EVAL memoryCorrectionAndForgetting 4 0 101 37
private answer</system-out></testsuite>""")
        self.assertEqual({"memoryCorrectionAndForgetting":
                          {"requests": 4, "unknown": 0, "input": 101, "output": 37}}, metrics(root))
