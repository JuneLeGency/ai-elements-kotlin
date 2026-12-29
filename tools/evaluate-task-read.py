"""One synthetic worker report and two live parent requests on an isolated, preinstalled APK."""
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

ROOT = Path(__file__).resolve().parents[1]


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", required=True)
    parser.add_argument("--model", required=True)
    parser.add_argument("--port", required=True, type=int, help="Keyless loopback OpenAI-compatible service")
    args = parser.parse_args()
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
    code = "BC-" + secrets.token_hex(4).upper()
    report = "北辰项目验收记录，最终签收编号见末尾。" + "".join(
        f"第{i}项，包装完好，数量符合要求，明细已入库。" for i in range(80)) + "最终签收编号：" + code
    stages = []

    class Relay(http.server.BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_POST(self):
            size = int(self.headers.get("Content-Length", "0"))
            if self.path != "/v1/chat/completions" or not 0 < size < 100000 or len(stages) >= 3:
                return self.send_error(403)
            raw = self.rfile.read(size)
            body = json.loads(raw)
            messages = body["messages"]
            if body["model"] != args.model or "北辰项目" not in str(messages):
                return self.send_error(403)
            if not stages:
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
            if len(stages) == 1:
                require(code not in str(body) and "resultTruncated" in str(messages), "Invalid excerpt")
                stages.append("excerpt")
            else:
                require(messages[-1]["role"] == "tool" and code in messages[-1]["content"], "No evidence")
                require(messages[-2]["tool_calls"][0]["function"]["name"] == "read_task_result", "Unexpected tool")
                stages.append("lookup")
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
            output = device("shell", "am", "instrument", "-w", "-r", "-e", "readPort", port,
                            "-e", "expectedCode", code, "-e", "modelId", args.model,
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
