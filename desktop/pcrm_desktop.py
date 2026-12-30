#!/usr/bin/env python3
"""PCRM on the computer: a small local web app over the folder Syncthing shares with the phone.

    python3 pcrm_desktop.py                 # uses ~/Sync/pcrm, opens http://127.0.0.1:8765
    python3 pcrm_desktop.py --folder DIR --port 8765
    python3 pcrm_desktop.py --github owner/name   # also sync through a private GitHub repository, encrypted

No packages to install. The server listens on 127.0.0.1 only, and nothing leaves this computer unless
you use --github, in which case every change is encrypted with your passphrase before git uploads it.

How sync works (the phone follows the same rules, see SyncCore.kt in the Android app):
every device appends its changes to its own file in the folder, changes-<device>.jsonl, one JSON
object per line, and reads everyone else's. A record is the newest value of each field, where
"newest" is the larger (ts, dev) pair; a deleted record stays deleted. This program only ever
writes changes-desktop.jsonl, so Syncthing never sees two devices edit the same file.
"""
import argparse
import base64
import datetime as dt
import getpass
import hashlib
import hmac
import json
import os
import re
import secrets
import signal
import subprocess
import sys
import threading
import time
import unicodedata
import webbrowser
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

DEVICE = "desktop"
DAY_MS = 24 * 60 * 60 * 1000
BIRTHDAY_LEAD_DAYS = 3
HERE = Path(__file__).resolve().parent

# Every kind of synced record, by the letter that starts its id ("p:<uid>"), in the order a backup lists them;
# the phone's copy of this table is Kind in Sync.kt. "editable": what the desktop may change (names, numbers and
# birthdays belong to the phone's contacts). "deletable": the desktop may delete one.
KINDS = {
    "t": {"editable": {"name", "cadenceDays", "color", "sort"}, "deletable": True},
    "p": {"editable": {"tier", "ig", "note", "nextTime", "cadence", "pausedUntil", "skip", "tieredAt"}},
    "a": {"editable": {"person", "isGroup", "ignored"}},
    "i": {"editable": {"person", "account", "channel", "direction", "at", "source", "extKey"}, "deletable": True},
    "e": {"editable": {"person", "kind", "at", "end", "title", "state", "ours"}},  # a planned call or hangout
    # "remind me to call or message"; the phone sends the notification
    "r": {"editable": {"person", "kind", "at", "note", "done"}, "deletable": True},
    "m": {"editable": {"dismissedAt", "snoozeUntil"}},
    "s": {"editable": {"tieredOnly"}},  # the one phone setting the desktop can change
}
EDITABLE = {k: v["editable"] for k, v in KINDS.items()}
DELETABLE = {k for k, v in KINDS.items() if v.get("deletable")}
KIND_ORDER = "".join(KINDS)


def record_id(longest):
    """The pattern of a record id of any kind, with an id part up to `longest` characters."""
    return re.compile("[" + KIND_ORDER + r"]:[A-Za-z0-9_:\-]{1,%d}" % longest)


EDIT_ID, RECORD_ID = record_id(80), record_id(120)
SETTINGS_ID = "s:settings"
CADENCE_AUTO = -1   # "remind me when it has been longer than usual for us"
PLAN_ASK_DAYS = 14  # how long after a plan has ended "did it happen?" keeps being asked
# Birthdays and anniversaries an older phone version took from the calendar as plans; the phone's isOccasion
OCCASION = re.compile(r"\b(birthday|bday|b-day|anniversary|geburtstag|cumpleaños|anniversaire|compleanno|verjaardag)\b|🎂|🎉")
CHANNELS = {"CALL", "SMS", "WHATSAPP", "INSTAGRAM", "IN_PERSON", "OTHER"}


def now_ms():
    return int(time.time() * 1000)


# ---- Encrypted change files for GitHub (the phone's SyncCrypto in GitHub.kt does the same) ----
#
# Master key: PBKDF2-HMAC-SHA256(passphrase, SHA-256("pcrm-sync:" + repo), 600 000 rounds), 64 bytes;
# the first 32 encrypt, the last 32 authenticate.
# File: "PCRM1" + 8 random bytes + AES-256-CTR(zlib(lines)) + HMAC-SHA256 over everything before it.
# Python has no AES of its own, so openssl does that step; the key reaches it through a pipe, not the command line.

MAGIC = b"PCRM1"


class WrongPassphrase(ValueError):
    pass


def master_key(passphrase: str, repo: str) -> bytes:
    salt = hashlib.sha256(("pcrm-sync:" + repo.lower()).encode()).digest()
    return hashlib.pbkdf2_hmac("sha256", unicodedata.normalize("NFC", passphrase).encode(), salt, 600_000, 64)


def _ctr(master: bytes, salt: bytes, data: bytes) -> bytes:
    r, w = os.pipe()
    try:
        os.write(w, master[:32].hex().encode() + b"\n")
        os.close(w)
        p = subprocess.run(
            ["openssl", "enc", "-aes-256-ctr", "-e", "-pbkdf2", "-iter", "1", "-md", "sha256", "-S", salt.hex(), "-pass", f"fd:{r}"],
            input=data, capture_output=True, pass_fds=(r,))
    finally:
        os.close(r)
    if p.returncode != 0 or len(p.stdout) != len(data):
        raise RuntimeError("openssl could not encrypt: " + p.stderr.decode(errors="replace")[:200])
    return p.stdout


def seal(master: bytes, plain: bytes, salt: bytes = None) -> bytes:
    salt = salt or secrets.token_bytes(8)
    head = MAGIC + salt + _ctr(master, salt, zlib.compress(plain, 9))
    return head + hmac.new(master[32:], head, hashlib.sha256).digest()


def unseal(master: bytes, blob: bytes) -> bytes:
    if len(blob) < len(MAGIC) + 40 or not blob.startswith(MAGIC):
        raise ValueError("not a PCRM sync file")
    head, tag = blob[:-32], blob[-32:]
    if not hmac.compare_digest(tag, hmac.new(master[32:], head, hashlib.sha256).digest()):
        raise WrongPassphrase("The passphrase does not match the one the files on GitHub were encrypted with.")
    return zlib.decompress(_ctr(master, head[5:13], head[13:]))


