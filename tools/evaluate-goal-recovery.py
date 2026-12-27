"""Run with android-sim-share and fresh APKs. --local uses a leased loopback model only."""
import http.server
import sys
import json
import os
from pathlib import Path
import re
import secrets
import socket
import subprocess
import tempfile
import threading
import time
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
APK = ROOT / "demo/build/outputs/apk"
MODEL = "qwen3.6-flash"
URL = "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions"


def require(ok, why):
    if not ok:
        raise RuntimeError(why)


def fixture(subdir):
    meta = json.loads((APK / subdir / "output-metadata.json").read_text())
    return meta["applicationId"], APK / subdir / meta["elements"][0]["outputFile"]


def free_port():
    for port in range(5554, 5682, 2):
        try:
            with socket.socket() as console, socket.socket() as transport:
                console.bind(("127.0.0.1", port))
                transport.bind(("127.0.0.1", port + 1))
                return port
        except OSError:
            continue
    raise RuntimeError("No free emulator port pair")


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


class Relay(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        if self.path != "/ready" or self.server.phase != "recover":
            return self.send_error(404)
        self.send_response(204)
        self.end_headers()

    def do_POST(self):
        size = int(self.headers.get("Content-Length", "0"))
        if (self.path != "/v1/chat/completions" or not 0 < size <= 65536 or
                not (self.headers.get("X-Evaluation") == self.server.fixture or (
                    self.server.phase in ("staged", "staged-reopen", "durable", "durable-reopen", "coord", "background", "parent", "parent-reopen", "interpret", "connected", "parallel-start", "parallel-resume") and
                    self.headers.get("Authorization") == "Bearer " + self.server.fixture))):
            return self.send_error(403)
        body = self.rfile.read(size)
        request = json.loads(body)
        if not request.get("stream") or (request.get("model") != self.server.model and not (
                self.server.dag and self.server.phase == "parallel-resume" and request.get("model") == "qwen-plus")):
            return self.send_error(400)
        phase = self.server.phase
        if phase == "connected":
            expected = [{"role": "user", "content": "How many minutes are in 3 hours? Return only the integer."}]
            if self.server.calls or request.get("tools") or request.get("messages") != expected:
                self.server.rejected = True
                return self.send_error(400)
        prompt = next(m["content"] for m in reversed(request["messages"]) if m["role"] == "user")
        if phase.startswith("staged"):
            require(not self.server.key, "Staged fixture is local only")
            if "FAULT_SOURCE" in prompt and any(m["role"] == "tool" for m in request["messages"]):
                self.server.source_faults += 1
                return self.send_error(400)
            context = json.dumps(request["messages"], ensure_ascii=False)
            if self.server.loop:
                system = " ".join(m["content"] for m in request["messages"] if m["role"] == "system")
                verifying = "INDEPENDENT_CHECK" in system
                if verifying:
                    require("FORMAT_842" not in context and "next-action" not in prompt and not request.get("tools"),
                            "Verifier received memory or tools")
                    self.server.reviews += 1
                    if self.server.simulate_revision and self.server.reviews == 1:
                        # Fault injection is confined to the opt-in test relay, never the app.
                        request["messages"][0]["content"] = 'Review drill. Respond only with {"verdict":"revise"}.'
                elif "DRAFT_STAGE" in system or "FINAL_REVIEW" in system:
                    require("FORMAT_842" in context, "Authorized preference missing")
            for kind in ("DRAFT_STAGE", "FINAL_REVIEW"):
                if kind in context:
                    require(not request.get("tools"), "Stage must be tool free")
                    require("RIVER73" in prompt and "PINE42" in prompt, "Missing original results")
                    self.server.stages.append(kind)
            print("Stage request", self.server.calls + 1, self.server.stages, flush=True)
        elif phase.startswith("durable"):
            require(not self.server.key, "Local goal evaluation only")
            require("STALE_JOIN" not in prompt, "Stale dependency reached inference")
            if "Selected task results." in prompt and ("AUTO_JOIN" in prompt or "REVIEW_JOIN" in prompt):
                require(not request.get("tools"), "Unexpected tool on result-only task")
                require("SEED73" in prompt and "LAKE42" in prompt, "Missing dependency")
                require(("AUTO_JOIN" in prompt) == (phase == "durable"), "Unexpected join or replay")
                self.server.joins += 1
            if "CLASSIC_ONLY" in prompt:
                require("SEED73" not in prompt and "LAKE42" not in prompt, "Result leaked into classic turn")
                self.server.classic += 1
            print("Goal turn", self.server.calls + 1, "joins", self.server.joins, flush=True)
        elif phase == "coord":
            require(not self.server.key, "Coordination only uses the local fixture")
            if "COORD_FAILURE" in prompt:
                self.server.faults += 1
                return self.send_error(400)
            if self.server.calls:
                require("OLD_ONLY" not in json.dumps(request["messages"]), "Replaced goal leaked into fresh run")
            if "Combine both report codes" in prompt:
                require(all(code in prompt for code in ("CEDAR42", "ORCHID71")), "Missing task result")
                self.server.summaries += 1
            print("Coordination turn", self.server.calls + 1, flush=True)
        elif phase.startswith("parent"):
            require(not self.server.key, "Local parent evaluation only")
            roles = [item["role"] for item in request["messages"]]
            require(roles.count("user") == 1, "Unexpected parent or sibling history")
            require("Blue" not in json.dumps(request["messages"]) or "Which color" in prompt,
                    "Private answer crossed task boundaries")
        elif phase == "background":
            if "8765" in prompt:
                if not any(m["role"] == "tool" for m in request["messages"]):
                    require(not self.server.paused.is_set(), "Duplicate first dispatch")
                    self.server.paused.set()
                    for _ in range(180):
                        if self.server.release.is_set():
                            return
                        if self.server.foreground_finished():
                            break
                        time.sleep(0.4)
                    else:
                        return self.send_error(408)
                    self.server.branches.append("background")
                else:
                    self.server.branches.append("receipt")
            else:
                require("READY" in prompt and "8765" not in json.dumps(request["messages"]),
                        "Task input leaked into the foreground")
                require(self.server.paused.wait(10), "Expected an in-flight background call")
                self.server.branches.append("foreground")
        elif phase == "interpret":
            prefixes = ["Plan the minimum", "Check every user"]
            if self.server.adaptive:
                print("Read goal", self.server.calls + 1,
                      "assessment" if prompt.startswith("Check every user") else
                      "repair" if "This read failed" in prompt else
                      "continuation" if "Facts:" in prompt else "proposal", flush=True)
                prefixes *= 3
                if self.server.calls == 2:
                    require("2–6" in prompt and "Facts:" in prompt, "Missing verified guide input")
                if self.server.calls == 3:
                    require("54" in prompt and "calculate" in prompt, "Missing calculated receipt")
                if self.server.calls == 4:
                    require("This read failed" in prompt, "Expected a correction request")
                if self.server.calls == 5:
                    require("333" in prompt and "calculate" in prompt, "Missing repaired receipt")
            require(self.server.calls < len(prefixes) and prompt.startswith(prefixes[self.server.calls])
                    and not request.get("tools"), "Unexpected goal request")
            require("web_search" not in prompt and "web_fetch" not in prompt, "Unexpected network tool")
        elif self.server.evidence:
            step = "refine" if phase == "parallel-start" else "verify"
            prefix = "Shorten search:" if step == "refine" else "Compare sources for"
            require(prompt.startswith(prefix) and not request.get("tools"), "Unexpected evidence request")
            require(step not in self.server.branches, "Duplicate evidence request")
            self.server.branches.append(step)
            print("Evidence step", step, flush=True)
        elif phase.startswith("parallel-"):
            step = "rail" if prompt.startswith("Rail:") else "hotel" if prompt.startswith("Hotel:") else "join"
            if self.server.cost:
                if prompt.startswith("Plan expenses:"):
                    step = "plan"
                    require(not request.get("tools"), "Planner cannot use tools")
                elif prompt.startswith("Line: calculate 3*86"):
                    step = "rail"
                elif prompt.startswith("Line: calculate 2*175"):
                    step = "hotel"
                elif prompt.startswith("Audit: calculate 258+350"):
                    step = "check"
                else:
                    raise RuntimeError("Unexpected inference for local total or unknown step")
                if step != "plan":
                    names = [t["function"]["name"] for t in request.get("tools", [])]
                    require(names == ["calculate"], "Wrong tool scope")
            if self.server.dag:
                if prompt.startswith("Review read-only"):
                    step = "advice"
                    require(not request.get("tools") and "b status=INTERRUPTED" in prompt and
                            all(value not in json.dumps(request["messages"]) for value in ("Rail:", "Hotel:", "258")),
                            "Review must see only step metadata")
                elif prompt.startswith("Check:"):
                    step = "check"
                    require("258" in prompt and "350" in prompt and any(
                        "reviewer" in str(m) for m in request["messages"] if m["role"] == "system"),
                        "Missing reviewer role or dependency")
                require(request["model"] == ("qwen-plus" if step == "check" else MODEL), "Wrong model")
            if phase == "parallel-start" and step == "hotel":
                self.server.paused.set()
                self.server.release.wait(180)
                return
            if (phase == "parallel-start") != (step in ("plan", "rail")):
                self.server.rejected = True
                return self.send_error(409)
            self.server.branches.append(step)
            if self.server.cost:
                print("Cost step", step, self.server.branches.count(step), flush=True)
            if self.server.branches.count(step) > 2:
                self.server.rejected = True
                return self.send_error(409)
        if phase == "prepare" and "2 * 175" in prompt:
            self.server.paused.set()
            self.server.release.wait(90)
            return
        # Reject exactly one hotel request locally. Never send rejected work to the provider.
        if phase == "recover" and "2 * 175" in prompt and self.server.retry_elapsed is None:
            if self.server.throttled_at is None:
                self.server.throttled_at = time.monotonic()
                self.send_response(429)
                self.send_header("Retry-After", "5")
                self.send_header("Content-Length", "0")
                self.end_headers()
                return
            self.server.retry_elapsed = time.monotonic() - self.server.throttled_at
            if self.server.retry_elapsed < 5:
                return self.send_error(409)
        if phase == "reconcile":
            self.server.calls += 1
            return self.send_error(409)
        if phase == "offline":
            self.server.cut.set()
            self.connection.shutdown(socket.SHUT_RDWR)
            return
        self.server.calls += 1
        if self.server.calls > 12:
            return self.send_error(429)
        # The approved plan mandates a calculator receipt. Require the sole allowed tool on
        # the first turn and omit it after its result. Planning/replanning stays model-driven.
        if self.server.key:
            request["enable_thinking"] = False
        if request.get("tools") and not self.server.cost and phase not in ("staged", "staged-reopen", "durable", "durable-reopen", "coord", "background", "parent", "parent-reopen"):
            names = [tool["function"]["name"] for tool in request["tools"]]
            require(names == ["calculate"], "Unexpected tool in recovery fixture")
            if any(message["role"] == "tool" for message in request["messages"]):
                request["tool_choice"] = "none"
            else:
                request["tool_choice"] = {"type": "function", "function": {"name": "calculate"}}
        body = json.dumps(request).encode()
        headers = {"Content-Type": "application/json"}
        if self.server.key:
            headers["Authorization"] = "Bearer " + self.server.key
        req = urllib.request.Request(self.server.endpoint, data=body, headers=headers)
        try:
            with self.server.opener.open(req, timeout=80) as result:
                self.send_response(200)
                self.send_header("Content-Type", "text/event-stream")
                self.end_headers()
                review = phase == "parallel-resume" and step in ("advice", "verify")
                answer = ""
                for line in result:
                    if review and line.startswith(b"data:") and b"[DONE]" not in line:
                        for part in json.loads(line[5:]).get("choices", []):
                            answer += part["delta"].get("content") or ""
                    self.wfile.write(line)
                    self.wfile.flush()
                if review and step == "verify":
                    try:
                        pair = json.loads(answer.strip().removeprefix("```json").removesuffix("```").strip())
                        relation = pair.get("relation")
                        require(relation in ("agree", "conflict", "unclear"), "Unexpected relation")
                        for field in ("guide", "page"):
                            passages = json.loads(prompt.split("\n" + field + "=")[1].split("\n")[0])
                            require(type(pair[field]) is int and 0 <= pair[field] < len(passages), "Bad index")
                        self.server.relation = relation
                        print("Validated source pair", relation, flush=True)
                    except (ValueError, TypeError, IndexError, KeyError, AttributeError):
                        print("No structured source pair", flush=True)
                elif review:
                    print("Review selected B:", answer.strip().replace(" ", "") == '["b"]', flush=True)
        except OSError as exc:
            print("Upstream transport failure", type(exc).__name__, flush=True)
            self.close_connection = True


def main():
    avd = os.environ["SHARED_AVD"]
    api = {"Pixel_9": "36", "Pixel_9_API37": "37"}.get(avd)
    require(api is not None, "Expected shared phone or api37")
    app, apk = fixture("debug")
    test, test_apk = fixture("androidTest/debug")
    require(re.fullmatch(r"dev\.ai\.elements\.demo\.recovery\.[a-z][a-z0-9]{5,24}", app)
            and test == app + ".test" and apk.is_file() and test_apk.is_file(), "Check fixture build")
    if "SSL_CERT_FILE" not in os.environ and Path("/etc/ssl/cert.pem").is_file():
        os.environ["SSL_CERT_FILE"] = "/etc/ssl/cert.pem"
    local = "--local" in sys.argv
    loop = "--loop" in sys.argv
    chat = "--chat" in sys.argv
    key = os.environ.pop("BAILIAN_API_KEY", "").strip()
    endpoint, model = URL, MODEL
    require(local or not {"--interpret", "--adaptive", "--background", "--parent", "--coord", "--durable", "--staged", "--loop", "--chat"}.intersection(sys.argv), "Goal interpretation fixture requires --local")
    if local:
        require(sorted(sys.argv[1:]) in (["--cost", "--local"], ["--evidence", "--local"], ["--interpret", "--local"],
                                        ["--adaptive", "--local"], ["--background", "--local"], ["--local", "--parent"], ["--coord", "--local"], ["--durable", "--local"], ["--local", "--staged"], ["--local", "--loop"], ["--chat", "--local"]),
                "Choose one of --cost, --interpret, --adaptive, --background, --parent, --coord, --durable, --staged, --loop, --chat or --evidence for local inference")
        key = ""
        base = os.environ.get("LIVE_OPENAI_BASE_URL", "")
        model = os.environ.get("LIVE_OPENAI_MODEL", "")
        match = re.fullmatch(r"http://127\.0\.0\.1:([0-9]{4,5})/v1", base)
        require(match and 1024 <= int(match[1]) <= 65535 and
                re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9_.-]{0,127}", model), "Expected a loopback model")
        endpoint = base + "/chat/completions"
    else:
        require(key, "Missing Bailian key")
    os.environ.pop("BAILIAN_KEY", None)
    logs = Path(tempfile.mkdtemp(prefix="ae-goal-"))
    port = free_port()
    serial = f"emulator-{port}"
    adb = [os.environ["SHARED_ADB"], "-s", serial]
    print("Evidence", logs, app, serial, flush=True)

    def device(*args, check=True):
        return subprocess.run(adb + list(args), stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                              text=True, check=check, timeout=90).stdout.strip()

    def matches():
        return avd in device("emu", "avd", "name", check=False).splitlines()

    def boot(previous=None):
        for _ in range(180):
            require(process.poll() is None, "Owned emulator exited")
            if matches() and device("shell", "getprop", "sys.boot_completed", check=False) == "1":
                boot_id = device("shell", "cat", "/proc/sys/kernel/random/boot_id")
                if boot_id != previous and re.fullmatch("[a-f0-9-]{36}", boot_id):
                    info = device("shell", "getprop ro.build.version.sdk; getprop ro.product.cpu.abi; getconf PAGE_SIZE; getprop ro.build.characteristics")
                    require(info.splitlines()[:3] == [api, "arm64-v8a", "4096"], info)
                    print("Boot", boot_id, info.replace("\n", " "), flush=True)
                    return boot_id
            time.sleep(1)
        raise RuntimeError("Boot or identity check failed")

    def diagnostics(stage):
        state = device("shell", "dumpsys", "package", app, check=False)
        jobs = device("shell", "dumpsys", "jobscheduler", app, check=False)
        entries = [line.strip() for line in state.splitlines() if "stopped=" in line or "RescheduleReceiver" in line]
        # Some Android releases include unrelated global history even in a scoped dump.
        # Retain only the fixture job's constraint lines.
        selected = False
        for line in jobs.splitlines():
            label = line.strip()
            if label.startswith("JOB "):
                selected = app + "/" in label
            if selected and label.startswith(("Unsatisfied constraints:", "Required constraints:",
                                              "Satisfied constraints:", "Job Ready:", "Standby bucket:")):
                entries.append(label)
        if stage.startswith("postboot"):
            files = device("shell", "run-as", app, "ls", "files/trip", check=False).splitlines()
            entries.append("Journal present: " + str("tasks.json" in files))
            entries.append("Worker started: " + str("wake-stage" in files))
            entries.append("Boot receiver: " + str("boot-observed" in files))
        summary = "\n".join(entries[:20])
        (logs / (stage + ".log")).write_text(summary)
        print(stage, summary[:800], flush=True)

    def instrument(phase, fixture_case=None):
        server.phase = phase
        server.dag = "--parallel-dag" in sys.argv
        server.cost = "--cost" in sys.argv
        server.evidence = "--evidence" in sys.argv
        server.adaptive = "--adaptive" in sys.argv
        handoff = "--handoff" in sys.argv or "--queued-retry" in sys.argv
        kill_at_checkpoint = not (loop or chat) and phase in ("prepare", "recover", "parallel-start", "background", "parent", "durable", "staged") or (handoff and phase == "offline")
        output = logs / (phase + ".log")
        with output.open("w") as stream:
            proc = subprocess.Popen(adb + ["shell", "am", "instrument", "-w", "-r",
                "-e", "class", ("dev.ai.elements.demo." + fixture_case if fixture_case else
                                "dev.ai.elements.demo.StageEvaluationTest" if phase.startswith("staged")
                                else "dev.ai.elements.demo.DurableGoalEvaluationTest" if phase.startswith("durable")
                                else "dev.ai.elements.demo.CoordinationEvaluationTest" if phase == "coord"
                                else "dev.ai.elements.demo.ConnectedTextEvaluationTest" if phase == "connected"
                                else "dev.ai.elements.demo.ParentInteractionEvaluationTest" if phase.startswith("parent")
                                else "dev.ai.elements.demo.BackgroundSendEvaluationTest" if phase.startswith("background")
                                else "dev.ai.elements.demo.EvidenceEvaluationTest" if server.evidence or phase == "interpret"
                                else "dev.ai.elements.demo.ParallelGoalEvaluationTest" if phase.startswith("parallel-")
                                else "dev.ai.elements.demo.GoalRecoveryEvaluationTest"),
                "-e", "exercise", "loop" if loop else "chat" if chat else "standard",
                "-e", "modelId", model, "-e", "goalPhase", phase, "-e", "evalPort", str(server.server_port),
                "-e", "evidence", str(server.evidence).lower(), "-e", "adaptive", str(server.adaptive).lower(),
                "-e", "dag", str(server.dag).lower(), "-e", "cost", str(server.cost).lower(),
                "-e", "handoff", str(handoff).lower(),
                "-e", "queuedRetry", str("--queued-retry" in sys.argv).lower(),
                "-e", "fixtureId", server.fixture, test + "/androidx.test.runner.AndroidJUnitRunner"],
                stdout=stream, stderr=subprocess.STDOUT)
            try:
                if kill_at_checkpoint:
                    ready = False
                    for _ in range(190):
                        if proc.poll() is not None:
                            break
                        if phase == "parallel-start":
                            time.sleep(1)
                            marker = device("shell", "run-as", app, "cat", "files/parallel-ready", check=False)
                            ready = (bool(re.fullmatch("[a-f0-9-]{36}", marker)) if server.evidence else
                                     server.paused.is_set() and marker == "ready")
                        elif phase == "staged":
                            time.sleep(1)
                            ready = len(device("shell", "run-as", app, "cat", "files/stage-ready", check=False).splitlines()) == 4
                        elif phase == "durable":
                            time.sleep(1)
                            ready = len(device("shell", "run-as", app, "cat", "files/durable-ready", check=False).splitlines()) == 4
                        elif phase == "parent":
                            time.sleep(1)
                            ready = len(device("shell", "run-as", app, "cat", "files/parent-ready", check=False).splitlines()) == 3
                        elif phase == "background":
                            time.sleep(1)
                            ready = device("shell", "run-as", app, "cat", "files/effect-ready", check=False) == "ready"
                        elif phase == "prepare":
                            ready = server.paused.wait(1)
                        else:
                            time.sleep(1)
                            marker = "handoff-ready" if phase == "offline" else "receipt-ready"
                            ready = device("shell", "run-as", app, "cat", "files/trip/" + marker,
                                           check=False) == "ready"
                        if ready:
                            break
                    if not ready and matches():
                        # Only retain exit reasons and stack frames of this isolated fixture.
                        exits = device("shell", "dumpsys", "activity", "exit-info", app, check=False)
                        reasons = re.findall(r"reason=([0-9]+\s*\([A-Z_ ]+\))", exits)
                        (logs / (phase + "-exit.txt")).write_text("\n".join(reasons[:6]))
                        uid = device("shell", "run-as", app, "id", "-u", check=False)
                        if uid.isdigit():
                            crash = device("logcat", "-b", "crash", "-d", "--uid=" + uid, check=False)
                            frames = re.findall(r"\bat (dev\.ai\.elements\.[^\n ]+)", crash)
                            (logs / (phase + "-frames.txt")).write_text("\n".join(frames[:12]))
                    require(ready, "Checkpoint not reached. Inspect " + str(output))
                    pid = device("shell", "pidof", app)
                    require(pid.isdigit() and matches(), "Unexpected PID or AVD")
                    device("shell", "run-as", app, "kill", "-9", pid)
                    print("Killed at", phase, pid, flush=True)
                    server.release.set()
                proc.wait(timeout=210)
            finally:
                if proc.poll() is None:
                    proc.terminate()
                    proc.wait()
        if kill_at_checkpoint:
            require(not device("shell", "pidof", app, check=False), "App still running")
        else:
            require("OK (1 test)" in output.read_text() and "INSTRUMENTATION_STATUS_CODE: 0" in output.read_text(),
                    "Inspect " + str(output))
        print(phase, "OK, upstream requests", server.calls, flush=True)

    with http.server.ThreadingHTTPServer(("127.0.0.1", 0), Relay) as server:
        server.key = key
        server.model, server.endpoint = model, endpoint
        server.opener = urllib.request.build_opener(NoRedirect(), *([urllib.request.ProxyHandler({})] if local else []))
        server.fixture = secrets.token_hex(16)
        server.loop = server.simulate_revision = loop
        server.reviews = 0
        server.calls = 0
        server.throttled_at = server.retry_elapsed = None
        server.phase = "prepare"
        server.paused, server.release, server.cut = (threading.Event() for _ in range(3))
        mapping = f"tcp:{server.server_port}"
        threading.Thread(target=server.serve_forever, daemon=True).start()
        with (logs / "emulator.log").open("w") as log:
            process = subprocess.Popen([os.environ["SHARED_EMULATOR"], "-avd", avd, "-port", str(port),
                "-no-window", "-no-audio", "-no-snapshot-load", "-no-snapshot-save"], stdout=log, stderr=log)
        mapped = False
        try:
            first = boot()
            packages = device("shell", "pm", "list", "packages", "-u", app)
            require(not packages, "Package already exists. Build a fresh fixture.")
            for path in (apk, test_apk):
                report = device("install", "-t", str(path), check=False)
                if "Success" not in report:
                    print(device("shell", "df", "-h", "/data"), flush=True)
                    raise RuntimeError("Installation failed: " + report[-600:])
            device("reverse", "--no-rebind", mapping, mapping)
            mapped = True
            # Android suppresses boot broadcasts to never-launched packages. Open the fresh
            # fixture once before the fault sequence, never between reboot and worker receipt.
            device("shell", "am", "start", "-W", "-n", app + "/dev.ai.elements.demo.MainActivity")
            if loop:
                server.stages = []
                server.source_faults = 0
                instrument("staged")
                require(server.calls == 7 and server.reviews == 2 and
                        server.stages == ["DRAFT_STAGE", "FINAL_REVIEW", "FINAL_REVIEW"], "Unexpected review loop")
                for name in ("plan", "schedule", "next", "conversation", "answer"):
                    image = subprocess.run(adb + ["exec-out", "run-as", app, "cat", f"files/{name}.png"],
                                           capture_output=True, timeout=30, check=True).stdout
                    require(image.startswith(b"\x89PNG"), "Missing loop capture")
                    (logs / f"{name}.png").write_bytes(image)
                return
            if "--staged" in sys.argv:
                server.stages = []
                server.source_faults = 0
                instrument("staged")
                require(server.calls == 3 and server.stages == ["DRAFT_STAGE"], "Premature review")
                _, task_id, run_id, due = device("shell", "run-as", app, "cat", "files/stage-ready").splitlines()
                for _ in range(145):
                    time.sleep(1)
                    state = json.loads(device("shell", "run-as", app, "cat", "files/personal-tasks.json"))
                    target = next(t for t in state if t["id"] == task_id and t["runId"] == run_id)
                    if target.get("status") in ("COMPLETED", "FAILED", "INTERRUPTED"):
                        break
                else:
                    diagnostics("stage-delay")
                    raise RuntimeError("Timed worker did not finish")
                require(target.get("status") == "COMPLETED", "Worker failed acceptance")
                elapsed = target["attempts"][-1]["startedAt"] - int(due)
                require(elapsed >= 0 and server.calls == 4, "Early or duplicated timed work")
                print("Background review committed before reopening, delay ms", elapsed, flush=True)
                instrument("staged-reopen")
                require(server.source_faults == 1 and server.stages == ["DRAFT_STAGE", "FINAL_REVIEW"] and server.calls == 6,
                        "Unexpected stage replay or unapproved request")
                for name in ("plan", "schedule", "next", "repair", "repaired"):
                    image = subprocess.run(adb + ["exec-out", "run-as", app, "cat", f"files/{name}.png"],
                                           capture_output=True, timeout=30, check=True).stdout
                    require(image.startswith(b"\x89PNG"), "Missing stage capture")
                    (logs / f"{name}.png").write_bytes(image)
                return
            if "--durable" in sys.argv:
                server.joins = server.classic = 0
                instrument("durable")
                require(server.joins == 1 and server.calls == 4, "Unexpected calls before restart")
                instrument("durable-reopen")
                require(server.joins == 2 and server.classic == 1, "Unexpected joins or classic turns")
                for name in ("selection", "waiting", "review", "classic", "suggestion", "stale"):
                    image = subprocess.run(adb + ["exec-out", "run-as", app, "cat", f"files/{name}.png"],
                                           capture_output=True, timeout=30, check=True).stdout
                    require(image.startswith(b"\x89PNG"), "Missing goal capture")
                    (logs / f"{name}.png").write_bytes(image)
                return
            if "--coord" in sys.argv:
                server.summaries = server.faults = 0
                instrument("coord")
                require(server.calls == 6 and server.summaries == server.faults == 1,
                        "Unexpected inference, summary or fault count")
                for name in ("change", "summary", "clarify", "alert", "failures"):
                    image = subprocess.run(adb + ["exec-out", "run-as", app, "cat", f"files/{name}.png"],
                                           capture_output=True, timeout=30, check=True).stdout
                    require(image.startswith(b"\x89PNG"), "Missing coordination capture")
                    (logs / f"{name}.png").write_bytes(image)
                instrument("commands", "TaskCommandTest#chatCommands_confirmSameNameAndRejectStaleAndForeignActions")
                return
            if "--parent" in sys.argv:
                instrument("parent")
                require(server.calls == 7, "Unexpected pre-interruption inference count")
                instrument("parent-reopen")
                require(server.calls == 9, "Unexpected recovery inference count")
                for name in ("question", "approval", "waiting", "interrupted", "resumed"):
                    image = subprocess.run(adb + ["exec-out", "run-as", app, "cat", f"files/{name}.png"],
                                           capture_output=True, timeout=30, check=True).stdout
                    require(image.startswith(b"\x89PNG"), "Missing parent interaction capture")
                    (logs / f"{name}.png").write_bytes(image)
                for label, case in (
                    ("feedback", "HumanFeedbackFlowTest#manualTaskReportsBackToTheSameChatWithoutSendingHumanDataOrStartingExtraInference"),
                    ("router", "HumanFeedbackFlowTest#automaticDelegationYieldsOnApprovalAndReturnsTheDecisionToTheFrontDesk"),
                    ("meter", "TaskSpendFlowTest#chatSearchIsMeteredOnlyAfterApprovalAndShowsTheOriginalRunFee"),
                    ("navigation", "PersonalTasksTest#backgroundTasks_surviveNavigation_andRouteDecisionsByRun"),
                ):
                    instrument(label, case)
                require(server.calls == 9, "Unexpected inference in offline fixtures")
                return
            if "--background" in sys.argv or chat:
                server.branches = []
                server.foreground_finished = lambda: device(
                    "shell", "run-as", app, "cat", "files/foreground-finished", check=False) == "ready"
                instrument("background")
                if not chat:
                    instrument("background-reopen")
                require(server.calls == 3, "Unexpected inference during recovery")
                require(server.branches == ["foreground", "background", "receipt"], "Unexpected task order")
                (logs / "branches.json").write_text(json.dumps(server.branches))
                if not chat:
                    polls = device("shell", "run-as", app, "cat", "files/polls")
                    require(re.fullmatch(r"1 [0-9]+\s+2 [0-9]+", polls), "Unexpected recovery checks")
                    (logs / "polls.txt").write_text(polls + "\n")
                for name in ("running.png", "center.png", "report.png", "history.png"):
                    image = subprocess.run(adb + ["exec-out", "run-as", app, "cat", "files/" + name],
                                           capture_output=True, timeout=30, check=True).stdout
                    require(image.startswith(b"\x89PNG"), "Missing background task capture")
                    (logs / name).write_bytes(image)
                if chat:
                    instrument("history", "RunHistoryFlowTest#olderReportUsesItsOwnToolsAndCannotApproveThePendingFollowUp")
                    instrument("timeline", "TaskCommandTest#chatReceipts_surviveReadAndReopen_withoutEnteringTheModelHistory")
                return
            if "--interpret" in sys.argv or "--adaptive" in sys.argv:
                instrument("interpret")
                require(server.calls == (6 if server.adaptive else 2), "Unexpected proposal or assessment count")
                image = subprocess.run(adb + ["exec-out", "run-as", app, "cat", "files/interpreted.png"],
                                       capture_output=True, timeout=30, check=True).stdout
                require(image.startswith(b"\x89PNG"), "Missing task panel")
                (logs / "interpreted.png").write_bytes(image)
                return
            if "--evidence" in sys.argv:
                server.branches = []
                instrument("parallel-start")
                instrument("parallel-resume")
                require(getattr(server, "relation", None), "No validated source pair")
                require(server.branches == ["refine", "verify"], "Expected one query change and one comparison")
                (logs / "branches.json").write_text(json.dumps(server.branches))
                for name in ("pending.png", "checked.png"):
                    image = subprocess.run(adb + ["exec-out", "run-as", app, "cat", f"files/{name}"],
                                           capture_output=True, timeout=30, check=True).stdout
                    require(image.startswith(b"\x89PNG"), "Missing evidence panel")
                    (logs / name).write_bytes(image)
                return
            if any(flag in sys.argv for flag in ("--parallel", "--parallel-dag", "--cost")):
                server.branches = []
                server.rejected = False
                instrument("parallel-start")
                if server.cost:
                    require(server.branches in (["plan", "rail"], ["plan", "rail", "rail"]), "Unexpected plan or rail")
                else:
                    require(server.branches == ["rail", "rail"], "Expected exactly one completed rail tool loop")
                try:
                    instrument("parallel-resume")
                finally:
                    (logs / "branches.json").write_text(json.dumps(server.branches))
                expected = (["rail", "rail", "advice", "hotel", "hotel", "check", "check", "join", "join"]
                            if server.dag else ["rail", "rail", "hotel", "hotel", "join", "join"])
                if server.cost:
                    # Model calls a tool (two turns) or the host checks its direct answer (one).
                    expected = ["plan"]
                    for step in ("rail", "hotel", "check"):
                        count = server.branches.count(step)
                        require(count in (1, 2), "Missing step or duplicate call")
                        expected.extend([step] * count)
                require(not server.rejected and server.branches == expected,
                        "Unexpected replay or premature join")
                captures = ["running", "interrupted", "completed", "history", "total"]
                if server.dag or server.cost:
                    captures.append("review")
                for name in captures:
                    file = f"parallel-{name}.png"
                    image = subprocess.run(adb + ["exec-out", "run-as", app, "cat", f"files/{file}"],
                                           capture_output=True, timeout=30, check=True).stdout
                    require(image.startswith(b"\x89PNG"), "Missing task center capture")
                    (logs / file).write_bytes(image)
                print("Verified", server.branches, flush=True)
                return
            if "--connected-text" in sys.argv:
                server.rejected = False
                instrument("connected")
                require(server.calls == 1 and not server.rejected, "Unexpected request content or duplicate dispatch")
                return
            instrument("prepare")
            instrument("offline")
            require(server.cut.is_set(), "No interrupted socket")
            diagnostics("scheduled")
            device("reverse", "--remove", mapping)
            mapped = False
            require(matches() and process.poll() is None, "Device changed")
            device("reboot")
            time.sleep(3)
            boot(first)
            server.phase = "recover"
            device("reverse", "--no-rebind", mapping, mapping)
            mapped = True
            # No Activity or instrumentation may start the app until WorkManager has committed.
            for tick in range(180):
                if tick in (15, 35, 70, 120, 175):
                    diagnostics("postboot-" + str(tick))
                    stage = device("shell", "run-as", app, "cat", "files/trip/wake-stage", check=False)
                    if re.fullmatch(r"[a-z-]+", stage):
                        print("Worker stage", stage, "calls", server.calls, "delay", server.retry_elapsed, flush=True)
                    # Only retain status codes and counts from the synthetic task journal.
                    raw = device("shell", "run-as", app, "cat", "files/trip/tasks.json", check=False)
                    if raw.startswith("["):
                        for row in json.loads(raw):
                            if row.get("agent") == "hotel":
                                states = [(a.get("status"), a.get("failure")) for a in row.get("attempts", [])]
                                print("Hotel states", states, flush=True)
                                (logs / f"attempts-{tick}.json").write_text(json.dumps(states))
                marker = device("shell", "run-as", app, "cat", "files/trip/worker-done", check=False)
                if re.fullmatch(r"verified \d+ \d+", marker):
                    break
                time.sleep(1)
            else:
                raise RuntimeError("No verified background receipt after reboot")
            require(server.calls == 5, "Unexpected model requests before foreground recovery")
            transfer = device("shell", "run-as", app, "cat", "files/trip/transfer-result")
            if "--queued-retry" in sys.argv:
                reused = device("shell", "run-as", app, "cat", "files/trip/reused-queue")
                require(reused == "verified", "Old wake did not preserve queued successor")
                (logs / "queued.log").write_text("stale wake rejected, queued retry retained\n")
            expected = "ALREADY_ACQUIRED" if {"--handoff", "--queued-retry"}.intersection(sys.argv) else "ACQUIRED"
            require(transfer == expected, "Unexpected handoff state")
            print("Plan handoff", transfer, flush=True)
            (logs / "handoff.log").write_text(transfer + "\n")
            broadcast = device("shell", "run-as", app, "cat", "files/trip/boot-observed", check=False)
            observed = broadcast if broadcast in ("received", "registered") else "not-observed"
            evidence = f"WorkManager {marker} boot={observed} upstream requests={server.calls}"
            print(evidence, flush=True)
            (logs / "worker.log").write_text(evidence + "\n")
            instrument("recover")
            require(server.retry_elapsed is not None and server.retry_elapsed >= 5, "Rate-limit wait not observed")
            print("429 retry after %.3f seconds" % server.retry_elapsed, flush=True)
            calls = server.calls
            instrument("reconcile")
            require(server.calls == calls, "Reconciliation tried to invoke the model")
        finally:
            server.release.set()
            server.shutdown()
            if process.poll() is None and matches():
                if mapped:
                    device("reverse", "--remove", mapping, check=False)
                device("emu", "kill", check=False)
            process.wait()


if __name__ == "__main__":
    main()
