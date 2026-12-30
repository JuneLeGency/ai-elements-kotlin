"""UI-only journey invoked after evaluate-task-read verifies both isolated APKs."""
import http.client
import http.server
import json
import os
import subprocess
import select
import socket
import threading
import time


def run_chat(args, device, app, test):
    out = args.chat_ui
    out.mkdir(parents=True, exist_ok=False)
    calls = []

    class Relay(http.server.BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_CONNECT(self):
            if not args.source_relay or self.path != "raw.githubusercontent.com:443":
                return self.send_error(403)
            with lock:
                if len(tunnels) >= (2 if args.scoped or args.grouped or args.direct else 1):
                    return self.send_error(403)
                tunnels.append(self.path)
            with socket.create_connection(("raw.githubusercontent.com", 443), timeout=8) as remote:
                self.send_response(200, "Connection Established")
                self.end_headers()
                links = {remote: self.connection, self.connection: remote}
                while True:
                    ready, _, _ = select.select(list(links), [], [], 18)
                    if not ready:
                        return
                    for source in ready:
                        packet = source.recv(65536)
                        if not packet:
                            return
                        links[source].sendall(packet)

        def do_POST(self):
            size = int(self.headers.get("Content-Length", 0))
            if self.path != "/v1/chat/completions" or not 0 < size < 200000 or len(calls) >= 20:
                return self.send_error(403)
            raw = self.rfile.read(size)
            body = json.loads(raw)
            if body.get("model") != args.model:
                return self.send_error(403)
            content = str(body["messages"])
            stage = ("verify" if "INDEPENDENT_CHECK" in content else "review" if "FINAL_REVIEW" in content
                     else "investigate" if "read_task_result" in str(body.get("tools", [])) else "source")
            if args.truncate or args.disconnect:
                stage = "interrupted" if args.disconnect else "limited"
                body["max_tokens"] = 80 if args.disconnect else 16
                body["chat_template_kwargs"] = {"enable_thinking": False}
                raw = json.dumps(body).encode()
            if args.handoff:
                stage = "parent" if "delegate_task" in str(body.get("tools", [])) else "worker"
            with lock:
                if args.overview and "worker" in calls and stage == "worker" and "你可以做什么啊" in content:
                    stage = "classic" if "calculate" in str(body.get("tools", [])) else "plain"
                    if stage == "plain" and body.get("tools"):
                        return self.send_error(400)
                calls.append(stage)
                (out / "requests.json").write_text(json.dumps(calls))
            if stage == "worker":
                # Delay only the test worker. Both parent and worker responses come from the real model.
                deadline = time.monotonic() + 40
                while time.monotonic() < deadline:
                    if subprocess.run(adb + ["shell", "run-as", app, "test", "-s", "files/loop-handoff.png"],
                                      capture_output=True, timeout=5).returncode == 0:
                        break
                    time.sleep(.25)
                else:
                    return self.send_error(504)
            upstream = http.client.HTTPConnection("127.0.0.1", args.port, timeout=90)
            try:
                upstream.request("POST", self.path, raw, {"Content-Type": "application/json"})
                response = upstream.getresponse()
                self.send_response(response.status)
                self.send_header("Content-Type", response.getheader("Content-Type"))
                self.end_headers()
                visible = 0
                for line in response:
                    if args.disconnect and line.startswith(b"data:"):
                        data = line[5:].strip()
                        if data == b"[DONE]":
                            break
                        choices = json.loads(data).get("choices", [])
                        if any(c.get("finish_reason") for c in choices):
                            break
                        if any(c.get("delta", {}).get("content") for c in choices):
                            visible += 1
                    self.wfile.write(line)
                    if args.disconnect and visible >= 10 and not line.strip():
                        break
            finally:
                upstream.close()

    adb = [os.environ.get("SHARED_ADB", "adb"), "-s", args.serial]
    lock = threading.Lock()
    tunnels = []
    with http.server.ThreadingHTTPServer(("127.0.0.1", 0), Relay) as server:
        port = str(server.server_port)
        remote = "tcp:" + port
        device("reverse", "--no-rebind", remote, remote)
        try:
            threading.Thread(target=server.serve_forever, daemon=True).start()
            cmd = adb + ["shell", "am", "instrument", "-w", "-r", "-e", "chatPort", port,
                         "-e", "disconnect", "yes" if args.disconnect else "no",
                         "-e", "truncate", "yes" if args.truncate else "no",
                         "-e", "explicit", "yes" if args.explicit else "no",
                         "-e", "centerOnly", "yes" if args.task_center_only else "no",
                         "-e", "overview", "yes" if args.overview else "no",
                         "-e", "handoff", "yes" if args.handoff else "no",
                         "-e", "direct", "yes" if args.direct else "no",
                         "-e", "grouped", "yes" if args.grouped else "no",
                         "-e", "automatic", "yes" if args.automatic else "no",
                         "-e", "scoped", "yes" if args.scoped else "no",
                         "-e", "tomorrow", "yes" if args.tomorrow else "no",
                         "-e", "sourceRelay", "yes" if args.source_relay else "no",
                         "-e", "modelLabel", args.model_label or args.model,
                         "-e", "modelId", args.model, "-e", "class", "dev.ai.elements.demo.LiveChatLoopTest",
                         test + "/androidx.test.runner.AndroidJUnitRunner"]
            with (out / "device.log").open("w") as log, subprocess.Popen(cmd, stdout=log, stderr=log) as proc:
                try:
                    proc.wait(timeout=360)
                except subprocess.TimeoutExpired:
                    device("shell", "am", "force-stop", app)
                    raise
            for name in ("home", "cut-detail", "cut-chat", "cut-task", "hello", "handoff", "delivery", "classic", "plain", "group", "approval", "sources", "goal", "waiting", "result", "audit", "proposal", "overview", "question", "answered", "settings", "dark-settings", "providers", "failure"):
                image = subprocess.run(adb + ["exec-out", "run-as", app, "cat", "files/loop-" + name + ".png"],
                                       capture_output=True, timeout=15).stdout
                if image.startswith(b"\x89PNG"):
                    (out / (name + ".png")).write_bytes(image)
            # A rejected draft can use the second round before reaching verification.
            review_path = [stage for stage in calls if stage in ("review", "verify")]
            passed = ("OK (1 test)" in (out / "device.log").read_text() and
                      (calls == ["interrupted", "interrupted"] if args.disconnect else
                       calls == ["limited", "limited"] if args.truncate else
                       (calls.count("parent") == 1 if args.explicit else calls.count("parent") >= 3)
                       and "worker" in calls if args.handoff else
                       calls.count("source") >= 4 if args.grouped or args.direct else
                       review_path in (["review", "verify"], ["review", "review", "verify"],
                                       ["review", "verify", "review", "verify"])))
            if args.overview:
                passed = passed and calls[-2:] == ["classic", "plain"]
            print(json.dumps(dict(model=args.model_label or args.model, stages=calls, tlsRelay=bool(tunnels), scoped=args.scoped, automatic=args.automatic, grouped=args.grouped, direct=args.direct, disconnect=args.disconnect, truncate=args.truncate, handoff=args.handoff, taskCenterOnly=args.task_center_only, explicit=args.explicit, tomorrow=args.tomorrow, passed=passed)))
            if not passed:
                raise RuntimeError("Chat journey failed. Check the isolated test report.")
        finally:
            device("reverse", "--remove", remote)
            server.shutdown()
