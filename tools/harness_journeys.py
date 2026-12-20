"""Optional live tests of the published Harness paths. Keep reports free of model content."""
from decimal import Decimal
from pathlib import Path
import json
import os
import re
import statistics
import subprocess
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
JVM = {
    "approvedSearchThenCalculate": "web_search,calculate",
    "declinedSearchStaysLocal": "web_search",
    "interruptedApprovalRequiresNewDecision": "web_search",
}
ANDROID = {"scheduledModelReturnsToOriginalChat": "schedule", "chatTaskTriggersExactlyOneBrief": "brief"}
APP = "dev.ai.elements.demo.eval"
REPORT = ROOT / "demo/build/test-results/testDebugUnitTest/TEST-dev.ai.elements.demo.LiveJourneyTest.xml"


def metrics(line):
    """Accept only numeric counters and the known tool vocabulary."""
    fields = dict(item.split("=", 1) for item in line.strip().split())
    keys = {"requests", "unknown", "input", "output"}
    if not keys <= fields.keys():
        raise ValueError("Incomplete usage metrics")
    values = {k: int(fields[k]) for k in keys | ({"approved", "searches", "delayMs", "elapsedMs"} & fields.keys())}
    if any(value < 0 for key, value in values.items() if key != "delayMs"):
        raise ValueError("Invalid usage count")
    tools = fields["tools"]
    if not re.fullmatch(r"(?:web_search|calculate|other|none)(?:,(?:web_search|calculate|other))*", tools):
        raise ValueError("Unexpected tool metric")
    if values["unknown"] > values["requests"]:
        raise ValueError("Unconfirmed count exceeds total requests")
    if "recovered" in fields:
        values["recovered"] = fields["recovered"] == "true"
    values["selectionCorrect"] = tools == JVM.get(fields["case"], "calculate")
    values["tools"] = [] if tools == "none" else tools.split(",")
    return fields["case"], values


def parse_jvm(root, trial):
    signals = {}
    for line in re.findall(r"HARNESS_EVAL ([^\r\n]+)", root.findtext("system-out", "")):
        name, values = metrics(line)
        if name in signals or name not in JVM:
            raise ValueError("Invalid measurement identity")
        signals[name] = values
    cases = root.findall("testcase")
    if sorted(t.get("name") for t in cases) != sorted(JVM):
        raise ValueError("Missing or duplicate journey")
    for case in cases:
        name = case.get("name")
        status = next((tag for tag in ("failure", "error", "skipped") if case.find(tag) is not None), "pass")
        if status == "pass" and not {"searches", "approved", "recovered"} <= signals.get(name, {}).keys():
            raise ValueError("Missing live usage evidence")
        yield dict(trial=trial, case=name, seconds=float(case.get("time")), status=status, **signals.get(name, {}))


def parse_android(output, trial):
    rows = []
    pending = {}
    current = None
    for line in output.splitlines():
        if line.startswith("INSTRUMENTATION_STATUS: harnessEval="):
            name, values = metrics(line.split("=", 1)[1])
            if name in pending or name not in ANDROID.values():
                raise ValueError("Invalid device measurement")
            pending[name] = values
        if line.startswith("INSTRUMENTATION_STATUS: test="):
            current = line.split("=", 1)[1]
        if line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            code = int(line.split()[-1])
            if code in (1, 2):
                continue
            if current not in ANDROID or code > 0:
                raise ValueError("Invalid device result identity")
            name = ANDROID[current]
            values = pending.pop(name, {})
            if code == 0 and not values.get("elapsedMs"):
                raise ValueError("Missing device usage evidence")
            duration = values.pop("elapsedMs", 0) / 1000
            rows.append(dict(trial=trial, case=current, seconds=duration or None,
                             status="pass" if code == 0 else "failure", **values))
    if pending or sorted(r["case"] for r in rows) != sorted(ANDROID) or "INSTRUMENTATION_CODE: -1" not in output:
        raise ValueError("Incomplete instrumentation run")
    return rows


def device(adb, *args, timeout=60):
    return subprocess.run([*adb, *args], capture_output=True, text=True, check=True, timeout=timeout).stdout


