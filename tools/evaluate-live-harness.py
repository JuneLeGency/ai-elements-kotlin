"""Run opt-in Harness evaluations against a host-selected OpenAI-compatible model."""
import argparse
from decimal import Decimal, InvalidOperation
import json
import os
from pathlib import Path
import subprocess
import sys
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parents[1]
REPORT = ROOT / "demo/build/test-results/testDebugUnitTest/TEST-dev.ai.elements.demo.LiveQwen4Test.xml"


def check_environment():
    for key in ("LIVE_OPENAI_BASE_URL", "LIVE_OPENAI_MODEL"):
        if not os.environ.get(key, "").strip():
            raise SystemExit(f"Set {key} before starting the evaluation.")
    if os.environ.get("LIVE_BAILIAN") == "1":
        if os.environ["LIVE_OPENAI_BASE_URL"] != "https://dashscope.aliyuncs.com/compatible-mode/v1":
            raise SystemExit("Bailian requires its configured HTTPS endpoint.")
        if not os.environ.get("BAILIAN_API_KEY", "").strip():
            raise SystemExit("BAILIAN_API_KEY is required for an opted-in Bailian run.")


def evaluate(rounds):
    check_environment()
    results = []
    names = None
    for index in range(1, rounds + 1):
        REPORT.unlink(missing_ok=True)
        build = subprocess.run(
            ["./gradlew", "--console=plain", ":demo:testDebugUnitTest", "--rerun", "--tests", "*LiveQwen4Test*"],
            cwd=ROOT, stdout=sys.stderr,
        )
        if not REPORT.is_file():
            raise SystemExit("Build did not produce a fresh live evaluation report.")
        cases = ET.parse(REPORT).getroot().findall("testcase")
        current = {case.attrib["name"] for case in cases}
        if not current or len(current) != len(cases) or (names is not None and current != names):
            raise SystemExit("Missing, repeated or inconsistent test cases.")
        names = current
        passed = 0
        for case in cases:
            status = next((tag for tag in ("failure", "error", "skipped") if case.find(tag) is not None), "pass")
            passed += status == "pass"
            results.append(dict(trial=index, case=case.attrib["name"], seconds=float(case.attrib["time"]), status=status))
        if build.returncode and passed == len(cases):
            raise SystemExit("Gradle failed outside the reported test cases.")
    return results


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--rounds", type=int, default=1, choices=range(1, 11))
    parser.add_argument("--journeys", action="store_true",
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
    else:
        rows = evaluate(args.rounds)
        print(json.dumps(rows, indent=2))
    sys.exit(int(any(row["status"] != "pass" for row in rows)))
