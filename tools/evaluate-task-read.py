"""Synthetic worker reports and live lookups on an isolated APK. --conflict stops the fixture mid-join."""
import argparse
import hashlib
import http.client
import http.server
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import threading
import time
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", required=True)
    parser.add_argument("--uneven-reports", action="store_true", help="Use three pages and one page from a shared budget")
    parser.add_argument("--long-reports", action="store_true", help="Require two pages per background source")
    parser.add_argument("--model", required=True)
    parser.add_argument("--model-label", help="Actual upstream model for chat screenshots when a relay uses an alias")
    parser.add_argument("--port", required=True, type=int, help="Keyless loopback OpenAI-compatible service")
    parser.add_argument("--conflict", action="store_true", help="Stop the fixture mid-synthesis, resume and compare two reports")
    parser.add_argument("--unattended", choices=("ask", "resolve"), help="Kill the isolated process and wait for OS recovery")
    parser.add_argument("--background", choices=("ask", "resolve", "file"), help="Simulate next-day investigation without another prompt")
    parser.add_argument("--chat-ui", type=Path, help="Drive the real chat on a disposable fixture and save evidence here")
    parser.add_argument("--source-relay", action="store_true", help="Allow one TLS tunnel to raw.githubusercontent.com for this test process")
    parser.add_argument("--tomorrow", action="store_true", help="Advance only the chat fixture clock across midnight")
    parser.add_argument("--disconnect", action="store_true", help="Stop the test relay before a terminal frame in both modes")
    parser.add_argument("--truncate", action="store_true", help="Exercise explicit output-limit stops in task and classic mode")
    parser.add_argument("--explicit", action="store_true", help="With --handoff, test an explicit background command")
    parser.add_argument("--task-center-only", action="store_true", help="Check a user handoff without chat result delivery")
    parser.add_argument("--overview", action="store_true", help="After handoff, compare classic chat with and without tools")
    parser.add_argument("--handoff", action="store_true", help="Check direct chat and accepted work before releasing the worker")
    parser.add_argument("--direct", action="store_true", help="Read a preauthorized page and confirm a sibling in direct chat")
    parser.add_argument("--grouped", action="store_true", help="Confirm two pending reads together in chat")
    parser.add_argument("--automatic", action="store_true", help="Preauthorize the two exact public pages for --scoped")
    parser.add_argument("--scoped", action="store_true", help="Approve two public reads once on the same host")
    args = parser.parse_args()
    if args.truncate and args.disconnect:
        parser.error("Choose one failure mode")
    if (args.truncate or args.disconnect) and (not args.chat_ui or args.direct or args.handoff or args.grouped or args.scoped or args.tomorrow or args.source_relay):
        parser.error("--truncate or --disconnect requires a standalone --chat-ui journey")
    if args.task_center_only and (not args.handoff or args.overview):
        parser.error("--task-center-only requires --handoff without --overview")
    if args.overview and not args.handoff:
        parser.error("--overview requires --handoff")
    if args.explicit and not args.handoff:
        parser.error("--explicit requires --handoff")
    if args.handoff and (args.direct or args.grouped or args.scoped or args.tomorrow or args.source_relay or not args.chat_ui):
        parser.error("--handoff needs a separate --chat-ui run")
    if args.direct and (args.grouped or args.scoped or args.tomorrow or not args.chat_ui):
        parser.error("--direct requires --chat-ui without background options")
    if args.grouped and (args.scoped or args.tomorrow or not args.chat_ui):
        parser.error("--grouped requires --chat-ui without --scoped or --tomorrow")
    if args.automatic and not args.scoped:
        parser.error("--automatic requires --scoped")
    if (args.scoped or args.tomorrow or args.source_relay) and not args.chat_ui:
        parser.error("--scoped, --tomorrow and --source-relay require --chat-ui")
    if args.model_label and (not args.chat_ui or not re.fullmatch(r"[a-zA-Z0-9._/-]{1,128}", args.model_label)):
        parser.error("--model-label needs --chat-ui and a public model ID")
    if args.chat_ui and (args.unattended or args.background or args.conflict):
        parser.error("--chat-ui runs a separate journey")
    if args.background and (args.unattended or args.conflict):
        parser.error("--background is a separate scenario")
    if args.uneven_reports:
        args.long_reports = True
    if args.long_reports and not args.background:
        parser.error("--long-reports requires --background")
    decision = args.background or args.unattended
    args.conflict = args.conflict or bool(decision)
    require(re.fullmatch(r"[a-zA-Z0-9._/-]{1,128}", args.model) and 1024 <= args.port <= 65535, "Invalid endpoint")

    def device(*command, timeout=30):
        return subprocess.run([os.environ.get("SHARED_ADB", "adb"), "-s", args.serial, *command],
                              check=True, text=True, capture_output=True, timeout=timeout).stdout.strip()

    def fixture(folder):
        base = ROOT / "demo/build/outputs/apk" / folder
        meta = json.loads((base / "output-metadata.json").read_text())
        pkg = meta["applicationId"]
        require(re.fullmatch(r"dev\.ai\.elements\.demo\.recovery\.start[a-z0-9]+(?:\.test)?", pkg), "Wrong fixture")
        apk = base / meta["elements"][0]["outputFile"]
        path = device("shell", "pm", "path", pkg).removeprefix("package:")
        require(device("shell", "sha256sum", path).split()[0] == hashlib.sha256(apk.read_bytes()).hexdigest(),
                "Installed APK differs")
        return pkg

    app = fixture("debug")
    test = fixture("androidTest/debug")
    require(test == app + ".test", "Mismatched test package")
    if args.chat_ui:
        from chat_loop import run_chat
        return run_chat(args, device, app, test)
    session = secrets.token_hex(12)
    count = 2 if args.conflict else 1
    codes = ["BC-" + secrets.token_hex(4).upper() for _ in range(count)]
    amounts = [str(1000 + i * 4000 + secrets.randbelow(4000)) for i in range(count)]
    items = (540, 80) if args.uneven_reports else (320, 320) if args.long_reports else (80, 80)
    reports = [
        "北辰项目" + "甲乙"[i] + "方验收记录。登记金额为" + amounts[i] + "元，最终签收编号见末尾。" +
        "".join(f"第{item}项，包装完好，数量符合要求，明细已入库。" for item in range(items[i])) +
        "最终签收编号：" + codes[i] for i in range(count)
    ]
    stopped = threading.Event()
    original_pid = []
    joint = str(50000 + secrets.randbelow(40000))
    if decision:
        conclusion = ("双方已签章的联合复核结论：最终金额为" + joint + "元。"
                      if decision == "resolve" else "联合复核尚未签章，无共同确认结论。")
        reports = [report + "。" + conclusion for report in reports]
    if args.long_reports:
        expected_pages = [[1, 2, 3], [1]] if args.uneven_reports else [[1, 2], [1, 2]]
        require(all((len(pages) - 1) * 6000 < row.index(code) < len(row) <= len(pages) * 6000
                    for row, code, pages in zip(reports, codes, expected_pages)),
                "Invalid page boundary fixture")
    stages = []
    woke = threading.Event()
    timing = {}

    class Relay(http.server.BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_POST(self):
            size = int(self.headers.get("Content-Length", "0"))
            if self.path != "/v1/chat/completions" or not 0 < size < 100000 or len(stages) >= (9 if args.conflict else 3):
                return self.send_error(403)
            raw = self.rfile.read(size)
            body = json.loads(raw)
            messages = body["messages"]
            if body["model"] != args.model or "北辰项目" not in str(messages):
                return self.send_error(403)
            if len(stages) < count:
                report = reports[len(stages)]
                if args.conflict:
                    require("甲乙"[len(stages)] + "方" in messages[-1]["content"], "Wrong worker")
                if "READER-FIXTURE" not in messages[-1]["content"]:
                    return self.send_error(403)
                stages.append("fixture")
                self.send_response(200)
                self.send_header("Content-Type", "text/event-stream")
                self.end_headers()
                for delta, finish in [({"role": "assistant", "content": report}, None), ({}, "stop")]:
                    chunk = dict(id="chatcmpl-fixture", object="chat.completion.chunk", created=1, model=args.model,
                                 choices=[dict(index=0, delta=delta, finish_reason=finish)])
                    self.wfile.write(("data: " + json.dumps(chunk) + "\n\n").encode())
                self.wfile.write(b"data: [DONE]\n\n")
                return
            if args.conflict and not args.background and len(stages) in (2, 3):
                require(all(a in str(messages) for a in amounts) and "resultCoverage" in str(messages)
                        and not any(c in str(messages) for c in codes), "Missing or overexposed summary")
                if len(stages) == 2:
                    pid = device("shell", "pidof", app)
                    require(pid.isdigit(), "Expected a single test process")
                    original_pid.append(pid)
                    stages.append("interrupt")
                    if args.unattended:
                        timing["start"] = time.monotonic()
                        # Same UID only. A package force-stop would also suppress its scheduled jobs.
                        device("shell", "run-as", app, "touch", "files/interrupt-" + session)
                    else:
                        device("shell", "am", "force-stop", app)
                    stopped.set()
                    if args.unattended:
                        for _ in range(40):
                            if subprocess.run([os.environ.get("SHARED_ADB", "adb"), "-s", args.serial,
                                               "shell", "pidof", app], capture_output=True, text=True,
                                              timeout=5).stdout.strip() != pid:
                                break
                            time.sleep(.1)
                    return
                if args.unattended:
                    current = device("shell", "pidof", app)
                    require(current.isdigit() and current != original_pid[0], "No cold start")
                    timing["delay"] = round(time.monotonic() - timing["start"], 2)
                    woke.set()
                stages.append("resume")
            elif "excerpt" not in stages:
                require(not any(c in str(body) for c in codes) and joint not in str(body) and (
                    "Lookup required" if args.background else "resultTruncated") in str(messages), "Invalid excerpt")
                stages.append("excerpt")
            else:
                tools = {m["tool_call_id"]: m["content"] for m in messages if m["role"] == "tool"}
                calls = [c for m in messages for c in m.get("tool_calls", [])]
                if args.long_reports:
                    # Rebuild both reports from what the model actually received. Do not count a
                    # receipt, repeated first page, wrong source or request count as evidence.
                    pages = [[], []]
                    identities = {}
                    for call in calls:
                        function = call["function"]
                        output = tools[call["id"]]
                        if function["name"] != "read_task_result":
                            if not output.startswith("Evidence check required. No question was shown."):
                                require(pages == expected_pages, "Action before all pages")
                            continue
                        source = json.loads(function["arguments"])["source"]
                        require(type(source) is int and source in (1, 2), "Invalid source")
                        index = source - 1
                        page = json.loads(output)
                        identity = (page["taskId"], page["runId"])
                        require(identities.setdefault(source, identity) == identity and
                                len(set(identities.values())) == len(identities), "Wrong source identity")
                        number = len(pages[index]) + 1
                        total = len(expected_pages[index])
                        require(number <= total and page.get("page", 1 if total == 1 else None) == number and
                                page.get("hasNextPage", False) == page["resultTruncated"] == (number < total) and
                                page["result"] == reports[index][(number - 1) * 6000:number * 6000],
                                "Incomplete or duplicate result page")
                        pages[index].append(number)
                    if pages != expected_pages:
                        stages.append("partial_" + str(sum(map(len, pages))))
                        self.forward(raw)
                        return
                    calls = [c for c in calls if not (
                        c["function"]["name"] == "read_task_result" and json.loads(tools[c["id"]])["resultTruncated"] or
                        c["function"]["name"] in ("ask_user_question", "read_file") and
                        tools[c["id"]].startswith("Evidence check required. No question was shown."))]
                if (decision and calls and calls[0]["function"]["name"] == "ask_user_question"
                        and tools[calls[0]["id"]].startswith("Evidence check required. No question was shown.")):
                    calls = calls[1:]
                    if not calls:
                        require(stages[-1] == "excerpt", "Duplicate preflight")
                        stages.append("preflight")
                        self.forward(raw)
                        return
                names = [c["function"]["name"] for c in calls]
                reads = [tools[c["id"]] for c in calls if c["function"]["name"] == "read_task_result"]
                seen = sum(c in str(reads) for c in codes)
                if not 0 < seen <= count or seen != len(reads):
                    safe_names = [n if n in ("read_task_result", "ask_user_question", "propose_task_update",
                                              "delegate_task") else "other" for n in names]
                    stages.append("unexpected:" + ",".join(safe_names))
                    return self.send_error(400, "Missing or repeated evidence")
                if decision == "file" and names == ["read_task_result"] * 2 + ["read_file"]:
                    require(stages[-1] == "lookup2" and joint in tools[calls[-1]["id"]], "Missing approved file")
                    stages.append("approved_file")
                elif decision == "ask" and names == ["read_task_result"] * 2 + ["ask_user_question"]:
                    require(stages[-1] == "lookup2" and amounts[1] in tools[calls[-1]["id"]], "Premature or missing clarification")
                    stages.append("clarified")
                else:
                    require(names == ["read_task_result"] * seen, "Unexpected tool")
                    stages.append("lookup" + str(seen) if args.conflict else "lookup")
            self.forward(raw)

        def forward(self, raw):
            upstream = http.client.HTTPConnection("127.0.0.1", args.port, timeout=90)
            try:
                upstream.request("POST", self.path, raw, {"Content-Type": "application/json"})
                response = upstream.getresponse()
                self.send_response(response.status)
                self.send_header("Content-Type", response.getheader("Content-Type"))
                self.end_headers()
                for line in response:
                    self.wfile.write(line)
            finally:
                upstream.close()

    with http.server.HTTPServer(("127.0.0.1", 0), Relay) as server:
        port = str(server.server_port)
        remote = "tcp:" + port
        device("reverse", "--no-rebind", remote, remote)
        try:
            threading.Thread(target=server.serve_forever, daemon=True).start()
            if args.conflict:
                target = "LiveBackgroundInvestigationTest" if args.background else "LiveConflictTest"

                def phase(name):
                    return device("shell", "am", "instrument", "-w", "-r", "-e", "readPort", port,
                                  "-e", "decision", decision or "manual", "-e", "joint", joint,
                                  "-e", "uneven", "yes" if args.uneven_reports else "no",
                                  "-e", "longReports", "yes" if args.long_reports else "no",
                                  "-e", "conflictPhase", name, "-e", "session", session,
                                  "-e", "oldPid", original_pid[0] if original_pid else "0",
                                  "-e", "modelId", args.model, "-e", "amounts", ",".join(amounts),
                                  "-e", "codes", ",".join(codes), "-e", "class", "dev.ai.elements.demo." + target,
                                  test + "/androidx.test.runner.AndroidJUnitRunner", timeout=165)
                if args.background:
                    output = phase("background")
                else:
                    phase("seed")
                    require(stopped.wait(5), "Did not interrupt synthesis")
                    if args.unattended:
                        require(woke.wait(100), "No autonomous synthesis request within 100 seconds")
                        # Do not launch instrumentation until durable delivery in the new process.
                        for _ in range(90):
                            data = device("shell", "run-as", app, "cat", "shared_prefs/personal-automation.xml")
                            receipts = json.loads(ET.fromstring(data).findtext("./string[@name='reports']", "[]"))
                            if any(r["conversationId"] == session and r["status"] == "COMPLETED" and
                                   r["goal"].startswith("核对北辰项目") for r in receipts):
                                break
                            time.sleep(1)
                        else:
                            raise RuntimeError("No durable unattended report")
                    output = phase("resume")
                verified = "INSTRUMENTATION_STATUS: conflictRead=verified=true" in output
                exact = "INSTRUMENTATION_STATUS: conflictRead=verified=true exact=true" in output
                extra = {"ask": ["clarified"], "file": ["approved_file"]}.get(decision, [])
                path = [stage for stage in stages if stage != "preflight"
                        and not stage.startswith("partial_")]
                prefix = ["fixture", "fixture"] + ([] if args.background else ["interrupt", "resume"])
                passed = verified and exact and "OK (1 test)" in output and path in (
                    prefix + ["excerpt", "lookup2"] + extra,
                    prefix + ["excerpt", "lookup1", "lookup2"] + extra)
                print(json.dumps(dict(model=args.model, stages=stages, liveRequests=len(stages) - (2 if args.background else 3),
                                      decision=decision, background=bool(args.background), longReports=args.long_reports, uneven=args.uneven_reports, wakeSeconds=timing.get("delay"),
                                      deferredReads=re.findall(r"deferredReads=(\d+)", output),
                                      verified=verified, exact=exact, passed=passed,
                                      failures=re.findall(target + r".kt:[0-9]+", output)[:2])))
                require(passed, "Conflict recovery failed")
                return
            output = device("shell", "am", "instrument", "-w", "-r", "-e", "readPort", port,
                            "-e", "expectedCode", codes[0], "-e", "modelId", args.model,
                            "-e", "class", "dev.ai.elements.demo.LiveTaskReadTest",
                            test + "/androidx.test.runner.AndroidJUnitRunner", timeout=160)
            lookup = "INSTRUMENTATION_STATUS: taskRead=lookup=true" in output and stages == ["fixture", "excerpt", "lookup"]
            exact = "INSTRUMENTATION_STATUS: taskRead=lookup=true exact=true" in output
            passed = lookup and exact and "OK (1 test)" in output
            print(json.dumps(dict(model=args.model, stages=stages, liveRequests=len(stages[1:]),
                                  lookup=lookup, exact=exact, passed=passed)))
            require(passed, "Read evaluation failed")
        finally:
            device("reverse", "--remove", remote)
            server.shutdown()


if __name__ == "__main__":
    main()