def device_config(serial, model, base):
    match = re.fullmatch(r"http://127\.0\.0\.1:(\d{1,5})/v1", base)
    if not re.fullmatch(r"emulator-\d+", serial) or not match or not 1024 <= int(match[1]) <= 65535:
        raise ValueError("Use a disposable emulator and a keyless loopback /v1 endpoint")
    if not re.fullmatch(r"[a-zA-Z0-9._/-]{1,128}", model):
        raise ValueError("Invalid model ID")
    adb = ["adb", "-s", serial]
    if device(adb, "shell", "getprop", "ro.kernel.qemu").strip() != "1":
        raise ValueError("Not an emulator")
    return adb, match[1]


def emulator_trials(adb, local_port, model, rounds):
    subprocess.run(["./gradlew", "--no-configuration-cache", "-I", "tools/eval-demo.gradle",
                    ":demo:assembleDebug", ":demo:assembleDebugAndroidTest"], cwd=ROOT, check=True,
                   stdout=sys.stderr)
    for subdir, package in [("debug", APP), ("androidTest/debug", APP + ".test")]:
        folder = ROOT / "demo/build/outputs/apk" / subdir
        metadata = json.loads((folder / "output-metadata.json").read_text())
        if metadata["applicationId"] != package or len(metadata["elements"]) != 1:
            raise ValueError("Unexpected APK identity")
        apk = folder / metadata["elements"][0]["outputFile"]
        if "Success" not in device(adb, "install", "-r", "-t", str(apk)):
            raise ValueError("Evaluation APK installation failed")
    runner = APP + ".test/androidx.test.runner.AndroidJUnitRunner"
    if f"instrumentation:{runner} (target={APP})" not in device(adb, "shell", "pm", "list", "instrumentation"):
        raise ValueError("Unexpected instrumentation target")
    port = "tcp:" + local_port
    device(adb, "reverse", "--no-rebind", port, port)
    try:
        for trial in range(1, rounds + 1):
            output = device(adb, "shell", "am", "instrument", "-w", "-r", "-e", "evalPort", local_port,
                            "-e", "evalModel", model, "-e", "class", "dev.ai.elements.demo.LiveWorkEvaluationTest",
                            runner, timeout=390)
            yield from parse_android(output, trial)
    finally:
        device(adb, "reverse", "--remove", port)


def evaluate(rounds, serial=None):
    if not os.environ.get("BRAVE_API_KEY", "").strip():
        raise SystemExit("The journey suite requires BRAVE_API_KEY")
    if serial and os.environ.get("LIVE_BAILIAN") == "1":
        raise SystemExit("Use a keyless loopback model with the emulator")
    if serial:
        model = os.environ["LIVE_OPENAI_MODEL"]
        adb, port = device_config(serial, model, os.environ["LIVE_OPENAI_BASE_URL"])
    rows = []
    for trial in range(1, rounds + 1):
        REPORT.unlink(missing_ok=True)
        build = subprocess.run(["./gradlew", "--console=plain", ":demo:testDebugUnitTest", "--rerun",
                                "--tests", "*LiveJourneyTest*"], cwd=ROOT, stdout=sys.stderr,
                               env=dict(os.environ, LIVE_HARNESS_JOURNEY="1"), timeout=420)
        result = list(parse_jvm(ET.parse(REPORT).getroot(), trial))
        if build.returncode and all(r["status"] == "pass" for r in result):
            raise SystemExit("Build failed outside the journey suite")
        rows.extend(result)
    if serial:
        rows.extend(emulator_trials(adb, port, model, rounds))
    return rows


def summarize(rows, prices=None):
    totals = {k: sum(row.get(k, 0) for row in rows) for k in ("requests", "unknown", "input", "output", "searches")}
    cost = None
    if prices is not None and not totals["unknown"] and all("input" in r for r in rows):
        incoming, outgoing, search = prices
        cost = str((totals["input"] * incoming + totals["output"] * outgoing) / Decimal(1_000_000)
                   + totals["searches"] * search)
    cases = {}
    for name in sorted({r["case"] for r in rows}):
        group = [r for r in rows if r["case"] == name]
        times = [r["seconds"] for r in group if r["status"] == "pass" and r["seconds"] is not None]
        cases[name] = dict(trials=len(group), passed=sum(r["status"] == "pass" for r in group),
                           medianSuccessSeconds=statistics.median(times) if times else None)
    return dict(cases=len(rows), passed=sum(r["status"] == "pass" for r in rows), byCase=cases,
                recoveryChecks=sum("recovered" in r for r in rows),
                correctToolSequences=sum(bool(r.get("selectionCorrect")) for r in rows),
                recovered=sum(bool(r.get("recovered")) for r in rows), estimatedUsd=cost, **totals)
