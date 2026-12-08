"""Provision the disposable admin browser-test account through the password CLI."""
import errno
import os
import pty
import select
import subprocess
import sys
import time

password = os.environ["MIA_E2E_ADMIN_PASSWORD"].encode()
master, terminal = pty.openpty()
process = subprocess.Popen(sys.argv[1:], stdin=terminal, stdout=terminal, stderr=terminal)
os.close(terminal)
deadline = time.monotonic() + 60


def read():
    remaining = deadline - time.monotonic()
    if remaining <= 0 or not select.select([master], [], [], remaining)[0]:
        raise TimeoutError("Timed out while provisioning the test administrator")
    try:
        return os.read(master, 8192)
    except OSError as failure:
        if failure.errno != errno.EIO:
            raise
        return b""


try:
    buffer = b""
    for prompt in (b"Admin password: ", b"Repeat password: "):
        while prompt not in buffer:
            chunk = read()
            if not chunk:
                raise RuntimeError("Admin command exited before its password prompt")
            buffer += chunk
        buffer = buffer.split(prompt, 1)[1]
        os.write(master, password + b"\n")
    while read():
        pass
    if process.wait(timeout=5):
        raise RuntimeError("Admin command failed to provision the browser-test account")
    print("Provisioned the disposable admin browser-test account")
finally:
    os.close(master)
    if process.poll() is None:
        process.terminate()
        process.wait(timeout=5)
