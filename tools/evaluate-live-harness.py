"""Run opt-in Harness evaluations against a host-selected OpenAI-compatible model."""
import argparse
from decimal import Decimal, InvalidOperation
import json
import os
from pathlib import Path
import re
import statistics
import subprocess
import sys
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parents[1]
PERSONAL = {"reviewedProfileAcrossChats", "memoryCorrectionAndForgetting", "researchWhileChattingThenFollowUp",
            "personalizedBriefUsesOnlySelectedTopic", "hostFilteredBrief", "parallelRequestsKeepSeparateApprovals",
            "resumeGoalAndDeliverWithoutReplayingWork", "parallelGoalRequiresVerifiedInputs", "recoverBookingAfterLostReceipt",
            "parallelBranchFailureResumesWithoutReplayingSibling"}


ADAPTIVE = {"realCalculatorSyntaxError", "localGuideFragmentToCalculator", "resultToCalculator",
            "correctEmptyLookup", "stopAfterTwoMisses"}


def personal_metrics(root, adaptive=False):
    result = {}
    expected = ADAPTIVE if adaptive else PERSONAL
    marker = "ADAPTIVE_EVAL" if adaptive else "PERSONAL_EVAL"
    for name, requests, unknown, incoming, outgoing in re.findall(
        rf"^{marker} (\w+) (\d+) (\d+) (\d+) (\d+)$", root.findtext("system-out", ""), re.M
    ):
        if name not in expected or name in result or int(unknown) > int(requests):
            raise ValueError("Inconsistent evaluation evidence")
        result[name] = dict(requests=int(requests), unknown=int(unknown), input=int(incoming), output=int(outgoing))
    return result


def personal_report(model, rows, expected=PERSONAL):
    totals = {k: sum(r.get(k, 0) for r in rows) for k in ("requests", "unknown", "input", "output")}
    cases = {}
    for name in sorted(expected):
        group = [r for r in rows if r["case"] == name]
        times = [r["seconds"] for r in group if r["status"] == "pass"]
        cases[name] = dict(passed=len(times), trials=len(group),
                           medianSuccessSeconds=statistics.median(times) if times else None)
    return dict(model=model, cases=len(rows), passed=sum(r["status"] == "pass" for r in rows),
                **totals, byCase=cases, rows=rows)


def check_environment():
    for key in ("LIVE_OPENAI_BASE_URL", "LIVE_OPENAI_MODEL"):
        if not os.environ.get(key, "").strip():
            raise SystemExit(f"Set {key} before starting the evaluation.")
    if os.environ.get("LIVE_BAILIAN") == "1":
        if os.environ["LIVE_OPENAI_BASE_URL"] != "https://dashscope.aliyuncs.com/compatible-mode/v1":
            raise SystemExit("Bailian requires its configured HTTPS endpoint.")
        if not os.environ.get("BAILIAN_API_KEY", "").strip():
            raise SystemExit("BAILIAN_API_KEY is required for an opted-in Bailian run.")


def evaluate(rounds, personal=False, adaptive=False):
    check_environment()
    if adaptive and not re.fullmatch(r"http://127\.0\.0\.1:[0-9]+/v1", os.environ["LIVE_OPENAI_BASE_URL"]):
        raise SystemExit("Adaptive JVM evaluation requires a loopback model.")
    suite = "LiveAdaptiveGoalTest" if adaptive else "LivePersonalAgentTest" if personal else "LiveQwen4Test"
    expected = ADAPTIVE if adaptive else PERSONAL if personal else None
    report = ROOT / f"demo/build/test-results/testDebugUnitTest/TEST-dev.ai.elements.demo.{suite}.xml"
    results = []
    names = None
    for index in range(1, rounds + 1):
        report.unlink(missing_ok=True)
        build = subprocess.run(
            ["./gradlew", "--console=plain", ":demo:testDebugUnitTest", "--rerun", "--tests", f"*{suite}*"],
            env=dict(os.environ, LIVE_PERSONAL_AGENT="1" if personal else "0",
                     LIVE_GOAL_INTERPRETER="1" if adaptive else "0"), timeout=1200,
            cwd=ROOT, stdout=sys.stderr,
        )
        if not report.is_file():
            raise SystemExit("Build did not produce a fresh live evaluation report.")
        root = ET.parse(report).getroot()
        cases = root.findall("testcase")
        measurements = personal_metrics(root, adaptive) if expected else {}
        current = {case.attrib["name"] for case in cases}
        if not current or len(current) != len(cases) or (names is not None and current != names):
            raise SystemExit("Missing, repeated or inconsistent test cases.")
        if expected and current != expected:
            raise SystemExit("Incomplete live evaluation suite")
        names = current
        passed = 0
        for case in cases:
            status = next((tag for tag in ("failure", "error", "skipped") if case.find(tag) is not None), "pass")
            passed += status == "pass"
            name = case.attrib["name"]
            if expected and status == "pass" and not measurements.get(name, {}).get("requests"):
                raise SystemExit("Missing model request evidence")
            evidence = measurements.get(name, {})
            if expected and status != "pass":
                # Only a stable failure label is allowed out of the raw JUnit report.
                failure = case.find("failure")
                if failure is not None:
                    label = re.search(r"\bCHECK_([A-Z_]{1,60})\b", failure.get("message", ""))
                    if label:
                        evidence["failedCheck"] = label[1]
            results.append(dict(trial=index, case=name, seconds=float(case.attrib["time"]), status=status, **evidence))
        if build.returncode and passed == len(cases):
            raise SystemExit("Gradle failed outside the reported test cases.")
    return results


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--rounds", type=int, default=1, choices=range(1, 11))
    suites = parser.add_mutually_exclusive_group()
    suites.add_argument("--personal", action="store_true", help="Live personal assistant workflows with synthetic facts")
    suites.add_argument("--adaptive", action="store_true", help="Local read repair, evidence handoff and bounded stopping")
    suites.add_argument("--journeys", action="store_true",
                        help="Live model and real Brave search. At most one search per round.")
    parser.add_argument("--emulator", help="Also test WorkManager and brief delivery on this disposable emulator.")
    parser.add_argument("--usd", nargs=3, metavar=("INPUT_PER_M", "OUTPUT_PER_M", "SEARCH"),
                        help="Estimate from reported tokens and search requests. No rate defaults.")
    args = parser.parse_args()
    if not args.journeys and (args.usd or args.emulator):
        parser.error("--emulator and --usd require --journeys")
    if args.journeys:
        import harness_journeys
        check_environment()
        try:
            rates = [Decimal(x) for x in args.usd] if args.usd else None
            if rates and any(not x.is_finite() or x < 0 or abs(x.adjusted()) > 18 for x in rates):
                parser.error("Invalid USD prices")
        except InvalidOperation:
            parser.error("Invalid USD prices")
        rows = harness_journeys.evaluate(args.rounds, args.emulator)
        print(json.dumps(dict(model=os.environ["LIVE_OPENAI_MODEL"],
                              summary=harness_journeys.summarize(rows, rates), rows=rows), indent=2))
    elif args.personal or args.adaptive:
        rows = evaluate(args.rounds, personal=args.personal, adaptive=args.adaptive)
        selected = ADAPTIVE if args.adaptive else PERSONAL
        print(json.dumps(personal_report(os.environ["LIVE_OPENAI_MODEL"], rows, selected), indent=2))
    else:
        rows = evaluate(args.rounds)
        print(json.dumps(rows, indent=2))
    sys.exit(int(any(row["status"] != "pass" for row in rows)))
