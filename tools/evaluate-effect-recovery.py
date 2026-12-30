"""Exercise an installed recovery.start* debug fixture. No installs, resets or real services."""
import argparse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import os
from pathlib import Path
import re
import secrets
import subprocess
import tempfile
import threading


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


class Receiver(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def record(self):
        run = self.server
        match = re.fullmatch(f"/{run.session}/([a-f0-9-]{{36}})", self.path)
        if not match:
            self.send_error(404)
            return
        key = match[1]
        with run.lock:
            with run.log.open("a") as out:
                out.write(f"{run.phase} {self.command} {key}\n")
                out.flush()
                os.fsync(out.fileno())
            if self.command == "POST" and not run.committed.is_set():
                run.key = key
                run.committed.set()
                # No status line or response bytes until the sender is dead.
                run.mark()
                run.stopped.wait(35)
                return
        self.send_response(204 if key == run.key else 404)
        self.end_headers()

    do_GET = do_POST = record


def exercise(adb, package, case, directory):
    with ThreadingHTTPServer(("127.0.0.1", 0), Receiver) as server:
        server.session = secrets.token_hex(12)
        server.log = directory / f"{case}.log"
        server.lock = threading.Lock()
        server.committed = threading.Event()
        server.stopped = threading.Event()
        server.key = None
        port = server.server_port
        mapping = f"tcp:{port}"
        runner = f"{package}.test/androidx.test.runner.AndroidJUnitRunner"
        folder = f"files/effect-{server.session}"

        def mark():
            adb("shell", "run-as", package, "touch", f"{folder}/committed")

        server.mark = mark
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        adb("reverse", "--no-rebind", mapping, mapping)
        thread.start()
        pids = set()
        try:
            for phase in ("send", "resume", "verify"):
                server.phase = phase
                cmd = ["shell", "am", "instrument", "-w", "-r",
                       "-e", "class", "dev.ai.elements.demo.EffectRecoveryTest",
                       "-e", "scenario", case, "-e", "session", server.session,
                       "-e", "port", str(port), "-e", "effectPhase", phase, runner]
                result = adb(*cmd)
                (directory / f"{case}-{phase}.txt").write_text(result)
                if phase == "send":
                    server.stopped.set()
                    require(server.committed.is_set(), f"{case}: receiver never committed")
                pid = adb("shell", "run-as", package, "cat", f"{folder}/pid").strip()
                require(pid.isdigit() and pid not in pids, f"{case} {phase}: expected a new process")
                pids.add(pid)
                killed = phase == "send" or (case == "late" and phase == "resume")
                if killed:
                    marker = "committed" if phase == "send" else "proof"
                    require("Process crashed" in result or "Process died" in result, f"{case}: unexpected exit")
                    adb("shell", "run-as", package, "test", "-f", f"{folder}/{marker}")
                else:
                    require("OK (1 test)" in result and "INSTRUMENTATION_STATUS_CODE: 0" in result,
                            f"{case} {phase}: failed or skipped")
                expected = [f"send POST {server.key}"]
                if phase != "send" and case != "revoked":
                    expected.append(f"resume GET {server.key}")
                require(server.log.read_text().splitlines() == expected, f"{case} {phase}: unexpected requests")
                print(case, phase, f"pid={pid}", "interrupted" if killed else "passed", "POST=1", f"GET={len(expected)-1}", flush=True)
        finally:
            server.stopped.set()
            server.shutdown()
            owned = any(row.split()[-2:] == [mapping, mapping] for row in adb("reverse", "--list").splitlines())
            if owned:
                adb("reverse", "--remove", mapping)
            require(owned, "Receiver mapping changed unexpectedly")


def main():
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument("--serial", required=True)
    args.add_argument("--package", required=True)
    options = args.parse_args()
    package = options.package
    require(re.fullmatch(r"dev\.ai\.elements\.demo\.recovery\.start[a-z0-9]{1,20}", package), "Not an isolated fixture")

    def adb(*cmd):
        return subprocess.run(["adb", "-s", options.serial, *cmd], text=True, timeout=60,
                              check=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT).stdout

    adb("shell", "run-as", package, "id")
    directory = Path(tempfile.mkdtemp(prefix="ae-effect-"))
    print("Evidence", directory, flush=True)
    for case in ("normal", "revoked", "late"):
        exercise(adb, package, case, directory)


if __name__ == "__main__":
    main()
