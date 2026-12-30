"""Reproduce an early file request and provisional prose on a dedicated Android recovery fixture."""
import argparse
import http.server
import json
from pathlib import Path
import re
import secrets
import subprocess
import sys
import threading


class Replay(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        size = int(self.headers.get("Content-Length", 0))
        if self.path != "/v1/chat/completions" or not 0 < size < 100000:
            return self.send_error(400)
        body = json.loads(self.rfile.read(size))
        if body.get("model") != self.server.model:
            return self.send_error(403)
        messages = body["messages"]
        tool_results = [m["content"] for m in messages if m["role"] == "tool"]
        step = len(tool_results)
        if step != self.server.expected or step > 6:
            return self.send_error(409)
        self.server.expected += 1
        chunks = [{"role": "assistant"}]
        if step < 6:
            if step in (2, 5):
                file = re.search(r"agreement-[a-f0-9]{24}\.txt", str(messages))
                if not file:
                    return self.send_error(400)
                chunks.append({"content": "Provisional analysis must stay out of the final report."})
                name, args = "read_file", {"path": file[0]}
            else:
                if step == 3 and not tool_results[-1].startswith("Evidence check required."):
                    return self.send_error(409)
                name, args = "read_task_result", {"source": 2 if step == 1 else 1}
            chunks.append({"tool_calls": [dict(index=0, id=f"call{step}", type="function",
                                               function=dict(name=name, arguments=json.dumps(args)))]})
            finish = "tool_calls"
        else:
            value = re.search("签章金额为([0-9]+)元", tool_results[-1])
            if not value:
                return self.send_error(409)
            chunks.append({"content": value[1]})
            finish = "stop"
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.end_headers()
        for i, delta in enumerate(chunks + [{}]):
            chunk = dict(id=f"chatcmpl-{step}", object="chat.completion.chunk", model=self.server.model, created=1,
                         choices=[dict(index=0, delta=delta, finish_reason=finish if i == len(chunks) else None)])
            self.wfile.write(("data: " + json.dumps(chunk) + "\n\n").encode())
        self.wfile.write(b"data: [DONE]\n\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    args = parser.parse_args()
    with http.server.HTTPServer(("127.0.0.1", 0), Replay) as server:
        server.model = "fixture-" + secrets.token_hex(12)
        server.expected = 0
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            cmd = [sys.executable, str(Path(__file__).with_name("evaluate-task-read.py")),
                   "--serial", args.serial, "--model", server.model, "--port", str(server.server_port),
                   "--background", "file", "--uneven-reports"]
            run = subprocess.run(cmd, stdout=subprocess.PIPE, text=True, timeout=210)
            print(run.stdout.strip())
            run.check_returncode()
            result = json.loads(run.stdout)
            if not result["passed"] or result["deferredReads"] != ["1"] or server.expected != 7:
                raise RuntimeError("Expected one deferred read followed by one approved file lookup")
        finally:
            server.shutdown()


if __name__ == "__main__":
    main()
