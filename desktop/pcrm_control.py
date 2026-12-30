#!/usr/bin/env python3
"""A small window to turn the PCRM desktop web app on or off, in Qt Quick with material-3-expressive-qt (M3E).

The web app runs as a systemd user service (pcrm-desktop.service), which the package enables so it starts at login.
This window only talks to systemctl --user, edits ~/.config/pcrm/desktop.env (the GitHub repository and sync
folder), and opens a terminal when the passphrase has to be typed. It never sees or stores the passphrase.

The page is control/Main.qml; this file is the backend it calls, and builds the colour scheme from the desktop's
accent the same way the web page does.
"""
import json
import math
import os
import re
import shlex
import shutil
import subprocess
import sys
import webbrowser
from pathlib import Path

from PySide6.QtCore import Property, QObject, QTimer, QUrl, Signal, Slot
from PySide6.QtGui import QGuiApplication, QIcon
from PySide6.QtQml import QQmlApplicationEngine

HERE = Path(__file__).resolve().parent
UNIT = "pcrm-desktop.service"
URL = "http://127.0.0.1:8765/"
CONFIG = Path(os.environ.get("XDG_CONFIG_HOME") or Path.home() / ".config")
ENV = CONFIG / "pcrm" / "desktop.env"
OLD_UNIT = CONFIG / "systemd" / "user" / UNIT  # a hand-copied unit from before the package; it hides the installed one
NEEDS_PASSPHRASE = 78
REPO = re.compile(r"[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}")


def systemctl(*args):
    p = subprocess.run(["systemctl", "--user", *args], capture_output=True, text=True)
    return p.returncode, (p.stdout + p.stderr).strip()


def read_env():
    env = {}
    try:
        for line in ENV.read_text().splitlines():
            if "=" in line and not line.lstrip().startswith("#"):
                k, v = line.split("=", 1)
                env[k.strip()] = v.strip().strip('"')
    except FileNotFoundError:
        pass
    return env


def write_env(github, folder):
    ENV.parent.mkdir(parents=True, exist_ok=True)
    lines = ["# Written by the PCRM window. Read by pcrm-desktop.service."]
    if github:
        lines.append(f"PCRM_GITHUB={github}")
    if folder:
        lines.append(f"PCRM_FOLDER={folder}")
    ENV.write_text("\n".join(lines) + "\n")


def old_unit_repo():
    """The --github value of a hand-copied unit if one is installed ("" without one), or None when there is none."""
    try:
        m = re.search(r"--github\s+(\S+)", OLD_UNIT.read_text())
        return m.group(1) if m else ""
    except FileNotFoundError:
        return None


def terminal(cmd):
    """Run cmd in a terminal window the user can type into."""
    for term, flag in (("konsole", ["--hold", "-e"]), ("gnome-terminal", ["--"]), ("xterm", ["-hold", "-e"])):
        if shutil.which(term):
            subprocess.Popen([term, *flag, *cmd])
            return True
    return False


# ---- Colour: the web page's scheme() (index.html), in Python, as M3E's JSON roles ----

def _oklch(hex_):
    r, g, b = (int(hex_[i:i + 2], 16) / 255 for i in (1, 3, 5))
    lin = [c / 12.92 if c <= .04045 else ((c + .055) / 1.055) ** 2.4 for c in (r, g, b)]
    l, m, s = (math.copysign(abs(v) ** (1 / 3), v) for v in (
        .4122214708 * lin[0] + .5363325363 * lin[1] + .0514459929 * lin[2],
        .2119034982 * lin[0] + .6806995451 * lin[1] + .1073969566 * lin[2],
        .0883024619 * lin[0] + .2817188376 * lin[1] + .6299787005 * lin[2]))
    a = 1.9779984951 * l - 2.4285922050 * m + .4505937099 * s
    b_ = .0259040371 * l + .7827717662 * m - .8086757660 * s
    return math.hypot(a, b_), (math.degrees(math.atan2(b_, a)) + 360) % 360


def _hex(L, C, h):
    a, b = C * math.cos(math.radians(h)), C * math.sin(math.radians(h))
    l_, m_, s_ = (L + .3963377774 * a + .2158037573 * b) ** 3, (L - .1055613458 * a - .0638541728 * b) ** 3, (L - .0894841775 * a - 1.2914855480 * b) ** 3
    rgb = (4.0767416621 * l_ - 3.3077115913 * m_ + .2309699292 * s_,
           -1.2684380046 * l_ + 2.6097574011 * m_ - .3413193965 * s_,
           -.0041960863 * l_ - .7034186147 * m_ + 1.7076147010 * s_)
    out = [12.92 * c if c <= .0031308 else 1.055 * c ** (1 / 2.4) - .055 for c in rgb]
    return "#ff" + "".join(f"{round(max(0, min(1, c)) * 255):02x}" for c in out)


