#!/usr/bin/env python3
"""Signs and queues an order for the grandparent's phone (reference implementation).

The phone and both family apps must produce exactly the same signature as this script.
Format: docs/REMOTE_ORDERS.md §2.

    python3 scripts/remote_order.py selftest
    python3 scripts/remote_order.py sign  KIND TARGET [--label L] [--args JSON] --code XXXX-XXXX-XXXX-XXXX
    python3 scripts/remote_order.py send  KIND TARGET [--label L] [--args JSON] --code XXXX-XXXX-XXXX-XXXX
    python3 scripts/remote_order.py list

`sign` prints the row as JSON, ready for the phone's TEST_ORDER action over adb
(docs/REMOTE_ORDERS.md §5). `send` inserts it into elder_commands with the anon key and waits
for the phone's answer. `list` shows the last 10 orders. The pairing code is the one shown on
the phone (FAMILIA screen > Vincular la app de la familia).

Reads the cloud from the env file (--env, default .env at the repo root, the same keys as
scripts/connect_cloud.sh): AVOTUGA_SUPABASE_URL, AVOTUGA_SUPABASE_ANON_KEY, AVOTUGA_ELDER_ID.
A key missing from the file is taken from the environment.
Never prints keys. Uses only the anon key.
"""
from __future__ import annotations

import argparse
import base64
import hashlib
import hmac
import json
import os
import ssl
import sys
import time
import urllib.request
import uuid
from pathlib import Path
from typing import Any, Mapping, Sequence

ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
CODE_LENGTH = 16
KINDS = frozenset({"hide_app", "show_app", "open_app", "add_button", "remove_button", "refresh_apps"})
ROOT = Path(__file__).resolve().parent.parent
DEFAULT_ENV = ROOT / ".env"
TEST_CODE = "ABCD-EFGH-JKLM-NPQR"
SYSTEM_CA = Path("/etc/ssl/cert.pem")  # macOS; elsewhere Python's own default store is used
HTTP_TIMEOUT_S = 30
POLL_EVERY_S = 3

# Env file keys, in order of preference. code is empty: the pairing code comes from --code.
ENV_NAMES: Mapping[str, Sequence[str]] = {
    "url": ("AVOTUGA_SUPABASE_URL",),
    "key": ("AVOTUGA_SUPABASE_ANON_KEY",),
    "elder": ("AVOTUGA_ELDER_ID",),
    "code": (),
}

# (id, elder_id, kind, target, label, args, issued_at) signed with TEST_CODE -> sig
VECTORS = (
    (("3f2b8c1e-5d6a-4b7c-9e8f-0a1b2c3d4e5f", "demo", "open_app",
      "com.google.android.youtube", "", "{}", 1765200000000),
     "oxCsDrJwBaMuhI6K35nyYlPWWMcVPuKwtBUYRSP1SGE="),
    (("9a8b7c6d-1111-2222-3333-444455556666", "demo", "add_button",
      "https://www.rtve.es/play/radio/", "RADIO NACIONAL", '{"emoji":"📻"}', 1765200000000),
     "5nyvQizqQy54zEgYYU5UlOwuxwWd7TJVPy4uiCv4qnI="),
)


def normalize_code(code: str) -> str:
    norm = "".join(ch for ch in code.upper() if ch not in "- ")
    if len(norm) != CODE_LENGTH or any(ch not in ALPHABET for ch in norm):
        raise ValueError(f"pairing code must be {CODE_LENGTH} characters of {ALPHABET}")
    return norm


def canonical(cid: str, elder_id: str, kind: str, target: str, label: str, args: str,
              issued_at: int) -> str:
    return "\n".join(["v1", cid, elder_id, kind, target, label, args, str(issued_at)])


def sign(code: str, cid: str, elder_id: str, kind: str, target: str, label: str, args: str,
         issued_at: int) -> str:
    key = normalize_code(code).encode("utf-8")
    msg = canonical(cid, elder_id, kind, target, label, args, issued_at).encode("utf-8")
    return base64.b64encode(hmac.new(key, msg, hashlib.sha256).digest()).decode("ascii")


def read_env(path: Path) -> dict[str, str]:
    """KEY=value lines of an env file, without executing it. Missing file -> empty."""
    if not path.is_file():
        return {}
    env: dict[str, str] = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        if "=" in line and not line.lstrip().startswith("#"):
            k, v = line.split("=", 1)
            env[k.strip()] = v.strip().strip('"').strip("'")
    return env


def first_value(env: Mapping[str, str], names: Sequence[str]) -> str:
    for name in names:
        value = env.get(name, "") or os.environ.get(name, "")
        if value:
            return value
    return ""


def cloud(env: Mapping[str, str], names: Mapping[str, Sequence[str]]) -> tuple[str, str, str]:
    url, key, elder = (first_value(env, names[k]) for k in ("url", "key", "elder"))
    missing = [names[k][0] for k, v in (("url", url), ("key", key), ("elder", elder)) if not v]
    if missing:
        sys.exit("missing in the env file: " + ", ".join(missing))
    return url.rstrip("/"), key, elder


