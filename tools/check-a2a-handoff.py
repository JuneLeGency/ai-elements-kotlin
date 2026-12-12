"""Check A2A handoff between two test clients with the same local reference service.

Install :ai-elements-a2a:assembleDebugAndroidTest's test APK on both clients first.
Use --through-demo only on an isolated Android emulator with the Demo and its
instrumentation APK installed. It resets that test app's preferences and chat history.
Only this check's own reverse forwarding is removed. The clients' networks stay up.
"""
import argparse
import re
import subprocess
from contextlib import contextmanager

PORT = "tcp:18788"
RUNNER = "dev.ai.elements.a2a.test/androidx.test.runner.AndroidJUnitRunner"


def adb(device, *args):
    return subprocess.check_output(["adb", "-s", device, *args], text=True, timeout=60)


@contextmanager
def connected(device):
    adb(device, "reverse", "--no-rebind", PORT, "tcp:8788")
    try:
        yield
    finally:
        adb(device, "reverse", "--remove", PORT)


def phase(device, action, binding=None):
    args = ["shell", "am", "instrument", "-w", "-e", "phase", action]
    if binding:
        for key, value in binding.items():
            args.extend(["-e", key, value])
    runner = RUNNER
    if action == "answer-ui":
        runner = "dev.ai.elements.demo.test/androidx.test.runner.AndroidJUnitRunner"
        args.extend(["-e", "class", "dev.ai.elements.demo.TaskDeviceTest#attachFromAnotherClientRejectsWrongContextAndOpensOriginalTaskOnce"])
    output = adb(device, *args, runner)
    if "OK (1 test)" not in output or "FAILURES" in output:
        raise RuntimeError(f"{action} failed:\n{output}")
    print(action, "passed", flush=True)
    if action == "begin":
        receipt = dict(re.findall(r"INSTRUMENTATION_STATUS: (receipt|conversation)=([a-zA-Z0-9-]+)", output))
        if receipt.keys() != {"receipt", "conversation"}:
            raise RuntimeError("Missing task or context ID")
        return receipt


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sender", required=True)
    parser.add_argument("--receiver", required=True)
    parser.add_argument("--through-demo", action="store_true", help="Answer using the Demo on an isolated emulator")
    args = parser.parse_args()
    if args.through_demo and not args.receiver.startswith("emulator-"):
        parser.error("The Demo test resets the app. Choose an isolated emulator as receiver.")
    if args.sender == args.receiver:
        parser.error("Choose two distinct clients")
    with connected(args.sender):
        receipt = phase(args.sender, "begin")
        second = phase(args.sender, "begin")
    phase(args.sender, "offline", receipt)
    with connected(args.receiver):
        phase(args.receiver, "answer-ui" if args.through_demo else "answer", receipt)
        phase(args.receiver, "cancel", second)
    with connected(args.sender):
        phase(args.sender, "verify", receipt)
        phase(args.sender, "verifyCancel", second)


if __name__ == "__main__":
    main()
