from decimal import Decimal
import unittest
from xml.etree import ElementTree as ET

import harness_journeys as suite


class JourneyReports(unittest.TestCase):
    def test_exact_price_and_missing_usage(self):
        rates = [Decimal("1.25"), Decimal("3.50"), Decimal("0.015")]
        row = dict(case="price", seconds=1, status="pass", input=2, output=1, searches=1, unknown=0, requests=1)
        self.assertEqual("0.015006", suite.summarize([row], rates)["estimatedUsd"])
        self.assertIsNone(suite.summarize([row])["estimatedUsd"])
        self.assertIsNone(suite.summarize([dict(row, unknown=1)], rates)["estimatedUsd"])
        self.assertIsNone(suite.summarize([dict(case="missing", seconds=None, status="failure")], rates)["estimatedUsd"])

    def test_skipped_duplicate_and_partial_runs_cannot_pass(self):
        report = ET.fromstring("""<testsuite>
          <testcase name="approvedSearchThenCalculate" time="1"><skipped/></testcase>
          <testcase name="declinedSearchStaysLocal" time="2"><failure/></testcase>
          <testcase name="interruptedApprovalRequiresNewDecision" time="1"><error/></testcase>
        </testsuite>""")
        self.assertEqual(["skipped", "failure", "error"], [row["status"] for row in suite.parse_jvm(report, 1)])
        report.append(report[0])
        with self.assertRaises(ValueError):
            list(suite.parse_jvm(report, 1))
        with self.assertRaises(ValueError):
            suite.parse_android("INSTRUMENTATION_CODE: -1", 1)

    def test_instrumentation_exit_zero_does_not_hide_a_failed_case(self):
        lines = []
        for name, key in suite.ANDROID.items():
            lines.extend([
                f"INSTRUMENTATION_STATUS: test={name}",
                "INSTRUMENTATION_STATUS_CODE: 1",
                f"INSTRUMENTATION_STATUS: harnessEval=case={key} tools=calculate requests=2 unknown=0 input=7 output=4 elapsedMs=1500",
                "INSTRUMENTATION_STATUS_CODE: 2",
                f"INSTRUMENTATION_STATUS: test={name}",
                "INSTRUMENTATION_STATUS_CODE: " + ("-2" if key == "brief" else "0"),
            ])
        lines.append("INSTRUMENTATION_CODE: -1")
        rows = suite.parse_android("\n".join(lines), 1)
        self.assertEqual(1, suite.summarize(rows)["passed"])
        self.assertEqual(1.5, rows[0]["seconds"])

    def test_only_sanitized_metrics_enter_the_report(self):
        name = "approvedSearchThenCalculate"
        _, row = suite.metrics(f"case={name} tools=calculate,web_search requests=1 unknown=0 input=1 output=1 text=private")
        self.assertFalse(row["selectionCorrect"])
        self.assertNotIn("private", str(row))
        with self.assertRaises(ValueError):
            suite.metrics(f"case={name} tools=private requests=1 unknown=0 input=1 output=1")