def pairing_code(cli_code: str, env: Mapping[str, str], names: Mapping[str, Sequence[str]]) -> str:
    code = cli_code or first_value(env, names["code"])
    if not code:
        sys.exit("needs --code with the pairing code shown on the phone")
    try:
        normalize_code(code)
    except ValueError as e:
        sys.exit(str(e))
    return code


def rest(url: str, key: str, method: str, path: str, body: object | None = None,
         prefer: str | None = None) -> Any:
    headers = {"apikey": key, "Content-Type": "application/json"}
    if key.startswith("eyJ"):
        headers["Authorization"] = "Bearer " + key
    if prefer:
        headers["Prefer"] = prefer
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(f"{url}/rest/v1/{path}", data=data, method=method, headers=headers)
    ctx = None
    if url.startswith("https"):
        ctx = ssl.create_default_context(cafile=str(SYSTEM_CA)) if SYSTEM_CA.is_file() \
            else ssl.create_default_context()
    with urllib.request.urlopen(req, timeout=HTTP_TIMEOUT_S, context=ctx) as r:
        raw = r.read().decode("utf-8")
    return json.loads(raw) if raw else None


def make_row(elder: str, code: str, kind: str, target: str, label: str, args: str,
             kinds: frozenset[str] = KINDS, created_by: str = "remote_order.py") -> dict:
    if kind not in kinds:
        sys.exit(f"unknown kind {kind!r}; known: {', '.join(sorted(kinds))}")
    try:
        json.loads(args)  # signed byte for byte, so it must already be the final JSON text
    except json.JSONDecodeError as e:
        sys.exit(f"--args is not valid JSON: {e}")
    cid, issued = str(uuid.uuid4()), int(time.time() * 1000)
    return {"id": cid, "elder_id": elder, "kind": kind, "target": target, "label": label,
            "args": args, "issued_at": issued,
            "sig": sign(code, cid, elder, kind, target, label, args, issued),
            "created_by": created_by}


def selftest(vectors: Sequence[tuple[tuple, str]] = VECTORS) -> int:
    bad = 0
    for fields, expected in vectors:
        got = sign(TEST_CODE, *fields)
        print(("OK  " if got == expected else "BAD ") + fields[2], got)
        bad += got != expected
    try:
        normalize_code("ABCD-EFGH-JKLM-NPQ1")
        print("BAD code with 1 accepted")
        bad += 1
    except ValueError:
        print("OK  code with 1 refused")
    return 1 if bad else 0


def wait_for_phone(url: str, key: str, cid: str, wait_s: int) -> int:
    deadline = time.time() + wait_s
    status = "pending"
    while time.time() < deadline:
        got = rest(url, key, "GET", f"elder_commands?id=eq.{cid}&select=status,result")
        if not got:
            print("the order is no longer visible")
            return 3
        status, result = got[0]["status"], got[0]["result"]
        if status not in ("pending", "running"):
            print(status, "-", result)
            return 0 if status == "done" else 2
        time.sleep(POLL_EVERY_S)
    print("still", status, "after", wait_s, "s")
    return 3


def main(argv: Sequence[str] | None = None, *, kinds: frozenset[str] = KINDS,
         vectors: Sequence[tuple[tuple, str]] = VECTORS,
         env_names: Mapping[str, Sequence[str]] = ENV_NAMES, default_env: Path = DEFAULT_ENV,
         created_by: str = "remote_order.py") -> int:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("cmd", choices=["selftest", "sign", "send", "list"])
    p.add_argument("kind", nargs="?", help=", ".join(sorted(kinds)))
    p.add_argument("target", nargs="?", default="")
    p.add_argument("--label", default="")
    p.add_argument("--args", default="{}", help="JSON text, signed as is (e.g. '{\"emoji\":\"📻\"}')")
    p.add_argument("--code", default="", help="pairing code shown on the phone")
    p.add_argument("--env", default=str(default_env))
    p.add_argument("--wait", type=int, default=90, help="seconds to wait for the phone (send)")
    a = p.parse_args(argv)
    if a.cmd == "selftest":
        return selftest(vectors)
    env = read_env(Path(a.env))
    if a.cmd == "list":
        url, key, elder = cloud(env, env_names)
        rows = rest(url, key, "GET", f"elder_commands?elder_id=eq.{elder}&order=created_at.desc&limit=10"
                    "&select=id,kind,target,label,status,result,created_at")
        print(json.dumps(rows, ensure_ascii=False, indent=1))
        return 0
    if not a.kind:
        p.error("KIND is required for sign and send")
    code = pairing_code(a.code, env, env_names)
    if a.cmd == "sign":
        elder = first_value(env, env_names["elder"]) or sys.exit("missing the elder id in the env file")
        row = make_row(elder, code, a.kind, a.target, a.label, a.args, kinds, created_by)
        print(json.dumps(row, ensure_ascii=False, separators=(",", ":")))
        return 0
    url, key, elder = cloud(env, env_names)
    row = make_row(elder, code, a.kind, a.target, a.label, a.args, kinds, created_by)
    rest(url, key, "POST", "elder_commands", row, "return=minimal")
    print("queued", row["id"], row["kind"], row["target"] or row["label"])
    return wait_for_phone(url, key, row["id"], a.wait)


if __name__ == "__main__":
    sys.exit(main())