ROLES = ("primary onPrimary primaryContainer onPrimaryContainer secondary onSecondary secondaryContainer onSecondaryContainer "
         "tertiary onTertiary tertiaryContainer onTertiaryContainer error onError errorContainer onErrorContainer surface onSurface "
         "onSurfaceVariant surfaceContainerLowest surfaceContainerLow surfaceContainer surfaceContainerHigh surfaceContainerHighest "
         "inverseSurface onInverseSurface inversePrimary outline outlineVariant").split()


def scheme(seed, dark):
    C, h = _oklch(seed if re.fullmatch(r"#[0-9a-fA-F]{6}", seed or "") else "#3b5ba9")
    pc = min(.16, max(.05, C * 1.2))

    def tone(hue, c):
        def t(x):
            L = (x / 903.3) ** (1 / 3) if x <= 8 else (x + 16) / 116
            return _hex(L, min(c, .4 * min(L, 1 - L)), hue)
        return t
    P, S, T, E, N, V = tone(h, pc), tone(h, pc * .35), tone((h + 60) % 360, pc * .6), tone(27, .2), tone(h, .008), tone(h, .02)
    vals = ([P(80), P(20), P(30), P(90), S(80), S(20), S(30), S(90), T(80), T(20), T(30), T(90), E(80), E(20), E(30), E(90),
             N(6), N(90), V(80), N(4), N(10), N(12), N(17), N(22), N(90), N(20), P(40), V(60), V(30)] if dark else
            [P(40), P(100), P(90), P(30), S(40), S(100), S(90), S(30), T(40), T(100), T(90), T(30), E(40), E(100), E(90), E(30),
             N(98), N(10), V(30), N(100), N(96), N(94), N(92), N(90), N(20), N(95), P(80), V(50), V(80)])
    return dict(zip(ROLES, vals))


def accent():
    try:
        if str(HERE) not in sys.path:
            sys.path.insert(0, str(HERE))
        from pcrm_desktop import desktop_accent
        return desktop_accent()
    except Exception:
        return None


def mark_icon(hex_):
    """The app's mark on the accent colour, for the window and the panel; the packaged icon when no accent is known."""
    if not hex_:
        return QIcon.fromTheme("dev.pcrm.Control")
    from PySide6.QtCore import QByteArray, Qt
    from PySide6.QtGui import QImage, QPainter, QPixmap
    from PySide6.QtSvg import QSvgRenderer
    from pcrm_desktop import MARK_SVG  # importable once accent() has found the accent
    svg = QSvgRenderer(QByteArray(MARK_SVG.format(hex_).encode()))
    icon = QIcon()
    for size in (16, 22, 32, 48, 64, 128, 256):
        img = QImage(size, size, QImage.Format.Format_ARGB32_Premultiplied)
        img.fill(Qt.GlobalColor.transparent)
        p = QPainter(img)
        svg.render(p)
        p.end()
        icon.addPixmap(QPixmap.fromImage(img))
    return icon


