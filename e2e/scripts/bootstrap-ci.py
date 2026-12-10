"""Drive the existing interactive bootstrap using a PTY on a GitHub-hosted Linux runner.

The terminal stream is never printed or written to disk. No production bootstrap bypass,
password argument, database injection or removal of the exited bootstrap container.
"""
import errno
import os
import pty
import select
import subprocess
import sys
import time


def main():
    if os.environ.get("GITHUB_ACTIONS") != "true" or os.environ.get("RUNNER_ENVIRONMENT") != "github-hosted":
        raise RuntimeError("CI bootstrap is restricted to GitHub-hosted runners")
    password = os.environ.pop("MQ_E2E_ADMIN_PASSWORD")
    if not password or "\r" in password or "\n" in password:
        raise RuntimeError("Invalid synthetic credential")
    command = sys.argv[1:]
    if command[:2] != ["docker", "compose"]:
        raise RuntimeError("Unexpected bootstrap command")
    master, slave = pty.openpty()
    process = subprocess.Popen(command, stdin=slave, stdout=slave, stderr=slave, close_fds=True)
    os.close(slave)
    sent = False
    created = False
    tail = b""
    deadline = time.monotonic() + 180
    try:
        while time.monotonic() < deadline:
            if select.select([master], [], [], 0.25)[0]:
                try:
                    data = os.read(master, 8192)
                except OSError as exc:
                    if exc.errno != errno.EIO:
                        raise
                    break
                if not data:
                    break
                tail = (tail + data)[-16384:]
                if not sent and b"New administrator password (hidden):" in tail:
                    os.write(master, password.encode("utf-8") + b"\n")
                    sent = True
                if b"Administrator created." in tail:
                    created = True
            elif process.poll() is not None:
                break
        status = process.wait(timeout=max(1, deadline - time.monotonic()))
        if status != 0 or not sent or not created:
            raise RuntimeError("Interactive bootstrap did not report successful new account creation")
        print("PASS: private CI bootstrap completed")
    finally:
        os.close(master)
        if process.poll() is None:
            process.terminate()  # Stop only this failed CLI invocation, not any Docker resource.
            try:
                process.wait(timeout=5)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()


if __name__ == "__main__":
    try:
        main()
    except Exception:
        print("CI bootstrap failed (private terminal stream withheld).", file=sys.stderr)
        sys.exit(1)
