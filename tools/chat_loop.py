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
            calls.append(stage)
            (out / "requests.json").write_text(json.dumps(calls))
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
                         "-e", "direct", "yes" if args.direct else "no",
                         "-e", "grouped", "yes" if args.grouped else "no",
                         "-e", "automatic", "yes" if args.automatic else "no",
                         "-e", "scoped", "yes" if args.scoped else "no",
                         "-e", "tomorrow", "yes" if args.tomorrow else "no",
                         "-e", "sourceRelay", "yes" if args.source_relay else "no",
                         "-e", "modelId", args.model, "-e", "class", "dev.ai.elements.demo.LiveChatLoopTest",
                         test + "/androidx.test.runner.AndroidJUnitRunner"]
            with (out / "device.log").open("w") as log, subprocess.Popen(cmd, stdout=log, stderr=log) as proc:
                try:
                    proc.wait(timeout=360)
                except subprocess.TimeoutExpired:
                    device("shell", "am", "force-stop", app)
                    raise
            for name in ("home", "group", "approval", "sources", "goal", "waiting", "result", "audit", "proposal", "overview", "question", "answered", "settings", "dark-settings", "providers", "failure"):
                image = subprocess.run(adb + ["exec-out", "run-as", app, "cat", "files/loop-" + name + ".png"],
                                       capture_output=True, timeout=15).stdout
                if image.startswith(b"\x89PNG"):
                    (out / (name + ".png")).write_bytes(image)
            # A rejected draft can use the second round before reaching verification.
            review_path = [stage for stage in calls if stage in ("review", "verify")]
            passed = ("OK (1 test)" in (out / "device.log").read_text() and
                      (calls.count("source") >= 4 if args.grouped or args.direct else
                       review_path in (["review", "verify"], ["review", "review", "verify"],
                                       ["review", "verify", "review", "verify"])))
            print(json.dumps(dict(model=args.model, stages=calls, tlsRelay=bool(tunnels), scoped=args.scoped, automatic=args.automatic, grouped=args.grouped, direct=args.direct, tomorrow=args.tomorrow, passed=passed)))
            if not passed:
                raise RuntimeError("Chat journey failed. Check the isolated test report.")
        finally:
            device("reverse", "--remove", remote)
            server.shutdown()
