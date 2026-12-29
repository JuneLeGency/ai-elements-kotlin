"""W1, P3 and local guide repair on a preinstalled, isolated Android fixture. Never supply a production package."""
import argparse
import hashlib
import http.server
import json
import os
from pathlib import Path
import re
import secrets
import ssl
import subprocess
import threading
import time
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
MODEL = "qwen4-max"
URL = "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions"


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def require(condition, why):
    if not condition:
        raise RuntimeError(why)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--xiaomi", action="store_true", help="Explicitly launch the test activity if necessary")
    parser.add_argument("--receipt-gap", action="store_true", help="Stop after local commit before the tool can return")
    parser.add_argument("--handoff", choices=["none", "resume", "revoke"], default="none",
                        help="Force-stop again after enqueue, optionally rotate workspace access first")
    parser.add_argument("--replan", action="store_true", help="Replace a changed prerequisite before releasing a held join")
    parser.add_argument("--guide-repair", action="store_true", help="Recover a local guide miss and calculate from the replacement")
    args = parser.parse_args()
    require(not args.guide_repair or (not args.replan and args.handoff == "none" and not args.receipt_gap),
            "Select one scenario")
    require(not args.replan or (args.handoff == "none" and not args.receipt_gap), "Select one scenario")
    logs = args.output
    logs.mkdir(parents=True, exist_ok=False)
    adb = [os.environ.get("SHARED_ADB", "adb"), "-s", args.serial]
    key = os.environ.pop("BAILIAN_API_KEY")
    require(bool(key.strip()), "Missing Bailian credential")
    token = secrets.token_hex(24)
    evidence = secrets.token_hex(6)
    marker = "files/w1-" + evidence
    paused = threading.Event()
    release = threading.Event()
    start = time.monotonic()
    records = []
    violation = threading.Event()

    def device(*command):
        return subprocess.run(adb + list(command), capture_output=True, check=True,
                              text=True, timeout=40).stdout.strip()

    def fixture(folder):
        base = ROOT / "demo/build/outputs/apk" / folder
        meta = json.loads((base / "output-metadata.json").read_text())
        pkg = meta["applicationId"]
        require(re.fullmatch(r"dev\.ai\.elements\.demo\.recovery\.workspace[a-z0-9]+(?:\.test)?", pkg), "Unexpected fixture")
        path = device("shell", "pm", "path", pkg).removeprefix("package:")
        digest = hashlib.sha256((base / meta["elements"][0]["outputFile"]).read_bytes()).hexdigest()
        require(device("shell", "sha256sum", path).split()[0] == digest, "Installed APK differs")
        return pkg

    app = fixture("debug")
    test = fixture("androidTest/debug")
    require(test == app + ".test", "Mismatched packages")
    context = ssl.create_default_context(cafile="/etc/ssl/cert.pem" if Path("/etc/ssl/cert.pem").exists() else None)
    opener = urllib.request.build_opener(NoRedirect(), urllib.request.HTTPSHandler(context=context))

    class Proxy(http.server.BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_POST(self):
            if (self.path != "/v1/chat/completions" or self.headers.get("Authorization") != "Bearer " + token
                    or len(records) >= 12):
                self.send_error(403)
                return
            raw = self.rfile.read(int(self.headers["Content-Length"]))
            if b"_demoWorkspace" in raw or (args.handoff == "revoke" and release.is_set()):
                violation.set()
                self.send_error(403)
                return
            data = json.loads(raw)
            require(data["model"] == MODEL, "Unexpected model")
            messages = data["messages"]
            tools = [call["function"]["name"] for m in messages for call in m.get("tool_calls", [])]
            record = dict(seconds=round(time.monotonic() - start, 2), tools=tools,
                          reference=b"User-selected excerpts" in raw, resumed=release.is_set())
            if args.guide_repair:
                record["reviewed_miss"] = b"First search_knowledge" in raw and b"no matches" in raw
            if args.replan and b"Selected task results" in raw:
                record["join"] = True
                require(b"LAKE88" in raw and ((b"RIVER73" in raw) != (b"PINE42" in raw)), "Stale dependency")
            records.append(record)
            if not release.is_set() and any(m.get("role") == "tool" and "sha256" in str(m.get("content"))
                                            and "total,1080" in str(m.get("content")) for m in messages):
                record["held"] = True
                print("Holding final inference after read-back", flush=True)
                paused.set()
                release.wait(160)
                return
            print("Bailian", len(records), record, flush=True)
            request = urllib.request.Request(URL, data=raw, headers={
                "Content-Type": "application/json", "Authorization": "Bearer " + key})
            try:
                with opener.open(request, timeout=120) as response:
                    self.send_response(response.status)
                    self.send_header("Content-Type", response.headers["Content-Type"])
                    self.end_headers()
                    for line in response:
                        if line.startswith(b"data: ") and not line.startswith(b"data: [DONE]"):
                            usage = json.loads(line[6:]).get("usage")
                            if usage:
                                record["tokens"] = usage.get("total_tokens")
                        self.wfile.write(line)
                        self.wfile.flush()
            except urllib.error.HTTPError as exc:
                self.send_error(exc.code)

    def pull(path):
        return subprocess.run(adb + ["exec-out", "run-as", app, "cat", path],
                              capture_output=True, timeout=8).stdout

    def phase(name):
        suite = "StageEvaluationTest" if args.replan else "WorkspaceRecoveryEvaluationTest"
        method = "coordinate" if args.replan else "resumeFromVerifiedFile"
        if args.guide_repair:
            suite, method = "EvidenceEvaluationTest#recoverLocalGuideMiss", "recoverLocalGuideMiss"
        command = adb + ["shell", "am", "instrument", "-w", "-r", "-e", "goalPhase", name,
                         "-e", "exercise", "repair" if args.replan else "workspace",
                         "-e", "handoff", args.handoff, "-e", "receiptGap", str(args.receipt_gap).lower(), "-e", "evidenceId", evidence, "-e", "evalPort", str(port), "-e", "modelId", MODEL,
                         "-e", "fixtureId", token, "-e", "class", "dev.ai.elements.demo." + suite,
                         test + "/androidx.test.runner.AndroidJUnitRunner"]
        proc = subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        try:
            if args.xiaomi:
                for _ in range(24):
                    if proc.poll() is not None:
                        break
                    pid = device("shell", "pidof", app, "||", "true")
                    if pid.isdigit() and f"started: {method}" in device(
                            "shell", "logcat", "-d", "--pid=" + pid, "-s", "TestRunner:I"):
                        time.sleep(1)
                        focus = device("shell", "dumpsys window |grep mCurrentFocus=")
                        if app not in focus and ("com.miui.home" in focus or "ConfirmStartActivity" in focus):
                            device("shell", "am", "start", "-W", "-a", "android.intent.action.MAIN",
                                   "-c", "android.intent.category.LAUNCHER", "-n", app + "/dev.ai.elements.demo.MainActivity")
                        break
                    time.sleep(.5)
            killed = False
            stop_queued = name == "workspace-reopen" and args.handoff != "none"
            if name == "workspace" or stop_queued:
                for _ in range(200):
                    if proc.poll() is not None:
                        break
                    ready = (bool(re.fullmatch(rb"[a-zA-Z0-9-]{6,100}", pull(marker + "-queued").strip())) if stop_queued else
                             (args.receipt_gap or paused.is_set()) and len(pull(marker).splitlines()) == 5)
                    if ready:
                        device("shell", "am", "force-stop", app)
                        killed = True
                        break
                    time.sleep(1)
            try:
                output = proc.communicate(timeout=240)[0].replace(token, "<fixture>")
            except subprocess.TimeoutExpired:
                raise RuntimeError("Instrumentation timeout") from None
            (logs / (name + ".log")).write_text(output)
            require(killed if name == "workspace" or stop_queued else "OK (1 test)" in output, name + " failed")
        finally:
            if proc.poll() is None:
                device("shell", "am", "force-stop", app)
                proc.wait(timeout=30)

    with http.server.ThreadingHTTPServer(("127.0.0.1", 0), Proxy) as server:
        port = server.server_port
        remote = "tcp:" + str(port)
        device("reverse", "--no-rebind", remote, remote)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            if args.guide_repair:
                phase("guide-repair")
                require(not violation.is_set() and 1 <= len(records) <= 5, "Unexpected planning calls")
                require(records[-1].get("reviewed_miss"), "Final assessment omitted the original miss")
                print("Guide repair passed", flush=True)
                return
            if args.replan:
                phase("staged")
                require(len(records) == 4 and records[-1].get("join") and not violation.is_set(), "Unexpected model requests")
                print("Replan passed", flush=True)
                return
            phase("workspace")
            print("Interrupted before tool receipt" if args.receipt_gap else "Interrupted after verified publication", flush=True)
            release.set()
            phase("workspace-reopen")
            if args.handoff != "none":
                require(not any(r["resumed"] for r in records), "Inference ran before dispatch")
                print("Interrupted queued handoff", flush=True)
                phase("workspace-dispatch")
            require(not violation.is_set(), "Unexpected request or local metadata reached transport")
            resumed = [r for r in records if r["resumed"]]
            if args.handoff == "revoke":
                require(not resumed, "An expired handoff was sent")
                print("Revoked handoff blocked before inference", flush=True)
                return
            require(resumed and resumed[0]["reference"], "Missing file reference")
            require(all("publish_artifact" not in r["tools"] for r in resumed), "Unexpected replay")
            print("W1 gap passed" if args.receipt_gap else "W1 passed", flush=True)
        finally:
            release.set()
            server.shutdown()
            device("reverse", "--remove", remote)
            (logs / "requests.json").write_text(json.dumps(records, indent=2))
            for name in (("repair", "repaired") if args.replan else ("active", "recovered", "result")):
                image = pull(("files/" if args.replan else marker + "-") + name + ".png")
                if image.startswith(b"\x89PNG"):
                    (logs / (name + ".png")).write_bytes(image)


if __name__ == "__main__":
    main()