def run_git(args, timeout=120):
    """Runs git without ever asking for a login. An expired or missing login fails at once with git's error,
    which the page shows, instead of opening a window: GIT_TERMINAL_PROMPT stops the terminal prompt, and the
    empty askpass settings stop the desktop's graphical one (ksshaskpass on KDE). git runs in a process group of
    its own, so a timeout ends it together with any helper it started, not git alone."""
    env = {k: v for k, v in os.environ.items() if k not in ("SSH_ASKPASS", "GIT_ASKPASS", "SSH_ASKPASS_REQUIRE")}
    env.update(GIT_TERMINAL_PROMPT="0", GIT_ASKPASS="true", SSH_ASKPASS="true", GCM_INTERACTIVE="never")
    with subprocess.Popen(["git", "-c", "credential.interactive=never", "-c", "core.askPass=true", *args],
                          stdout=subprocess.PIPE, stderr=subprocess.PIPE, stdin=subprocess.DEVNULL, text=True,
                          env=env, start_new_session=True) as p:
        try:
            out, err = p.communicate(timeout=timeout)
        except subprocess.TimeoutExpired:
            try:
                os.killpg(p.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
            p.communicate()
            raise
    return subprocess.CompletedProcess(p.args, p.returncode, out, err)


class GitHub:
    """A local clone of the private repository. Each device adds files changes/<device>/<time>.bin and never edits one."""

    FILE = re.compile(r"changes/[A-Za-z0-9_-]{1,40}/[A-Za-z0-9_-]{1,60}\.bin")
    TIDY_AT = 200  # with more files than this, they are replaced by one that holds everything

    def __init__(self, repo: str, key: bytes, clone: Path, remote: str = None):
        self.repo, self.key, self.dir = repo, key, clone
        self.remote = remote or f"https://github.com/{repo}.git"
        self.lock = threading.RLock()
        self.cache = {}        # path -> list of changes
        self.error = None
        self.last = 0
        self.unpushed = True   # push once at start in case an earlier run was cut off
        self.wake = threading.Event()

    def git(self, *args, check=True):
        p = run_git(["-C", str(self.dir), "-c", "user.name=PCRM", "-c", "user.email=pcrm@localhost", *args])
        if check and p.returncode != 0:
            raise RuntimeError((p.stderr or p.stdout).strip().splitlines()[-1] if (p.stderr or p.stdout).strip() else "git failed")
        return p

    def prepare(self):
        if not (self.dir / ".git").exists():
            self.dir.parent.mkdir(parents=True, exist_ok=True)
            p = run_git(["clone", "--quiet", self.remote, str(self.dir)])
            if p.returncode != 0:
                raise RuntimeError(p.stderr.strip() or "git clone failed")
        self.pull()

    def pull(self):
        have = lambda ref: self.git("rev-parse", "-q", "--verify", ref, check=False).returncode == 0
        with self.lock:
            branch = self.git("symbolic-ref", "--short", "HEAD").stdout.strip()
            before = self.git("rev-parse", "-q", "--verify", f"origin/{branch}", check=False).stdout.strip()
        # The network part runs without the lock, so edits made meanwhile are not kept waiting.
        self.git("fetch", "--quiet", "origin")
        with self.lock:
            # Files written here and not uploaded yet, in case the history on GitHub was replaced (see tidy).
            mine = {}
            if have("HEAD") and before:
                for name in self.git("diff", "--name-only", "--diff-filter=A", before, "HEAD").stdout.split():
                    if (self.dir / name).is_file():
                        mine[name] = (self.dir / name).read_bytes()
            if not have(f"origin/{branch}"):
                return
            if not have("HEAD"):
                self.git("reset", "--quiet", "--hard", f"origin/{branch}")
            elif self.git("merge-base", "HEAD", f"origin/{branch}", check=False).returncode == 0:
                self.git("rebase", "--quiet", f"origin/{branch}")
            else:
                # Another computer tidied the repository: take its version and put this one's waiting files back on top.
                self.git("reset", "--quiet", "--hard", f"origin/{branch}")
                self.cache = {}
                for name, data in mine.items():
                    (self.dir / name).parent.mkdir(parents=True, exist_ok=True)
                    (self.dir / name).write_bytes(data)
                    self.git("add", "--", name)
                if mine:
                    self.git("commit", "--quiet", "-m", "sync")
                    self.unpushed = True

    def tidy(self):
        """Replaces every file with a single one holding the same data, and drops the old history, so the
        repository does not keep growing. Refused by git, and tried again later, if another device uploaded meanwhile."""
        with self.lock:
            branch = self.git("symbolic-ref", "--short", "HEAD").stdout.strip()
            old = self.git("rev-parse", f"origin/{branch}").stdout.strip()
            if self.git("rev-parse", "HEAD").stdout.strip() != old:
                return False
            lines = [json.dumps(op, ensure_ascii=False, separators=(",", ":")) for op in snapshot(self.changes())]
            name = f"changes/{DEVICE}/{now_ms()}-all.bin"
            self.git("rm", "--quiet", "-r", "--", "changes")
            (self.dir / name).parent.mkdir(parents=True, exist_ok=True)
            (self.dir / name).write_bytes(seal(self.key, ("\n".join(lines) + "\n").encode()))
            self.git("add", "--", name)
            tree = self.git("write-tree").stdout.strip()
            commit = self.git("commit-tree", tree, "-m", "sync").stdout.strip()
            pushed = self.git("push", "--quiet", f"--force-with-lease={branch}:{old}", "origin", f"{commit}:refs/heads/{branch}", check=False)
            if pushed.returncode != 0:
                self.git("reset", "--quiet", "--hard", old)
                (self.dir / name).unlink(missing_ok=True)
                return False
            self.git("reset", "--quiet", "--hard", commit)
            self.git("fetch", "--quiet", "origin")
            self.git("reflog", "expire", "--expire=now", "--all", check=False)
            self.git("gc", "--quiet", "--prune=now", check=False)
            self.cache = {}
            return True

    def names(self):
        with self.lock:
            return sorted(str(f.relative_to(self.dir)) for f in self.dir.glob("changes/*/*.bin")
                          if self.FILE.fullmatch(str(f.relative_to(self.dir))))

    def changes(self, device=None):
        """Every change in the repository (or only one device's), decrypted. Files never change, so each is read once."""
        out = []
        with self.lock:
            for name in self.names():
                if device and not name.startswith(f"changes/{device}/"):
                    continue
                if name not in self.cache:
                    text = unseal(self.key, (self.dir / name).read_bytes()).decode("utf-8", errors="replace")
                    ops = []
                    for line in text.splitlines():
                        try:
                            op = json.loads(line)
                            if isinstance(op.get("ts"), int) and isinstance(op.get("dev"), str) and isinstance(op.get("id"), str):
                                ops.append(op)
                        except (ValueError, AttributeError):
                            pass
                    self.cache[name] = ops
                out.extend(self.cache[name])
        return out

    def publish(self, lines):
        """Adds one encrypted file with these change lines; the background loop uploads it."""
        with self.lock:
            name = f"changes/{DEVICE}/{now_ms()}-{secrets.token_hex(3)}.bin"
            path = self.dir / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(seal(self.key, ("\n".join(lines) + "\n").encode()))
            self.git("add", "--", name)
            self.git("commit", "--quiet", "-m", "sync", "--", name)
            self.unpushed = True
        self.wake.set()

    def sync(self):
        """One round: fetch what the phone uploaded, upload what was written here."""
        try:
            self.pull()
            if self.unpushed and self.git("rev-parse", "-q", "--verify", "HEAD", check=False).returncode == 0:
                # Push a fixed commit without holding the lock; anything committed meanwhile goes next round.
                for attempt in range(2):
                    with self.lock:
                        branch = self.git("symbolic-ref", "--short", "HEAD").stdout.strip()
                        head = self.git("rev-parse", "HEAD").stdout.strip()
                    if self.git("push", "--quiet", "origin", f"{head}:refs/heads/{branch}", check=False).returncode == 0:
                        break
                    if attempt:
                        raise RuntimeError("could not upload to GitHub; will try again")
                    self.pull()
                with self.lock:
                    self.unpushed = self.git("rev-parse", "HEAD").stdout.strip() != head
                if self.unpushed:
                    self.wake.set()
            if not self.unpushed and len(self.names()) > self.TIDY_AT:
                self.tidy()
            self.error, self.last = None, now_ms()
        except (RuntimeError, OSError, subprocess.TimeoutExpired) as e:
            self.error = str(e)

    def loop(self, every=60):
        while True:
            self.wake.wait(every)
            self.wake.clear()
            self.sync()


def snapshot(ops):
    """The fewest changes that rebuild the state these changes add up to: one per record and stamp."""
    st = State(None)
    for op in ops:
        st.apply(op)
    return snapshot_of(st.entities)


def snapshot_of(entities):
    out = []
    for id_, e in entities.items():
        by_stamp = {}
        for k, (v, ts, dev) in e["f"].items():
            by_stamp.setdefault((ts, dev), {})[k] = v
        for (ts, dev), fields in by_stamp.items():
            out.append({"ts": ts, "dev": dev, "id": id_, "f": fields})
        if e["d"]:
            out.append({"ts": e["d"][0], "dev": e["d"][1], "id": id_, "del": True})
    return out


class State:
    """Merged view of every change file in the folder, and in the GitHub repository if one is used."""

    def __init__(self, folder: Path, github: GitHub = None):
        self.folder = folder
        self.github = github
        self.lock = threading.RLock()
        self.entities = {}   # id -> {"f": {field: (value, ts, dev)}, "d": (ts, dev) or None}
        self.seen = {}       # file name -> (size, mtime_ns)
        self.devices = {}    # device -> {"lines": n, "mtime": ms}
        self.version = 0

    # ---- merge rules ----

    def apply(self, op) -> bool:
        e = self.entities.setdefault(op["id"], {"f": {}, "d": None})
        stamp = (op["ts"], op["dev"])
        changed = False
        if op.get("del") and e["d"] is None:
            e["d"] = stamp
            changed = True
        for k, v in (op.get("f") or {}).items():
            old = e["f"].get(k)
            if old is None or stamp > (old[1], old[2]):
                e["f"][k] = (v, stamp[0], stamp[1])
                if old is None or old[0] != v:
                    changed = True
        return changed

    def reload(self):
        """Re-reads the folder if any change file is new or different."""
        with self.lock:
            files, sig = [], {}
            for f in sorted(self.folder.glob("changes-*.jsonl")):
                try:
                    st = f.stat()
                except OSError:
                    continue  # replaced by the sync program just now; seen on the next read
                files.append(f)
                sig[f.name] = (st.st_size, st.st_mtime_ns)
            if self.github:
                sig["github"] = tuple(self.github.names())
            if sig == self.seen:
                return
            self.entities, self.devices = {}, {}
            if self.github:
                for op in self.github.changes():
                    self.apply(op)
                    if op["dev"] != DEVICE:
                        d = self.devices.setdefault(op["dev"], {"lines": 0, "mtime": 0})
                        d["lines"] += 1
                        d["mtime"] = max(d["mtime"], op["ts"])
            for f in files:
                lines = 0
                try:
                    with open(f, encoding="utf-8", errors="replace") as fh:
                        for line in fh:
                            try:
                                op = json.loads(line)
                                if not isinstance(op.get("ts"), int) or not isinstance(op.get("dev"), str) or not isinstance(op.get("id"), str):
                                    continue
                            except (ValueError, AttributeError):
                                continue  # blank or half-written line
                            self.apply(op)
                            lines += 1
                except OSError:
                    sig.pop(f.name, None)  # unreadable for now: not marked as seen, so it is read again next time
                    continue
                name = f.name[len("changes-"):-len(".jsonl")]
                seen = self.devices.get(name, {"lines": 0, "mtime": 0})
                self.devices[name] = {"lines": max(lines, seen["lines"]), "mtime": max(seen["mtime"], sig[f.name][1] // 1_000_000)}
            self.seen = sig
            self.version += 1

    def write(self, changes):
        """Stamps, stores and applies changes made here. Each is {"id":…, "f":{…}} or {"id":…, "del":true}."""
        with self.lock:
            self.reload()
            ts = now_ms()
            lines = []
            for c in changes:
                e = self.entities.get(c["id"], {"f": {}})
                # Never lose to the value being replaced, even if the phone's clock runs ahead.
                stamp = max([ts] + [e["f"][k][1] + 1 for k in (c.get("f") or {}) if k in e["f"]])
                op = {"ts": stamp, "dev": DEVICE, "id": c["id"]}
                if c.get("del"):
                    op["del"] = True
                if c.get("f"):
                    op["f"] = c["f"]
                lines.append(json.dumps(op, ensure_ascii=False, separators=(",", ":")))
                self.apply(op)
            if lines:
                path = self.folder / f"changes-{DEVICE}.jsonl"
                try:
                    self.folder.mkdir(parents=True, exist_ok=True)
                    with open(path, "a", encoding="utf-8") as fh:
                        fh.write("\n".join(lines) + "\n")
                        fh.flush()
                        os.fsync(fh.fileno())
                except OSError:
                    self.seen = {}  # not stored, so forget the changes applied above: read the folder again
                    raise
                if self.github:
                    self.github.publish(lines)
                self.seen.pop(path.name, None)  # count the new lines on the next read
                self.reload()
                self.compact(path)

    COMPACT_MIN = 512 * 1024  # a change file under this size is left alone

    def compact(self, path):
        """Keeps this computer's change file from growing for ever: once it is more than twice the size of the
        snapshot of everything known, it is rewritten as that snapshot, behind an epoch line that tells the phone to
        read it again from the top (it remembers how many lines it read). Nothing is lost: this device's own changes
        are all in the merged state, and others merge a snapshot as they would any other lines."""
        try:
            if path.stat().st_size < self.COMPACT_MIN:
                return
            body = json.dumps({"epoch": secrets.token_hex(6)}) + "\n" + "".join(
                json.dumps(op, ensure_ascii=False, separators=(",", ":")) + "\n" for op in snapshot_of(self.entities))
            data = body.encode("utf-8")
            if path.stat().st_size < 2 * len(data):
                return
            tmp = path.with_name(path.name + ".tmp")  # not named changes-*.jsonl, so Syncthing's copy is never read as one
            with open(tmp, "wb") as fh:
                fh.write(data)
                fh.flush()
                os.fsync(fh.fileno())
            os.replace(tmp, path)
            self.seen.pop(path.name, None)
        except OSError:
            pass

    def backfill(self):
        """Uploads changes made here before GitHub was turned on."""
        path = self.folder / f"changes-{DEVICE}.jsonl"
        if not self.github or not path.exists():
            return
        there = State(None)
        for op in self.github.changes():
            there.apply(op)
        missing = []
        for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
            try:
                op = json.loads(line)
                # Only what the repository does not already reflect; after a tidy the original lines are gone but their effect is not.
                if isinstance(op.get("ts"), int) and isinstance(op.get("dev"), str) and isinstance(op.get("id"), str) and there.apply(op):
                    missing.append(line)
            except (ValueError, AttributeError):
                pass
        if missing:
            self.github.publish(missing)

    # ---- backups ----

    def backup(self):
        """Everything known, the phone's settings included, as the same backup file the phone makes."""
        with self.lock:
            self.reload()
            ops = sorted(snapshot_of(self.entities), key=lambda o: (KIND_ORDER.find(o["id"][0]), o["id"], o["ts"]))
        head = json.dumps({"format": BACKUP_FORMAT, "version": 1, "exportedAt": dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds"),
                           "device": DEVICE}, ensure_ascii=False)[:-1]
        lines = ",\n".join(json.dumps(o, ensure_ascii=False, separators=(",", ":")) for o in ops)
        return f'{head}, "records": [\n{lines}\n]}}\n'.encode()

    def restore(self, ops):
        """Merges a backup's records; the ones that make a difference are written to this computer's change file
        (and GitHub), so the phone gets them too. Returns how many records were added or changed."""
        with self.lock:
            self.reload()
            lines, ids = [], set()
            for op in ops:
                if self.apply(op):
                    lines.append(json.dumps(op, ensure_ascii=False, separators=(",", ":")))
                    ids.add(op["id"])
            if lines:
                self.folder.mkdir(parents=True, exist_ok=True)
                path = self.folder / f"changes-{DEVICE}.jsonl"
                with open(path, "a", encoding="utf-8") as fh:
                    fh.write("\n".join(lines) + "\n")
                    fh.flush()
                    os.fsync(fh.fileno())
                if self.github:
                    self.github.publish(lines)
                self.seen = {}  # read everything again
                self.reload()
            return len(ids)

    # ---- the view the page shows ----

    def live(self, kind):
        for id_, e in self.entities.items():
            if id_.startswith(kind + ":") and e["d"] is None:
                yield id_, {k: v[0] for k, v in e["f"].items()}

    def photo(self, pid):
        """The contact photo the phone sent for this person, as JPEG bytes, or None."""
        with self.lock:
            self.reload()
            e = self.entities.get(pid)
            data = e and not e["d"] and e["f"].get("photo", (None,))[0]
        return base64.b64decode(data) if photo_tag(data) else None

    def view(self):
        with self.lock:
            self.reload()
            now = now_ms()
            tiers = {i: f for i, f in self.live("t") if f.get("name")}
            people = {i: f for i, f in self.live("p") if f.get("name")}
            accounts = {i: f for i, f in self.live("a") if f.get("name")}
            inter = [dict(f, id=i) for i, f in self.live("i") if isinstance(f.get("at"), int)]

            latest = {}
            talk = {}  # person -> the times you contacted them or took their call
            touch = {}  # person -> every call or message either way, missed calls aside (for suggesting a tier)
            for x in inter:
                p = "p:" + x["person"] if x.get("person") else None
                if p not in people:
                    continue
                l = latest.setdefault(p, {})
                at, d, ch = x["at"], x.get("direction"), x.get("channel")
                if d != "MISSED":
                    touch.setdefault(p, []).append(at)
                answered = is_answered(x)
                # An answered call counts as contact, the same as anything outgoing.
                if d == "OUT" or answered:
                    talk.setdefault(p, []).append(at)
                    if at > l.get("out", 0):
                        l["out"], l["outChannel"] = at, ch
                if d == "MISSED":
                    l["missed"] = max(at, l.get("missed", 0))
                elif answered:
                    l["answered"] = max(at, l.get("answered", 0))
                elif d == "IN" and at > l.get("textIn", 0):
                    l["textIn"], l["textChannel"] = at, ch
                if d == "IN" and x.get("source") == "MANUAL":
                    l["manualIn"] = max(at, l.get("manualIn", 0))

            plans = sorted(
                ({"id": i, "person": "p:" + f["person"], "kind": f.get("kind"), "at": f["at"], "end": f.get("end") or f["at"],
                  "title": f.get("title") or "", "state": f.get("state") or "OPEN"}
                 for i, f in self.live("e") if isinstance(f.get("at"), int) and "p:" + str(f.get("person")) in people
                 and (f.get("ours") is True or not OCCASION.search(str(f.get("title") or "").lower()))),
                key=lambda x: x["at"])

            out_people = []
            for i, f in people.items():
                tier = "t:" + f["tier"] if f.get("tier") else None
                try:
                    phones = json.loads(f.get("phones") or "[]")
                except ValueError:
                    phones = []
                l = latest.get(i, {})
                out_people.append({
                    "id": i, "name": f["name"], "nick": f.get("nick") or "", "tier": tier if tier in tiers else None, "phones": phones,
                    "ig": f.get("ig") or "", "note": f.get("note") or "", "nextTime": f.get("nextTime") or "",
                    "cadence": f.get("cadence") if isinstance(f.get("cadence"), int) else None, "rhythm": rhythm_days(talk.get(i, []), now),
                    "pausedUntil": f.get("pausedUntil") or 0, "skip": bool(f.get("skip")), "tieredAt": f.get("tieredAt") or 0,
                    "birthday": f.get("birthday"), "dates": upcoming_dates(f, dt.date.today()), "lastContactAt": l.get("out"), "lastChannel": l.get("outChannel"),
                    "photo": photo_tag(f.get("photo")),
                    # For Sort into tiers: the latest call or message either way, and how often you are in touch.
                    "activity": max(l.get(k, 0) for k in ("out", "answered", "missed", "textIn")),
                    "gap": None if tier in tiers or f.get("skip") else touch_gap(touch.get(i, []), now),
                })
            out_people.sort(key=lambda p: p["name"].lower())

            marks = {i: f for i, f in self.live("m")}
            tier_rows = sorted(
                ({"id": i, "name": f["name"], "cadenceDays": f.get("cadenceDays") or 0, "color": f.get("color") or 0, "sort": f.get("sort") or 0}
                 for i, f in tiers.items()), key=lambda t: (t["sort"], t["id"]))
            inter.sort(key=lambda x: -x["at"])
            e = self.entities.get(SETTINGS_ID)
            settings = {k: v[0] for k, v in e["f"].items()} if e and e["d"] is None else {}
            tiered_only = settings.get("tieredOnly") is True
            index = name_index(out_people)  # each contact's name split once, not once per account
            return {
                "version": self.version, "now": now, "folder": str(self.folder), "accent": desktop_accent(),
                "github": {"repo": self.github.repo, "error": self.github.error, "lastAt": self.github.last} if self.github else None,
                "devices": self.devices, "tiers": tier_rows, "people": out_people,
                "nudges": sorted(
                    ({"id": i, "person": "p:" + f["person"], "kind": f.get("kind"), "at": f["at"], "note": f.get("note") or ""}
                     for i, f in self.live("r") if isinstance(f.get("at"), int) and f.get("done") is not True
                     and "p:" + str(f.get("person")) in people), key=lambda x: x["at"]),
                "plans": [x for x in plans if x["state"] == "OPEN" and x["end"] > now - PLAN_ASK_DAYS * DAY_MS],
                "settings": {"tieredOnly": tiered_only},
                "pending": pending(out_people, {t["id"]: t for t in tier_rows}, latest, marks, now, plans, tiered_only),
                "recent": [
                    {"id": x["id"], "person": "p:" + x["person"] if x.get("person") else None,
                     "account": "a:" + x["account"] if x.get("account") else None,
                     "channel": x.get("channel"), "direction": x.get("direction"), "at": x["at"], "source": x.get("source"),
                     "extKey": x.get("extKey")}
                    for x in inter[:600]
                ],
                "accounts": [
                    {"id": i, "channel": f.get("channel"), "name": f["name"],
                     "person": "p:" + f["person"] if f.get("person") else None,
                     "isGroup": bool(f.get("isGroup")), "ignored": bool(f.get("ignored")),
                     "lastAt": f.get("lastAt") or 0, "count": f.get("count") or 0,
                     "suggest": [] if f.get("person") or f.get("isGroup") or f.get("ignored") else name_matches(f["name"], index=index)}
                    for i, f in sorted(accounts.items(), key=lambda kv: -(kv[1].get("lastAt") or 0))
                ],
            }

    def history(self, person):
        with self.lock:
            self.reload()
            uid = person[2:]
            rows = [dict(f, id=i) for i, f in self.live("i") if f.get("person") == uid and isinstance(f.get("at"), int)]
            rows.sort(key=lambda x: -x["at"])
            return rows[:100]


def next_birthday(date, today):
    """Next time a "MM-dd" or "yyyy-MM-dd" date comes round, today included."""
    try:
        month, day = (int(x) for x in date[-5:].split("-"))
    except (ValueError, AttributeError):
        return None

    def in_year(y):
        try:
            return dt.date(y, month, day)
        except ValueError:  # 29 February in a short year
            try:
                return dt.date(y, month, day - 1)
            except ValueError:
                return None

    this = in_year(today.year)
    if this is None:
        return None
    return in_year(today.year + 1) if this < today else this


def _when(days):
    return "today" if days == 0 else "tomorrow" if days == 1 else f"in {days} days"


def upcoming_dates(f, today):
    """A person's birthday (first) and other dates, as the phone's personDates, upcoming and dateLine do it."""
    entries = [("Birthday", f["birthday"], True)] if f.get("birthday") else []
    for line in (f.get("dates") or "").splitlines():
        date, _, label = line.partition(" ")
        entries.append((label.strip() or "Date", date, False))
    out = []
    for label, date, is_birthday in entries:
        on = next_birthday(date, today)
        if on is None:
            continue
        year = int(date[:4]) if len(date) > 5 and date[:4].isdigit() else None
        years = on.year - year if year and on.year > year else None
        days = (on - today).days
        if is_birthday and years:
            line = f"Turns {years} {_when(days)}"
        else:
            line = f"{label} {_when(days)}" + (f" · {years} year{'' if years == 1 else 's'}" if years and not is_birthday else "")
        out.append({"label": label, "date": date, "birthday": is_birthday, "on": on.isoformat(), "days": days, "years": years, "line": line})
    return out


def name_words(s, split_camel=True):
    """The words in a name or handle, lower case and without accents: "hana.k_92" gives [hana, k].
    With split_camel "HanaSato" gives [hana, sato]; contacts' own names are read without it (McDonald)."""
    if split_camel:
        s = "".join(c + " " if c.islower() and n.isupper() else c for c, n in zip(s, s[1:] + " "))
    s = "".join(c for c in unicodedata.normalize("NFD", s) if not unicodedata.combining(c)).lower()
    return [w for w in re.split(r"[^\w]+|[\d_]+", s) if w]


def name_index(people):
    """People who can be suggested, each with their name's words, for name_matches."""
    return [(p, w) for p in people if not p.get("skip") for w in [name_words(p["name"], split_camel=False)] if w]


def name_matches(display, people=(), limit=2, index=None):
    """Ids of people whose name looks like a WhatsApp or Instagram name, best first; the phone's rules."""
    words = name_words(display)
    squashed = "".join(words)
    if len(squashed) < 2:
        return []
    scored = []
    for p, parts in name_index(people) if index is None else index:
        first, last, full = parts[0], (parts[-1] if len(parts) > 1 else None), "".join(parts)
        if full == squashed:
            score = 4
        elif last and first in words and last in words:
            score = 3
        elif last and first in words and any(len(w) == 1 and w == last[0] for w in words):
            score = 2
        elif last and squashed.startswith(full):
            score = 2
        elif len(first) >= 3 and any(w.startswith(first) and len(w) <= len(first) + 2 for w in words):
            score = 1
        else:
            continue
        scored.append((-score, p["tier"] is None, -(p.get("lastContactAt") or 0), p["name"].lower(), p["id"]))
    return [x[-1] for x in sorted(scored)[:limit]]


def is_answered(x):
    """An incoming call was answered: from the phone's call log, or a WhatsApp or Instagram call seen through its
    notification. Typed-in "I need to reply" entries never count."""
    return x.get("direction") == "IN" and x.get("channel") == "CALL" and x.get("source") in ("CALL_LOG", "NOTIFICATION")


def rhythm_days(times, now):
    """Days that usually pass between the days you talk: the middle gap over the last year (rhythmDays in Logic.kt)."""
    days = sorted({dt.date.fromtimestamp(t / 1000).toordinal() for t in times if now - 365 * DAY_MS < t <= now})
    if len(days) < 4:
        return None
    gaps = sorted(b - a for a, b in zip(days, days[1:]))
    return gaps[len(gaps) // 2]


def touch_gap(times, now):
    """How many days usually pass between days you are in touch at all, or the time since the last if longer;
    None with fewer than three such days (touchGap in Logic.kt)."""
    days = sorted({dt.date.fromtimestamp(t / 1000).toordinal() for t in times if now - 365 * DAY_MS < t <= now})
    if len(days) < 3:
        return None
    gaps = sorted(b - a for a, b in zip(days, days[1:]))
    return max(1, gaps[len(gaps) // 2], dt.date.fromtimestamp(now / 1000).toordinal() - days[-1])


def cadence_of(p, tier):
    """Days between contacts that apply to this person (cadenceDays in Logic.kt)."""
    own, of_tier = p.get("cadence"), (tier["cadenceDays"] if tier else 0)
    if own is None:
        return of_tier
    if own == CADENCE_AUTO:
        return max(3, (p["rhythm"] * 3 + 1) // 2) if p.get("rhythm") else of_tier
    return own


def pending(people, tiers, latest, marks, now, plans=(), tiered_only=False):
    """Same rules as pendingItems in the Android app's Logic.kt. With tiered_only, people without a tier only show
    for an "I need to reply" you added and for plans."""
    today = dt.date.fromtimestamp(now / 1000)
    out = []
    open_plans = {}
    for x in plans:
        if x["state"] == "OPEN" and x["end"] > now - PLAN_ASK_DAYS * DAY_MS:
            open_plans.setdefault(x["person"], []).append(x)

    def visible(p, kind, since, ref=""):
        m = marks.get(f"m:{p['id'][2:]}:{kind}" + (f":{ref}" if ref else ""))
        return m is None or (since > (m.get("dismissedAt") or 0) and now >= (m.get("snoozeUntil") or 0))

    for p in people:
        l = latest.get(p["id"], {})
        last_out = l.get("out", 0)
        ignored = tiered_only and not p["tier"]
        missed = l.get("missed")
        if not ignored and missed and missed > last_out and missed > l.get("answered", 0) and visible(p, "CALL_BACK", missed):
            out.append({"person": p["id"], "kind": "CALL_BACK", "since": missed, "channel": "CALL"})
        text_in = l.get("manualIn") if ignored else l.get("textIn")
        if text_in and text_in > last_out and visible(p, "TEXT_BACK", text_in):
            out.append({"person": p["id"], "kind": "TEXT_BACK", "since": text_in,
                        "channel": l.get("textChannel") if text_in == l.get("textIn") else None})
        planned = open_plans.get(p["id"], [])
        for x in planned:  # a planned call or hangout that has ended: did it happen?
            if x["end"] <= now:
                out.append({"person": p["id"], "kind": "PLAN", "plan": x["id"], "since": x["at"], "title": x["title"],
                            "channel": "CALL" if x["kind"] == "CALL" else "IN_PERSON"})
        if p.get("skip") or ignored:
            continue  # skipped people get no reach-out or date reminders
        cadence = cadence_of(p, tiers.get(p["tier"]))
        start = last_out or p.get("tieredAt") or 0  # never contacted: count from when they joined the tier
        # While something is planned with them they are not asked for under Reach out.
        if not planned and cadence > 0 and now >= (p.get("pausedUntil") or 0) and (not start or now - start > cadence * DAY_MS):
            if visible(p, "REACH_OUT", last_out + 1):
                out.append({"person": p["id"], "kind": "REACH_OUT", "since": last_out, "channel": None})
        soon = [u for u in p.get("dates", []) if u["days"] <= BIRTHDAY_LEAD_DAYS]
        others = sorted((u for u in soon if not u["birthday"]), key=lambda u: u["days"])
        # The birthday, then every other date with a reminder of its own ("m:<person>:DATE:<MM-dd>").
        for kind, u in [("BIRTHDAY", u) for u in soon if u["birthday"]][:1] + [("DATE", u) for u in others]:
            ref = u["date"][-5:] if kind == "DATE" else ""
            start = dt.datetime.combine(dt.date.fromisoformat(u["on"]) - dt.timedelta(days=BIRTHDAY_LEAD_DAYS), dt.time())
            since = int(start.timestamp() * 1000)
            if visible(p, kind, since, ref):
                out.append({"person": p["id"], "kind": kind, "ref": ref, "since": since, "channel": None, "days": u["days"], "line": u["line"]})
    return out


IG_HANDLE = re.compile(r"[A-Za-z0-9._]{1,30}")


def ig_handles(field):
    """The usernames in a person's Instagram field (igHandles in Logic.kt)."""
    out = []
    for h in re.split(r"[,\s]+", field or ""):
        h = h.strip().removeprefix("@")
        if h and h not in out:
            out.append(h)
    return out


def ig_handle_of(name):
    """The username in an Instagram sender name: "hana.k", "@hana.k" or "Hana Kim (@hana.k)" (igHandleOf in Logic.kt)."""
    t = name.strip()
    m = re.search(r"\(@([A-Za-z0-9._]{1,30})\)", t)
    if m:
        return m.group(1)
    t = t.removeprefix("@")
    return t if IG_HANDLE.fullmatch(t) else None


def check(state, changes):
    """Accepts only the edits the desktop is meant to make, and adds the follow-on changes they need."""
    if not isinstance(changes, list) or len(changes) > 500:
        raise ValueError("bad request")
    state.reload()
    out = []
    for c in changes:
        id_ = c.get("id") if isinstance(c, dict) else None
        if not isinstance(id_, str) or not EDIT_ID.fullmatch(id_):
            raise ValueError("bad record id")
        kind = id_[0]
        fields = c.get("f") or {}
        if not isinstance(fields, dict) or not set(fields) <= EDITABLE[kind]:
            raise ValueError("field not editable here")
        for v in fields.values():
            if not (v is None or isinstance(v, (str, int, bool))) or (isinstance(v, str) and len(v) > 20000):
                raise ValueError("bad value")
        existing = state.entities.get(id_)
        if c.get("del"):
            if kind not in DELETABLE:
                raise ValueError("cannot delete this here")
            if kind == "i" and existing and existing["f"].get("source", ("",))[0] not in ("MANUAL", "TAP"):
                raise ValueError("only entries you logged can be removed")
            out.append({"id": id_, "del": True})
            if kind == "t":  # its people go back to "no tier"
                for pid, f in state.live("p"):
                    if f.get("tier") == id_[2:]:
                        out.append({"id": pid, "f": {"tier": None}})
            continue
        if kind == "i":
            # OUT: you contacted them. IN: "I need to reply", added by hand.
            if existing is None and (fields.get("direction") not in ("OUT", "IN") or fields.get("channel") not in CHANNELS
                                     or fields.get("source") not in ("MANUAL", "TAP") or not isinstance(fields.get("at"), int)):
                raise ValueError("bad interaction")
            if existing is not None:
                raise ValueError("interactions cannot be edited")
        if kind == "e":
            if existing is None:
                # A new plan; the phone writes it into its calendar.
                if (set(fields) != EDITABLE["e"] or "p:" + str(fields["person"]) not in state.entities
                        or fields["kind"] not in ("CALL", "HANGOUT") or not isinstance(fields["at"], int) or not isinstance(fields["end"], int)
                        or fields["end"] < fields["at"] or not isinstance(fields["title"], str) or not 0 < len(fields["title"]) <= 200
                        or fields["state"] != "OPEN" or fields["ours"] is not True):
                    raise ValueError("bad plan")
            elif set(fields) != {"state"} or fields["state"] not in ("OPEN", "DONE", "NO"):
                raise ValueError("a plan can only be answered or cancelled here")
        if kind == "r":
            # A new reminder, or one moved to another time (which also sends it again if it had been sent).
            if existing is None and set(fields) != EDITABLE["r"]:
                raise ValueError("bad reminder")
            if (("person" in fields and (existing is not None or "p:" + str(fields["person"]) not in state.entities))
                    or ("kind" in fields and fields["kind"] not in ("CALL", "MESSAGE"))
                    or ("at" in fields and (not isinstance(fields["at"], int) or isinstance(fields["at"], bool)))
                    or ("note" in fields and (not isinstance(fields["note"], str) or len(fields["note"]) > 2000))
                    or ("done" in fields and fields["done"] is not False)):
                raise ValueError("bad reminder")
        if kind == "s" and (id_ != SETTINGS_ID or any(not isinstance(v, bool) for v in fields.values())):
            raise ValueError("bad setting")
        if kind in "pa" and existing is None:
            raise ValueError("people and accounts come from the phone")
        if fields:
            out.append({"id": id_, "f": fields})
        if kind == "a" and "person" in fields:  # linking an account moves its messages to that person
            for iid, f in state.live("i"):
                if f.get("account") == id_[2:] and f.get("person") != fields["person"]:
                    out.append({"id": iid, "f": {"person": fields["person"]}})
            # An Instagram sender's name is their username: add it to the person, as linking on the phone does.
            acc = {k: v[0] for k, v in existing["f"].items()}
            handle = ig_handle_of(acc.get("name") or "") if acc.get("channel") == "INSTAGRAM" else None
            pe = state.entities.get("p:" + str(fields["person"])) if fields["person"] else None
            if handle and pe and pe["d"] is None:
                have = ig_handles(pe["f"].get("ig", (None,))[0])
                pending_ig = next((o["f"]["ig"] for o in out if o["id"] == "p:" + fields["person"] and "ig" in o["f"]), None)
                if pending_ig is not None:
                    have = ig_handles(pending_ig)
                if handle not in have:
                    out.append({"id": "p:" + fields["person"], "f": {"ig": ", ".join(have + [handle])}})
    return out


BACKUP_FORMAT = "pcrm-backup"


def parse_backup(body):
    """The records of a backup file, checked; raises ValueError with a message for the page."""
    try:
        root = json.loads(body)
    except ValueError:
        raise ValueError("This is not a PCRM backup.")
    if not isinstance(root, dict) or root.get("format") != BACKUP_FORMAT:
        if isinstance(root, dict) and "people" in root and "exportedAt" in root:
            raise ValueError("This is an export from an older version, which cannot be restored. Make a new backup.")
        raise ValueError("This is not a PCRM backup.")
    if not isinstance(root.get("version"), int) or root["version"] > 1:
        raise ValueError("This backup is from a newer version of PCRM. Update this program first.")
    records = root.get("records")
    if not isinstance(records, list):
        raise ValueError("This backup has no records in it.")
    ops = []
    for r in records:
        if not (isinstance(r, dict) and isinstance(r.get("ts"), int) and not isinstance(r.get("ts"), bool) and isinstance(r.get("dev"), str)
                and len(r["dev"]) <= 64 and isinstance(r.get("id"), str) and RECORD_ID.fullmatch(r["id"])):
            continue
        f = r.get("f") or {}
        if not isinstance(f, dict) or not all(isinstance(k, str) and (v is None or isinstance(v, (str, int, bool, float))) for k, v in f.items()):
            continue
        op = {"ts": r["ts"], "dev": r["dev"], "id": r["id"]}
        if r.get("del") is True:
            op["del"] = True
        if f:
            op["f"] = f
        ops.append(op)
    return ops


class Handler(BaseHTTPRequestHandler):
    state: State = None
    allowed_hosts = set()

    def log_message(self, *args):
        pass

    def send(self, code, body, ctype="application/json", cache="no-store"):
        data = body if isinstance(body, bytes) else json.dumps(body, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", ctype + ("; charset=utf-8" if "json" in ctype or "html" in ctype else ""))
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", cache)
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers()
        self.wfile.write(data)

    def local(self):
        # Only answer requests addressed to this computer by its local name, so no web page can reach the data.
        if self.headers.get("Host") not in self.allowed_hosts:
            self.send(403, {"error": "forbidden"})
            return False
        return True

    def do_GET(self):
        if not self.local():
            return
        path, _, query = self.path.partition("?")
        if path == "/":
            self.send(200, (HERE / "index.html").read_bytes(), "text/html")
        elif path == "/api/state":
            self.send(200, self.state.view())
        elif path == "/api/photo":
            # The URL carries the photo's fingerprint, so a browser may keep it until the photo changes.
            m = re.fullmatch(r"person=(p:[A-Za-z0-9_\-]{1,80})&v=[0-9a-f]{12}", query.replace("%3A", ":"))
            data = self.state.photo(m.group(1)) if m else None
            if data:
                self.send(200, data, "image/jpeg", "private, max-age=31536000, immutable")
            else:
                self.send(404, {"error": "no photo"})
        elif path == "/api/backup":
            data = self.state.backup()
            self.send_response(200)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Disposition", f'attachment; filename="pcrm-backup-{dt.date.today().isoformat()}.json"')
            self.send_header("Content-Length", str(len(data)))
            self.send_header("Cache-Control", "no-store")
            self.send_header("X-Content-Type-Options", "nosniff")
            self.end_headers()
            self.wfile.write(data)
        elif path == "/api/history":
            m = re.fullmatch(r"person=(p:[A-Za-z0-9_\-]{1,80})", query.replace("%3A", ":"))
            self.send(200, self.state.history(m.group(1)) if m else [])
        else:
            self.send(404, {"error": "not found"})

    def do_POST(self):
        if not self.local():
            return
        origin = self.headers.get("Origin")
        if origin is not None and origin.split("://")[-1] not in self.allowed_hosts:
            return self.send(403, {"error": "forbidden"})
        if self.path not in ("/api/ops", "/api/restore") or "application/json" not in (self.headers.get("Content-Type") or ""):
            return self.send(404, {"error": "not found"})
        if self.path == "/api/restore":
            try:
                length = int(self.headers.get("Content-Length") or 0)
                if length > 200_000_000:
                    raise ValueError("That file is too large to be a backup.")
                n = self.state.restore(parse_backup(self.rfile.read(length)))
                return self.send(200, {"restored": n})
            except ValueError as e:
                return self.send(400, {"error": str(e)})
            except (OSError, RuntimeError) as e:
                return self.send(500, {"error": "Could not save: " + str(e)})
        try:
            length = int(self.headers.get("Content-Length") or 0)
            if length > 2_000_000:
                raise ValueError("too large")
            body = json.loads(self.rfile.read(length))
            with self.state.lock:
                self.state.reload()
                self.state.write(check(self.state, body.get("ops")))
            self.send(200, self.state.view())
        except (ValueError, AttributeError, KeyError, TypeError) as e:
            self.send(400, {"error": str(e)})
        except (OSError, RuntimeError) as e:
            self.send(500, {"error": "Could not save: " + str(e)})


_accent = {"sig": None, "hex": None, "icon": False, "gen": 0}

# The app's mark, as on Android: a queue, the person at the front largest, on the desktop's accent colour.
MARK_SVG = ('<svg xmlns="http://www.w3.org/2000/svg" viewBox="18 18 72 72"><circle cx="54" cy="54" r="36" fill="{}"/>'
            '<circle cx="40" cy="54" r="13" fill="#FFFFFF"/><circle cx="63" cy="54" r="8" fill="#FFFFFF" fill-opacity="0.8"/>'
            '<circle cx="79" cy="54" r="5" fill="#FFFFFF" fill-opacity="0.6"/></svg>\n')
ICON_NAME = "dev.pcrm.Control"


def user_icon_path():
    data = Path(os.environ.get("XDG_DATA_HOME") or Path.home() / ".local" / "share")
    return data / "icons" / "hicolor" / "scalable" / "apps" / (ICON_NAME + ".svg")


def write_user_icon(hex_):
    """Puts the app icon in the accent colour in the user's own icon folder, where it takes the place of the
    packaged blue one in the launcher and the panel. With no accent known, the packaged one is used again."""
    path = user_icon_path()
    try:
        if hex_ is None:
            if path.exists():
                path.unlink()
        else:
            svg = MARK_SVG.format(hex_)
            if path.exists() and path.read_text() == svg:
                return
            path.parent.mkdir(parents=True, exist_ok=True)
            tmp = path.with_suffix(".tmp")
            tmp.write_text(svg)
            tmp.replace(path)
        # Plasma notices new icons when the theme folder's time changes.
        os.utime(path.parents[2])
    except OSError:
        pass


def desktop_accent():
    """The desktop's accent colour as #rrggbb, or None. Asks the settings portal (KDE Plasma 6, GNOME 47+), else reads
    kdeglobals. Asked again only when kdeglobals changes or the portal says the accent changed (see watch_accent)."""
    cfg = kdeglobals()
    try:
        sig = (cfg.stat().st_mtime_ns, _accent["gen"])
    except OSError:
        sig = (0, _accent["gen"])
    if sig == _accent["sig"]:
        return _accent["hex"]
    rgb = None
    try:
        p = subprocess.run(["gdbus", "call", "--session", "--dest", "org.freedesktop.portal.Desktop", "--object-path", "/org/freedesktop/portal/desktop",
                            "--method", "org.freedesktop.portal.Settings.Read", "org.freedesktop.appearance", "accent-color"],
                           capture_output=True, text=True, timeout=3)
        nums = [float(x) for x in re.findall(r"-?\d+(?:\.\d+)?(?:e-?\d+)?", p.stdout)] if p.returncode == 0 else []
        if len(nums) == 3 and all(0 <= x <= 1 for x in nums):
            rgb = [round(x * 255) for x in nums]
    except (OSError, subprocess.TimeoutExpired):
        pass
    if rgb is None:
        try:
            group, found = None, {}
            for line in cfg.read_text(errors="replace").splitlines():
                if line.startswith("["):
                    group = line.strip()
                elif "=" in line:
                    k, v = line.split("=", 1)
                    found.setdefault((group, k.strip()), v.strip())
            for key in (("[General]", "AccentColor"), ("[Colors:Selection]", "BackgroundNormal")):
                parts = found.get(key, "").split(",")
                if len(parts) >= 3 and all(x.strip().isdigit() for x in parts[:3]):
                    rgb = [min(255, int(x)) for x in parts[:3]]
                    break
        except OSError:
            pass
    hex_ = ("#%02x%02x%02x" % tuple(rgb)) if rgb else None
    if _accent["icon"] and (hex_ != _accent["hex"] or _accent["sig"] is None):
        write_user_icon(hex_)
    _accent["sig"], _accent["hex"] = sig, hex_
    return _accent["hex"]


def kdeglobals():
    return Path(os.environ.get("XDG_CONFIG_HOME") or Path.home() / ".config") / "kdeglobals"


def watch_accent():
    """Keeps the accent (and the icon drawn in it) current while the program runs, also with no page open. Listens to
    the settings portal's SettingChanged signal; where gdbus is missing or the portal ends, checks kdeglobals' time
    every few seconds instead, which costs one stat."""
    def changed():
        _accent["gen"] += 1
        desktop_accent()
    try:
        mon = subprocess.Popen(["gdbus", "monitor", "--session", "--dest", "org.freedesktop.portal.Desktop",
                                "--object-path", "/org/freedesktop/portal/desktop"],
                               stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True)
        for line in mon.stdout:
            if "SettingChanged" in line and "accent-color" in line:
                changed()
    except OSError:
        pass
    last = None
    while True:
        try:
            m = kdeglobals().stat().st_mtime_ns
        except OSError:
            m = None
        if m != last:
            last = m
            desktop_accent()
        time.sleep(5)


def follow_accent_icon():
    """From now on, keep the app icon in the accent colour (the program and the PCRM window; not the tests)."""
    _accent["icon"] = True
    _accent["sig"] = None
    desktop_accent()


_photo_tags = {}


def photo_tag(data):
    """A short fingerprint of a contact photo the phone sent (a small base64 JPEG), or None if it is not one."""
    if not isinstance(data, str) or not 100 < len(data) < 90_000:
        return None
    if data not in _photo_tags:
        try:
            ok = base64.b64decode(data, validate=True)[:3] == b"\xff\xd8\xff"
        except ValueError:
            ok = False
        if len(_photo_tags) > 5000:
            _photo_tags.clear()
        _photo_tags[data] = hashlib.sha256(data.encode()).hexdigest()[:12] if ok else None
    return _photo_tags[data]


def keyring(action, repo, secret=None):
    """The desktop's password store (GNOME Keyring or KWallet through secret-tool), if there is one."""
    try:
        p = subprocess.run(["secret-tool", action] + (["--label", "PCRM sync passphrase"] if action == "store" else []) + ["service", "pcrm-sync", "repo", repo],
                           input=secret, capture_output=True, text=True, timeout=30)
        return p.stdout if p.returncode == 0 else None
    except (OSError, subprocess.TimeoutExpired):
        return None


NEEDS_PASSPHRASE = 78  # the service unit does not restart on this exit status


def open_github(repo, forget=False):
    repo = repo.strip().removeprefix("https://github.com/").removesuffix(".git").strip("/")
    if not re.fullmatch(r"[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}", repo):
        sys.exit("Write the repository as owner/name.")
    if forget:
        keyring("clear", repo)
    clone = Path(os.environ.get("XDG_DATA_HOME", str(Path.home() / ".local" / "share"))) / "pcrm" / "github" / repo.lower().replace("/", "--")
    stored = keyring("lookup", repo)
    if not stored and not sys.stdin.isatty():
        # Started at login with no one to type it: say so once instead of restarting over and over.
        print(f"No passphrase stored for {repo}. Open PCRM from the applications menu and choose Enter passphrase,"
              f" or run: pcrm-desktop --github {repo} --setup", file=sys.stderr, flush=True)
        sys.exit(NEEDS_PASSPHRASE)
    passphrase = stored or getpass.getpass(f"Passphrase for {repo} (the same one as on the phone): ")
    if len(passphrase) < 8:
        sys.exit("Use a passphrase of at least 8 characters.")
    print("Preparing the key and fetching from GitHub...", flush=True)
    github = GitHub(repo, master_key(passphrase, repo), clone)
    try:
        github.prepare()
        github.changes()
    except WrongPassphrase as e:
        if stored:
            keyring("clear", repo)
        sys.exit(str(e) + " Start again to enter it.")
    except RuntimeError as e:
        sys.exit(f"Could not reach {repo} with git: {e}\nCheck that 'git clone https://github.com/{repo}.git' works in a terminal.")
    if not stored:
        if not github.names() and getpass.getpass("The repository has no PCRM files yet. Passphrase again, to be sure: ") != passphrase:
            sys.exit("The two did not match.")
        if keyring("store", repo, passphrase) is None:
            print("No password store found; the passphrase will be asked each time.")
    return github


def main():
    ap = argparse.ArgumentParser(description="PCRM desktop: browse and edit your personal CRM, synced with the phone through a shared folder.")
    ap.add_argument("--folder", default=os.environ.get("PCRM_FOLDER", str(Path.home() / "Sync" / "pcrm")),
                    help="the folder Syncthing shares with the phone (default: ~/Sync/pcrm)")
    ap.add_argument("--github", metavar="OWNER/NAME", default=os.environ.get("PCRM_GITHUB"),
                    help="also sync through this private GitHub repository; changes are encrypted with a passphrase you choose")
    ap.add_argument("--forget-passphrase", action="store_true", help="remove the stored passphrase for --github and ask again")
    ap.add_argument("--port", type=int, default=8765)
    ap.add_argument("--no-browser", action="store_true", help="do not open the page automatically")
    ap.add_argument("--setup", action="store_true", help="with --github: ask for the passphrase, check it, store it, then exit")
    args = ap.parse_args()
    if args.setup:
        if not args.github:
            sys.exit("--setup needs --github OWNER/NAME.")
        open_github(args.github, forget=True)
        print("Passphrase checked and stored. PCRM can now start by itself; this window can be closed.")
        return

    folder = Path(args.folder).expanduser()
    folder.mkdir(parents=True, exist_ok=True)
    follow_accent_icon()

    threading.Thread(target=watch_accent, daemon=True).start()
    github = open_github(args.github, args.forget_passphrase) if args.github else None
    Handler.state = State(folder, github)
    if github:
        Handler.state.backfill()
        threading.Thread(target=github.loop, daemon=True).start()
        github.wake.set()
    Handler.allowed_hosts = {f"127.0.0.1:{args.port}", f"localhost:{args.port}"}
    server = ThreadingHTTPServer(("127.0.0.1", args.port), Handler)
    url = f"http://127.0.0.1:{args.port}/"
    print(f"PCRM desktop on {url}\nSync folder: {folder}" + (f"\nGitHub: {args.github} (encrypted)" if github else "") + "\nCtrl+C to stop.", flush=True)
    if not args.no_browser:
        threading.Timer(0.5, lambda: webbrowser.open(url)).start()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