class Backend(QObject):
    changed = Signal()
    schemeChanged = Signal()

    def __init__(self, app):
        super().__init__()
        self._app = app
        self._s = {}
        env = read_env()
        self._repo = env.get("PCRM_GITHUB") or old_unit_repo() or ""
        self._folder = env.get("PCRM_FOLDER", "")
        self._accent = None
        self._scheme = ""
        self._timer = QTimer(self, interval=2000, timeout=self.refresh)
        self._timer.start()
        app.styleHints().colorSchemeChanged.connect(lambda *_: self.recolour())
        self.refresh()

    # ---- state for the page ----
    def _get(self, k, d=""):
        return self._s.get(k, d)

    @Property(str, notify=changed)
    def state(self):
        """off, starting, on, passphrase, failed or missing."""
        s = self._s
        if s.get("LoadState") == "not-found":
            return "missing"
        a = s.get("ActiveState")
        if a == "active":
            return "on"
        if a in ("activating", "reloading"):
            return "starting"
        if s.get("ExecMainStatus") == str(NEEDS_PASSPHRASE):
            return "passphrase"
        return "failed" if a == "failed" else "off"

    @Property(bool, notify=changed)
    def autostart(self):
        return self._get("UnitFileState") in ("enabled", "enabled-runtime")

    @Property(str, notify=changed)
    def repo(self):
        return self._repo

    @Property(str, notify=changed)
    def folder(self):
        return self._folder

    @Property(str, constant=True)
    def defaultFolder(self):
        return str(Path.home() / "Sync" / "pcrm")

    @Property(str, constant=True)
    def url(self):
        return URL

    @Property(str, notify=changed)
    def oldUnit(self):
        """The hand-copied unit's path while one hides the installed unit, else ""."""
        return str(OLD_UNIT) if old_unit_repo() is not None else ""

    @Property(str, notify=schemeChanged)
    def schemeJson(self):
        return self._scheme

    @Slot()
    def refresh(self):
        _, out = systemctl("show", UNIT, "-p", "ActiveState,SubState,UnitFileState,ExecMainStatus,LoadState")
        s = dict(line.split("=", 1) for line in out.splitlines() if "=" in line)
        if s != self._s:
            self._s = s
            self.changed.emit()
        a = accent()
        if a != self._accent or not self._scheme:
            self._accent = a
            self.recolour()
            self._app.setWindowIcon(mark_icon(a))

    def recolour(self):
        from PySide6.QtCore import Qt
        dark = self._app.styleHints().colorScheme() == Qt.ColorScheme.Dark
        self._scheme = json.dumps(scheme(self._accent, dark))
        self.schemeChanged.emit()

    # ---- actions ----
    @Slot(bool, result=str)
    def setRunning(self, on):
        if on:
            systemctl("reset-failed", UNIT)
        rc, out = systemctl("start" if on else "stop", UNIT)
        self.refresh()
        return out if rc else ""

    @Slot(bool, result=str)
    def setAutostart(self, on):
        rc, out = systemctl("enable" if on else "disable", UNIT)
        self.refresh()
        return out if rc else ""

    @Slot(str, str, result=str)
    def save(self, repo, folder):
        repo = repo.strip().removeprefix("https://github.com/").removesuffix(".git").strip("/")
        if repo and not REPO.fullmatch(repo):
            return "Write the repository as owner/name."
        folder = folder.strip().removeprefix("file://")
        if "\n" in folder or "\r" in folder:
            return "The folder cannot contain a line break."
        self._repo, self._folder = repo, folder
        write_env(repo, folder)
        systemctl("reset-failed", UNIT)
        rc, out = systemctl("restart", UNIT)
        self.changed.emit()
        self.refresh()
        return out if rc else ""

    @Slot(str, result=str)
    def passphrase(self, repo):
        repo = repo.strip()
        if not REPO.fullmatch(repo):
            return "Write the repository as owner/name first."
        cmd = shlex.split(os.environ.get("PCRM_DESKTOP_CMD", "pcrm-desktop")) + ["--github", repo, "--setup"]
        script = f"{shlex.join(cmd)} && systemctl --user reset-failed {UNIT}; systemctl --user restart {UNIT}"
        if not terminal(["sh", "-c", script]):
            return "No terminal found. Run this yourself: " + shlex.join(cmd)
        return ""

    @Slot()
    def openApp(self):
        webbrowser.open(URL)

    @Slot(result=str)
    def log(self):
        p = subprocess.run(["journalctl", "--user", "-u", UNIT, "-n", "120", "--no-pager", "-o", "short"], capture_output=True, text=True)
        return (p.stdout or p.stderr or "Nothing logged yet.").strip()

    @Slot()
    def adoptOldUnit(self):
        repo = old_unit_repo() or ""
        if repo and not self._repo:
            self._repo = repo
        write_env(self._repo, self._folder)
        was_enabled = systemctl("is-enabled", UNIT)[1] == "enabled"
        systemctl("disable", "--now", UNIT)
        try:
            OLD_UNIT.rename(OLD_UNIT.with_name(UNIT + ".old"))
        except FileNotFoundError:
            pass
        systemctl("daemon-reload")
        if was_enabled:
            systemctl("enable", UNIT)
        systemctl("start", UNIT)
        self.changed.emit()
        self.refresh()


def main():
    os.environ.setdefault("QT_QUICK_CONTROLS_STYLE", "Basic")
    # rpmbuild sets every packaged file's mtime to the changelog date, and Qt's QML cache (~/.cache/pcrm-control)
    # trusts path + mtime, so after an upgrade the window kept running an old compiled Main.qml. The window is
    # small enough to compile at each start.
    os.environ.setdefault("QML_DISABLE_DISK_CACHE", "1")
    app = QGuiApplication(sys.argv)
    app.setApplicationName("pcrm-control")
    app.setApplicationDisplayName("PCRM")
    app.setDesktopFileName("dev.pcrm.Control")
    # The launcher's accent-coloured icon file is kept by the service; this window only shows the mark.
    app.setWindowIcon(mark_icon(accent()))
    backend = Backend(app)
    engine = QQmlApplicationEngine()
    engine.addImportPath(str(HERE / "control"))
    engine.rootContext().setContextProperty("Backend", backend)
    engine.load(QUrl.fromLocalFile(os.environ.get("PCRM_CONTROL_QML", str(HERE / "control" / "Main.qml"))))
    if not engine.rootObjects():
        sys.exit(1)
    sys.exit(app.exec())


if __name__ == "__main__":
    main()
