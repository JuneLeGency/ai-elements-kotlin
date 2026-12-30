"""Exercise notification and chat recovery on an installed, disposable start* fixture."""
import argparse
from pathlib import Path
import re
import subprocess
import tempfile
import time


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--package", required=True)
    args = parser.parse_args()
    package = args.package
    if not re.fullmatch(r"dev\.ai\.elements\.demo\.recovery\.start[a-z0-9]{1,20}", package):
        parser.error("Expected a disposable start* recovery fixture")
    base = ["adb", "-s", args.serial]

    def shell(*cmd):
        return subprocess.check_output(base + ["shell", *cmd], text=True, timeout=15).strip()

    shell("run-as", package, "id")
    folder = Path(tempfile.mkdtemp(prefix="ae-approval-"))
    print("Evidence", folder, flush=True)
    previous = None
    for phase in ("prepare", "recover"):
        log = folder / f"{phase}.txt"
        command = base + ["shell", "am", "instrument", "-w", "-r", "-e", "class",
                          "dev.ai.elements.demo.ApprovalRestartTest", "-e", "approvalPhase", phase,
                          "-e", "awaitKill", "true", package + ".test/androidx.test.runner.AndroidJUnitRunner"]
        deadline = time.monotonic() + 100
        launched = False
        with log.open("wb") as output:
            process = subprocess.Popen(command, stdout=output, stderr=subprocess.STDOUT)
            try:
                while process.poll() is None:
                    if time.monotonic() > deadline:
                        raise TimeoutError(log)
                    text = log.read_text(errors="replace")
                    marker = re.search(r"^INSTRUMENTATION_STATUS: approvalReady=(\d+)$", text, re.M)
                    if marker and phase == "prepare" and previous is None:
                        previous = marker[1]
                        if shell("pidof", package) != previous:
                            raise RuntimeError("Fixture PID changed before interruption")
                        shell("am", "force-stop", package)
                    elif not launched and text.rstrip().endswith("INSTRUMENTATION_STATUS_CODE: 1"):
                        # Some MIUI versions delay ActivityScenario launches from the launcher.
                        if "com.miui.home/" in shell("dumpsys", "window", "|", "grep", "mCurrentFocus"):
                            shell("am", "start", "-W", "-a", "android.intent.action.MAIN",
                                  "-c", "android.intent.category.LAUNCHER",
                                  "-n", package + "/dev.ai.elements.demo.MainActivity")
                            launched = True
                    time.sleep(1)
            finally:
                if process.poll() is None:
                    process.terminate()
                process.wait(timeout=10)
        text = log.read_text()
        if phase == "prepare":
            if not previous or not re.search(r"Process (crashed|died)", text):
                raise RuntimeError(f"Missing intentional interruption proof in {log}")
            print("Interrupted at approval", previous, flush=True)
        else:
            proof = re.search(r"approvalRecovered=previous=(\d+) current=(\d+) attempts=2 denied=1", text)
            if not proof or proof[1] != previous or proof[2] == previous or "OK (1 test)" not in text:
                raise RuntimeError(f"Recovery failed or skipped, see {log}")
            print(proof[0])
        names = ["prepared"] if phase == "prepare" else ["interrupted", "fresh", "denied"]
        for name in names:
            path = f"approval-{name}.png"
            data = subprocess.check_output(base + ["exec-out", "run-as", package, "cat", "files/" + path], timeout=15)
            if not data.startswith(b"\x89PNG\r\n\x1a\n"):
                raise RuntimeError(f"Missing screenshot {path}")
            (folder / path).write_bytes(data)


if __name__ == "__main__":
    main()
