"""Write validated backup deployment settings without echoing credentials."""
import hashlib
import hmac
import json
import os
import re
import sys


def main():
    try:
        values = json.loads(os.environ["BACKUP_SETUP"])
        patterns = {
            "key": r"[A-Za-z0-9_-]{43}\.[A-Za-z0-9_-]{64}\.[A-Za-z0-9_-]{59}",
            "mail_token": r"re_[A-Za-z0-9_-]{12,128}",
            "mail_from": r"[A-Za-z0-9_.+%-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}",
            "mail_to": r"[A-Za-z0-9_.+%-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}",
        }
        for field, pattern in patterns.items():
            if not isinstance(values.get(field), str) or not re.fullmatch(pattern, values[field]):
                sys.exit(f"Check {field} in BACKUP_SETUP.")
    except (AttributeError, KeyError, ValueError):
        sys.exit("BACKUP_SETUP must be a JSON object.")
    restore = os.environ.get("BACKUP_RESTORE_MODE", "false")
    if restore not in ("true", "false"):
        sys.exit("Invalid backup recovery mode.")
    max_bytes = values.get("mail_max_bytes", 15 * 1024 * 1024)
    if type(max_bytes) is not int or not 1 <= max_bytes <= 24 * 1024 * 1024:
        sys.exit("mail_max_bytes must be a positive integer up to 24 MiB.")
    for field in patterns:
        print(f"MIA_BACKUP_{field.upper()}={values[field]}")
    print(f"MIA_RESTORE_MODE={restore}")
    print(f"MIA_BACKUP_MAIL_MAX_BYTES={max_bytes}")
    print("MIA_RESTORE_PASSWORD=" + hmac.new(values["key"].encode(), b"mia-restore-db", hashlib.sha256).hexdigest())


if __name__ == "__main__":
    main()
