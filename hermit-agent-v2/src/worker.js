// ========== Linux worker (DESIGN.md §3) ==========
// Everything the worker runs lives inside hermitWorkerMain. script.js serialises it with
// Function.prototype.toString(), puts unkernel's SDK (converted to a classic script by
// build.py, it sets self.unkernel) in front of it and starts the result as a *classic*
// Blob-URL worker: Chromium refuses Blob module workers on file://. On the main thread
// this file only defines the function; it must not reference anything outside its body.
//
// The worker boots Linux (unkernel: the kernel compiled to WebAssembly, running unmodified
// aarch64 Alpine programs) from three images the page hands over as gzip + base64: the
// kernel, unkernel's Alpine base and our layer (Python, tools, libraries), which a setup
// step lays over /usr. /workspace is a MemoryFs: a file tree in this worker's memory that
// the guest mounts over 9p. The agent's code runs in one long-lived Python process, the
// driver (DRIVER_PY), fed one JSON line per step.
//
// Protocol with the main thread, as v1's (hermit-agent/src/worker.js): { id, op, ... } in,
// { id, ok, result } or { id, ok: false, error } out, and { id, live } with output while a
// run works. The guest can't reach this worker's JavaScript: its only channels are the
// devices given to it (the driver's pipes, the 9p file system, the PyPI routes). The
// listing and the changed files are read here, from the MemoryFs, never from the guest.
// The main thread still validates every message.
function hermitWorkerMain() {
    "use strict";
    const OUTPUT_HEAD_BYTES = 1 << 20;     // keep the first 1 MB of a step's output…
    const OUTPUT_TAIL_BYTES = 64 << 10;    // …and the last 64 KB
    const LIVE_BURST = 20;                 // live output messages per 100 ms (liveOutput)
    const INTERRUPT_GRACE_MS = 6000;       // after SIGINT, how long the step may take to stop (a shell step: its process group gets SIGTERM, SIGKILL 2 s later)
    const sdk = self.unkernel;
    let vm = null;
    let work = null;           // the MemoryFs at /workspace
    let driver = null;         // the running Python driver, or null (started on demand)
    let driverStarts = 0;
    let bootInfo = null;
    let baseline = {};         // path -> sha256 of the workspace the main thread knows about
    const hashes = new Map();  // "ino:version" -> sha256, so unchanged files aren't hashed again
    let netOpen = false;       // the PyPI routes answer only while a step may use the network
    let inRun = false;         // a step is running: its changes are the step's
    let changedTimer = null;   // guest changes outside a step (the terminal): tell the page
    let term = null;           // the user's terminal: { pty }
    let netAttempts = [];
    const consoleLines = [];   // the kernel's console (boot log), for the Linux panel
    const consoleDecoder = new TextDecoder();
    let consolePartial = "";
    function consoleText(bytes, text) {
        if (consoleLines.length >= 400) return;
        consolePartial += text !== undefined ? text : consoleDecoder.decode(bytes, { stream: true });
        const parts = consolePartial.split(/\r?\n/);
        consolePartial = parts.pop().slice(-300);
        // eslint-disable-next-line no-control-regex
        for (const l of parts) if (consoleLines.length < 400) consoleLines.push(l.replace(/\x1b\[[0-9;?]*[A-Za-z]/g, "").slice(0, 300));
    }

    // ---------- Images ----------
    async function inflate(b64) {
        let bytes;
        if (typeof Uint8Array.fromBase64 === "function") bytes = Uint8Array.fromBase64(b64);
        else {
            const bin = atob(b64);
            bytes = new Uint8Array(bin.length);
            for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
        }
        const stream = new Blob([bytes]).stream().pipeThrough(new DecompressionStream("gzip"));
        return new Uint8Array(await new Response(stream).arrayBuffer());
    }

    async function sha256Hex(bytes) {
        const d = new Uint8Array(await crypto.subtle.digest("SHA-256", bytes));
        let s = "";
        for (const b of d) s += b.toString(16).padStart(2, "0");
        return s;
    }

    // A read-only disk over bytes in this worker's memory.
    class BytesDisk {
        constructor(bytes) { this.bytes = bytes; this.size = bytes.length; this.readOnly = true; this.flags = 1; }
        read(off, views) {
            let at = off;
            for (const view of views) { view.set(this.bytes.subarray(at, at + view.length)); at += view.length; }
        }
        write() { throw new Error("read-only disk"); }
    }

    // ---------- The guest's setup and Python harness ----------
    // Run once, as root, before any program: our layer (the second disk, /dev/wdb) laid over
    // the base with overlayfs, with a writable tmpfs on top.
    const SETUP = [
        "set -e",
        "mkdir -p /opt/layer /run/ovl",
        "mount -t erofs -o ro /dev/wdb /opt/layer",
        "mount -t tmpfs tmpfs /run/ovl",
        // Each top-level folder the layer has (usr, etc, and bin and lib for packages that
        // still install there) over the base's; a base folder that is a link is covered by
        // its target. (Not cp: busybox's cp lacks the options, and failed silently.)
        "for d in usr etc bin sbin lib; do",
        "  [ -d /opt/layer/$d ] && [ ! -L /$d ] || continue",
        "  mkdir -p /run/ovl/$d/upper /run/ovl/$d/work",
        "  mount -t overlay overlay -o lowerdir=/opt/layer/$d:/$d,upperdir=/run/ovl/$d/upper,workdir=/run/ovl/$d/work /$d",
        "done",
        "mkdir -p /tmp && chmod 1777 /tmp",
        "uname -sr",
    ].join("\n");

    // matplotlib draws off-screen (v1 DESIGN §8): Agg whose show() hands every open figure to
    // the driver, which saves it under figures/ for the step card.
    // The terminal's shell (bash on a pty, as the guest's user, in /workspace).
    const BASHRC = String.raw`
PS1='\[\e[1;32m\]\u@linux-in-a-tab\[\e[0m\]:\[\e[1;34m\]\w\[\e[0m\]\$ '
alias ls='ls --color=auto'
alias ll='ls -la'
export LANG=C.UTF-8 MPLCONFIGDIR=/tmp/matplotlib PYTHONDONTWRITEBYTECODE=1 PYTHONPATH=/workspace
export GIT_AUTHOR_NAME="HermitUI user" GIT_AUTHOR_EMAIL=user@hermit.invalid GIT_COMMITTER_NAME="HermitUI user" GIT_COMMITTER_EMAIL=user@hermit.invalid
cd /workspace 2>/dev/null
`;

    const INLINE_BACKEND_PY = `
from matplotlib.backends.backend_agg import FigureCanvasAgg as FigureCanvas  # noqa: F401
import hermit_figures

def show(*args, **kwargs):
    hermit_figures.capture("show")
`;

    // The driver. Its protocol (JSON lines) goes over a private copy of its stdout; fds 1
    // and 2 become one pipe that a thread forwards as {"live": text}, so whatever the step
    // writes (print, a traceback, a subprocess's output) arrives in order. At the end of a
    // step a random marker goes down that pipe: when the thread reads it, all output has
    // been forwarded. Its stdin is the request pipe, kept as a private copy too: fd 0
    // becomes /dev/null, so input() and a subprocess read end-of-file instead of requests.
    // Agent code could find the private copies under /proc/self/fd and write a fake answer;
    // that ends its own step early with output it chose, no more than a print can do: the
    // files are read outside the guest.
    const DRIVER_PY = String.raw`
import codecs, hashlib, importlib, io, json, linecache, os, signal, subprocess, sys, threading, traceback, types

# SIGINT (the worker's timeout) counts only while a step's code runs: ignored in between,
# so one that arrives as a step ends can't break the answer or the next step.
signal.signal(signal.SIGINT, signal.SIG_IGN)

_PIN = os.fdopen(os.dup(0), "r", encoding="utf-8")
_PROTO = os.fdopen(os.dup(1), "w", encoding="utf-8")
_null = os.open("/dev/null", os.O_RDONLY)
os.dup2(_null, 0)
os.close(_null)
_r, _w = os.pipe()
os.dup2(_w, 1)
os.dup2(_w, 2)
os.close(_w)
sys.stdin = open(os.devnull)
sys.stdout = io.TextIOWrapper(io.FileIO(1, "w", closefd=False), encoding="utf-8", errors="replace", line_buffering=True, write_through=True)
sys.stderr = io.TextIOWrapper(io.FileIO(2, "w", closefd=False), encoding="utf-8", errors="replace", line_buffering=True, write_through=True)
sys.__stdout__, sys.__stderr__, sys.__stdin__ = sys.stdout, sys.stderr, sys.stdin

_lock = threading.Lock()
def _send(obj):
    line = json.dumps(obj) + "\n"
    with _lock:
        _PROTO.write(line)
        _PROTO.flush()

_MARK = os.urandom(16).hex().encode()
_drained = threading.Event()

def _pump():
    dec = codecs.getincrementaldecoder("utf-8")("replace")
    carry = b""
    while True:
        data = os.read(_r, 65536)
        if not data:
            return
        buf = carry + data
        carry = b""
        while True:
            i = buf.find(_MARK)
            if i < 0:
                break
            text = dec.decode(buf[:i], final=True)
            if text:
                _send({"live": text})
            _drained.set()
            buf = buf[i + len(_MARK):]
        # Hold back only a tail that could be the start of the marker.
        for k in range(min(len(_MARK) - 1, len(buf)), 0, -1):
            if _MARK.startswith(buf[-k:]):
                buf, carry = buf[:-k], buf[-k:]
                break
        text = dec.decode(buf)
        if text:
            _send({"live": text})

threading.Thread(target=_pump, daemon=True).start()

def _drain():
    try:
        sys.stdout.flush()
        sys.stderr.flush()
    except Exception:
        pass
    _drained.clear()
    os.write(1, _MARK)
    _drained.wait(5)

os.chdir("/workspace")
sys.path.insert(0, "/workspace")
sys.path.append("/opt/hermit")
os.environ["MPLBACKEND"] = "module://hermit_inline"

# ---- Figures (v1 DESIGN §8): plt.show(), and figures still open when a step ends, are
# saved as figures/step-N-k.png and closed. A figure the agent saved itself isn't saved twice.
_fig = {"step": 0, "count": 0, "saved": [], "errors": []}

def _fig_has_content(fig):
    return bool(fig.axes or fig.texts or fig.images or fig.lines or fig.patches or fig.artists)

def _capture(reason):
    plt = sys.modules.get("matplotlib.pyplot")
    if plt is None:
        return
    from matplotlib._pylab_helpers import Gcf
    for manager in list(Gcf.get_all_fig_managers()):
        fig = manager.canvas.figure
        try:
            if not getattr(fig, "_hermit_saved", False) and _fig_has_content(fig):
                _fig["count"] += 1
                path = "figures/step-%d-%d.png" % (_fig["step"], _fig["count"])
                os.makedirs("/workspace/figures", exist_ok=True)
                fig.savefig("/workspace/" + path, format="png")
                w, h = fig.canvas.get_width_height()
                _fig["saved"].append({"path": path, "width": int(w), "height": int(h), "how": reason})
        except Exception as e:
            _fig["errors"].append("%s: %s" % (type(e).__name__, str(e)[:300]))
        finally:
            plt.close(fig)

_figmod = types.ModuleType("hermit_figures")
_figmod.capture = _capture
sys.modules["hermit_figures"] = _figmod

def _patch_savefig(module):
    F = getattr(module, "Figure", None)
    if F is None or getattr(F.savefig, "_hermit", False):
        return
    import functools
    original = F.savefig
    # wraps: pyplot (3.10) checks that Figure.savefig's __qualname__ is "Figure.savefig".
    @functools.wraps(original)
    def savefig(self, *args, **kwargs):
        self._hermit_saved = True
        return original(self, *args, **kwargs)
    savefig._hermit = True
    F.savefig = savefig

class _FigureHook:
    def find_spec(self, name, path=None, target=None):
        if name != "matplotlib.figure":
            return None
        for finder in sys.meta_path:
            if finder is self or not hasattr(finder, "find_spec"):
                continue
            spec = finder.find_spec(name, path, target)
            if spec is not None:
                break
        else:
            return None
        original = spec.loader.exec_module
        def exec_module(module):
            original(module)
            _patch_savefig(module)
        spec.loader.exec_module = exec_module
        return spec

sys.meta_path.insert(0, _FigureHook())

def _forget_workspace_modules():
    # A module the agent edited must be re-read on the next import.
    for name, mod in list(sys.modules.items()):
        f = getattr(mod, "__file__", None) or ""
        if f.startswith("/workspace/"):
            del sys.modules[name]
    importlib.invalidate_caches()

def _format_error(e, code):
    # From the agent's own code onwards, not the driver's frames.
    tb = e.__traceback__
    while tb is not None and tb.tb_frame.f_code.co_filename != "<step>":
        tb = tb.tb_next
    if isinstance(e, SyntaxError) or tb is None:
        return "".join(traceback.format_exception_only(type(e), e)).rstrip()
    return "".join(traceback.format_exception(type(e), e, tb)).rstrip()

NS = {"__name__": "__main__", "__builtins__": __builtins__}

def _user_site():
    # pip installs into ~/.local; Python adds that folder to sys.path only if it existed
    # when Python started, so a package installed during the session is added here.
    import site
    us = site.getusersitepackages()
    if os.path.isdir(us) and us not in sys.path:
        site.addsitedir(us)
        importlib.invalidate_caches()

def _stop_group(proc):
    """SIGTERM to a shell step's process group, SIGKILL after 2 s for what's left."""
    import time
    for sig, grace in ((signal.SIGTERM, 2.0), (signal.SIGKILL, 1.0)):
        try:
            os.killpg(proc.pid, sig)
        except (ProcessLookupError, PermissionError):
            return
        end = time.time() + grace
        while time.time() < end:
            try:
                os.killpg(proc.pid, 0)
            except ProcessLookupError:
                proc.wait()
                return
            if proc.poll() is not None:
                try:
                    os.killpg(proc.pid, 0)
                except ProcessLookupError:
                    return
            time.sleep(0.1)
    try:
        proc.wait(timeout=1)
    except Exception:
        pass

def _run(req):
    code = req.get("code", "")
    _fig.update(step=int(req.get("step") or 0), count=0, saved=[], errors=[])
    ok, error, exit_code, interrupted = True, "", None, False
    try:
        _forget_workspace_modules()
        _user_site()
        signal.signal(signal.SIGINT, signal.default_int_handler)
        if req.get("lang") == "sh":
            # Its own process group: on the time limit the whole command stops, pipes and
            # background processes included, not only bash (orphans held ports and output).
            proc = subprocess.Popen(["/bin/bash", "-c", code], cwd="/workspace", start_new_session=True)
            try:
                exit_code = proc.wait()
            except KeyboardInterrupt:
                _stop_group(proc)
                raise
            ok = exit_code == 0
        else:
            linecache.cache["<step>"] = (len(code), None, code.splitlines(True), "<step>")
            exec(compile(code, "<step>", "exec"), NS)
    except SystemExit as e:
        if e.code not in (None, 0):
            ok, error = False, "SystemExit: %s" % (e.code,)
    except KeyboardInterrupt as e:
        ok, interrupted = False, True
        if req.get("lang") == "sh":
            error = ("The command ran longer than the step's time limit and was stopped, together with every process it started "
                     "(servers it started in the background too). The output up to then is above. Something probably waited "
                     "without a limit: a curl without --max-time, a loop without a bound, a request the server never answers.")
        else:
            error = _format_error(e, code)
    except BaseException as e:
        ok, error = False, _format_error(e, code)
    finally:
        signal.signal(signal.SIGINT, signal.SIG_IGN)
    try:
        _capture("end")
    except Exception as e:
        _fig["errors"].append("%s: %s" % (type(e).__name__, str(e)[:300]))
    try:
        os.chdir("/workspace")
    except OSError:
        pass
    try:
        _user_site()
    except Exception:
        pass
    _drain()
    return {"ok": ok, "error": error, "exit": exit_code, "interrupted": interrupted, "figures": _fig["saved"], "figureErrors": _fig["errors"]}

def _warm(req):
    # EXTRAS.md §7: import big libraries ahead of the first step that needs them, without
    # binding any name in the agent's namespace (sys.modules keeps them). A step that
    # arrives meanwhile waits for it; it would have paid the import anyway.
    done, failed = [], []
    for name in req.get("modules") or []:
        try:
            importlib.import_module(str(name))
            done.append(name)
        except BaseException as e:
            failed.append("%s: %s" % (name, type(e).__name__))
    try:
        plt = sys.modules.get("matplotlib.pyplot")
        if plt is not None:
            plt.close("all")
    except Exception:
        pass
    return {"done": done, "failed": failed}

def _check(req):
    import warnings
    out = {}
    for path, src in (req.get("sources") or {}).items():
        try:
            with warnings.catch_warnings():
                warnings.simplefilter("ignore")
                compile(src, path, "exec", dont_inherit=True)
            out[path] = None
        except SyntaxError as e:
            out[path] = {"line": e.lineno or 0, "col": e.offset or 0, "error": type(e).__name__ + ": " + str(e.msg), "text": (e.text or "").rstrip()[:200]}
        except (ValueError, TypeError) as e:
            out[path] = {"line": 0, "col": 0, "error": type(e).__name__ + ": " + str(e), "text": ""}
    return {"results": out}

import platform
_send({"ready": {"python": platform.python_version(), "kernel": platform.system() + " " + platform.release(), "machine": platform.machine()}})
for line in _PIN:
    try:
        req = json.loads(line)
    except ValueError:
        continue
    op = req.get("op")
    result = _run(req) if op == "run" else _check(req) if op == "check" else _warm(req) if op == "warm" else {"error": "unknown op"}
    _send({"done": result})
`;

    // ---------- Network: PyPI only, and only when the step may use it ----------
    // Plain HTTP to two names, answered with this worker's fetch() over HTTPS (the SDK's
    // fetchRoutes). Any other name doesn't resolve in the guest. The index's file links are
    // rewritten to the second name, so pip needs neither TLS nor a third host. fetch() has
    // undone any Content-Encoding, so each answer is rebuilt with its type and bytes only
    // (the upstream Content-Length would truncate it). From the spike.
    function pypiRoutes() {
        const relay = async (base, req, rewrite) => {
            const url = new URL(req.url);
            if (!netOpen) {
                if (netAttempts.length < 50) netAttempts.push("PyPI " + (base + url.pathname).slice(0, 200));
                return new Response("Network access is blocked for this step (HermitUI Agent v2).\n", { status: 403, headers: { "Content-Type": "text/plain" } });
            }
            const r = await fetch(base + url.pathname + url.search, { headers: { Accept: req.headers.get("Accept") || "*/*" } });
            const type = r.headers.get("Content-Type") || "application/octet-stream";
            const body = rewrite && /html|json/.test(type)
                ? new TextEncoder().encode((await r.text()).replaceAll("https://files.pythonhosted.org/", "http://files/"))
                : new Uint8Array(await r.arrayBuffer());
            return new Response(body, { status: r.status, headers: { "Content-Type": type, "Content-Length": String(body.length) } });
        };
        return {
            pypi: (req) => relay("https://pypi.org", req, true),
            files: (req) => relay("https://files.pythonhosted.org", req, false),
        };
    }

    // ---------- The driver process ----------
    async function startDriver() {
        const proc = await vm.spawn("python3", ["-u", "/opt/hermit/driver.py"], {
            pty: false, cwd: "/workspace",
            env: {
                // PYTHONPATH (EXTRAS.md §6): a script run from the shell imports the workspace's
                // packages as run_python does, wherever the script itself lives.
                PYTHONDONTWRITEBYTECODE: "1", MPLCONFIGDIR: "/tmp/matplotlib", LANG: "C.UTF-8", PYTHONPATH: "/workspace",
                GIT_AUTHOR_NAME: "HermitUI Agent", GIT_AUTHOR_EMAIL: "agent@hermit.invalid",
                GIT_COMMITTER_NAME: "HermitUI Agent", GIT_COMMITTER_EMAIL: "agent@hermit.invalid",
            },
        });
        driverStarts++;
        const d = { proc, stdin: proc.stdin.getWriter(), pending: null, dead: false, stderr: "", ready: null, queue: Promise.resolve() };
        const lines = proc.stdout.pipeThrough(new TextDecoderStream()).getReader();
        let readyResolve, readyReject;
        d.ready = new Promise((res, rej) => { readyResolve = res; readyReject = rej; });
        const die = (why) => {
            if (d.dead) return;
            d.dead = true;
            if (driver === d) driver = null;
            const err = new Error(why + (d.stderr ? ": " + d.stderr.slice(-800) : ""));
            readyReject(err);
            if (d.pending) { const p = d.pending; d.pending = null; p.reject(err); }
        };
        (async () => {
            const r = proc.stderr.pipeThrough(new TextDecoderStream()).getReader();
            for (;;) {
                const { value, done } = await r.read().catch(() => ({ done: true }));
                if (done) return;
                d.stderr = (d.stderr + value).slice(-4000);
            }
        })();
        (async () => {
            let buf = "";
            for (;;) {
                const { value, done } = await lines.read().catch(() => ({ done: true }));
                if (done) { die("the Python process ended"); return; }
                buf += value;
                let nl;
                while ((nl = buf.indexOf("\n")) >= 0) {
                    const line = buf.slice(0, nl);
                    buf = buf.slice(nl + 1);
                    let msg;
                    try { msg = JSON.parse(line); } catch (e) { continue; }
                    if (!msg || typeof msg !== "object") continue;
                    if (msg.ready) { readyResolve(msg.ready); continue; }
                    const p = d.pending;
                    if (!p) continue;
                    if (typeof msg.live === "string") p.onLive(msg.live);
                    else if (msg.done && typeof msg.done === "object") { d.pending = null; p.resolve(msg.done); }
                }
            }
        })();
        d.info = await Promise.race([d.ready, new Promise((_, rej) => setTimeout(() => rej(new Error("the Python process didn't start within 60 s")), 60000))]);
        return d;
    }

    async function ensureDriver() {
        if (!driver || driver.dead) driver = await startDriver();
        return driver;
    }

    // One request at a time: the driver answers in order, and a step may arrive while the
    // warm-up (EXTRAS.md §7) still runs. onSent fires when this request goes out.
    function driverRequest(d, req, onLive, onSent) {
        const p = d.queue.then(() => new Promise((resolve, reject) => {
            if (d.dead) { reject(new Error("the Python process ended")); return; }
            d.pending = { resolve, reject, onLive: onLive || (() => {}) };
            if (onSent) onSent();
            d.stdin.write(new TextEncoder().encode(JSON.stringify(req) + "\n")).catch((e) => {
                if (d.pending) { d.pending = null; reject(e); }
            });
        }));
        d.queue = p.catch(() => {});
        return p;
    }

    function killDriver(d) {
        if (!d) return;
        try { d.proc.kill("SIGKILL"); } catch (e) { /* gone */ }
        d.dead = true;
        if (driver === d) driver = null;
    }

    // ---------- Workspace ----------
    function walk(dir, out) {
        for (const name of work.list(dir || "/")) {
            const p = (dir ? dir + "/" : "") + name;
            const st = work.stat("/" + p);
            if (!st) continue;
            if (st.type === "dir") walk(p, out);
            else if (st.type === "file") out.push([p, st]);
        }
        return out;
    }

    // path -> sha256 of every regular file (links are skipped, as in v1).
    async function listing() {
        const out = {};
        const seen = new Set();
        for (const [p, st] of walk("", [])) {
            const key = st.ino + ":" + st.version;
            seen.add(key);
            let h = hashes.get(key);
            if (!h) { h = await sha256Hex(work.readFile("/" + p)); hashes.set(key, h); }
            out[p] = h;
        }
        for (const k of hashes.keys()) if (!seen.has(k)) hashes.delete(k);
        return out;
    }

    function writeFile(path, bytes) {
        work.writeFile("/" + path, bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes));
    }

    function clearWorkspace() {
        for (const name of work.list("/")) work.rm("/" + name, { recursive: true, force: true });
    }

    // Output as it is written, posted to the main thread for the running step's card. At most
    // LIVE_BURST messages per 100 ms; what a chattier step writes beyond that goes out with
    // its next write, and the result holds all of it anyway.
    function liveOutput(id) {
        let pending = "", windowStart = 0, sent = 0;
        return (s) => {
            pending += s;
            const now = performance.now();
            if (now - windowStart >= 100) { windowStart = now; sent = 0; }
            if (sent >= LIVE_BURST) {
                if (pending.length > OUTPUT_TAIL_BYTES) pending = "\n[…]\n" + pending.slice(-OUTPUT_TAIL_BYTES);
                return;
            }
            sent++;
            self.postMessage({ id, live: pending });
            pending = "";
        };
    }

    function outputCollector(onText) {
        const head = [];
        let headBytes = 0, dropped = 0, tail = "";
        return {
            push(s) {
                if (!s) return;
                if (onText) onText(s);
                if (headBytes < OUTPUT_HEAD_BYTES) {
                    const room = OUTPUT_HEAD_BYTES - headBytes;
                    head.push(s.slice(0, room));
                    headBytes += Math.min(s.length, room);
                    s = s.slice(room);
                    if (!s) return;
                }
                dropped += s.length;
                tail = (tail + s).slice(-OUTPUT_TAIL_BYTES);
            },
            text() {
                if (!dropped) return head.join("");
                const omitted = dropped - tail.length;
                return head.join("") + (omitted > 0 ? `\n[… ${omitted} characters of output dropped …]\n` : "") + tail;
            },
        };
    }

    // ---------- Operations ----------
    async function boot({ id, assets, memoryMiB }) {
        const t0 = performance.now();
        const stage = (s) => self.postMessage({ id, live: s });
        if (!sdk) throw new Error("the unkernel SDK is missing from this worker");
        const support = await sdk.checkSupport();
        // JSPI (WebAssembly promise integration) is the usual gap: Chrome and Edge 137+ have
        // it; Firefox only behind javascript.options.wasm_js_promise_integration for now.
        if (!support.ok) throw new Error("This browser can't run the Linux kernel (" + support.problems.join("; ") + "). Use a current Chrome or Edge (137 or newer); Firefox needs javascript.options.wasm_js_promise_integration turned on in about:config.");
        stage("inflating the images");
        const [kernel, distro, layer] = await Promise.all([inflate(assets.kernel), inflate(assets.distro), inflate(assets.layer)]);
        const tInflate = performance.now();
        work = new sdk.MemoryFs();
        // A change the guest makes while no step runs comes from the terminal (or from a
        // process a step left running): the page pulls it as the user's (pull).
        work.onChange(() => {
            if (inRun) return;
            clearTimeout(changedTimer);
            changedTimer = setTimeout(() => self.postMessage({ term: "changed" }), 600);
        });
        const harness = new sdk.MemoryFs({ "driver.py": DRIVER_PY, "hermit_inline.py": INLINE_BACKEND_PY, "bashrc": BASHRC });
        stage("booting Linux");
        vm = await sdk.createKernel({
            kernel, distro: new BytesDisk(distro), disks: [new BytesDisk(layer)],
            memoryMiB: memoryMiB || 1024,
            mounts: { "/workspace": { fs: work }, "/opt/hermit": { fs: harness, readOnly: true } },
            net: sdk.fetchRoutes(undefined, pypiRoutes()),
            onProgress: (p) => { if (p && p.stage) stage("booting Linux: " + p.stage); },
            onOutput: (bytes) => consoleText(bytes),
            log: (line) => consoleText(null, "[host] " + String(line).slice(0, 300) + "\n"),
        });
        const tKernel = performance.now();
        stage("mounting the Python layer");
        const setup = await vm.exec("sh", ["-c", SETUP], { user: "root", cwd: "/" });
        if (setup.exitCode !== 0) throw new Error(`the guest's setup failed (${setup.exitCode}): ${String(setup.stderr).slice(0, 500)}`);
        const tSetup = performance.now();
        stage("starting Python");
        driver = await startDriver();
        baseline = {};
        bootInfo = {
            bootMs: Math.round(performance.now() - t0),
            inflateMs: Math.round(tInflate - t0), kernelMs: Math.round(tKernel - tInflate),
            setupMs: Math.round(tSetup - tKernel), pythonMs: Math.round(performance.now() - tSetup),
            pyVersion: String(driver.info.python || ""), kernel: String(setup.stdout || "").trim() || String(driver.info.kernel || ""),
            machine: String(driver.info.machine || ""), memoryMiB: memoryMiB || 1024,
            crossOriginIsolated: self.crossOriginIsolated === true,
        };
        return { ...bootInfo, console: consoleLines.slice(0, 400) };
    }

    // Make /workspace hold exactly these files (after an upload, a reject, a rewind, an
    // import). Only what differs is written or removed, so the folders and unchanged files
    // stay what they were: a shell in the terminal keeps its working directory. Empty
    // folders and links a step left are kept (the app tracks regular files only). If the
    // tree is in the way (a file where a folder must go), it starts from empty.
    async function seed({ files }) {
        const now = await listing();
        try {
            for (const p of Object.keys(now)) if (!(p in files)) removeFile(p);
            for (const [path, bytes] of Object.entries(files)) {
                const b = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
                if (now[path] !== await sha256Hex(b)) writeFile(path, b);
            }
        } catch (e) {
            clearWorkspace();
            for (const [path, bytes] of Object.entries(files)) writeFile(path, bytes);
        }
        baseline = await listing();
        return { count: Object.keys(baseline).length };
    }

    function removeFile(p) {
        work.rm("/" + p, { force: true });
        // Folders the file leaves empty go too, as in the main thread's workspace.
        const segs = String(p).split("/");
        for (let i = segs.length - 1; i > 0; i--) {
            const dir = "/" + segs.slice(0, i).join("/");
            try { if (work.list(dir).length) break; work.rm(dir); } catch (e) { break; }
        }
    }

    // Add or replace files between steps (uploads); not a step, so no diff is reported.
    async function write({ files }) {
        for (const [path, bytes] of Object.entries(files)) writeFile(path, bytes);
        baseline = await listing();
        return { count: Object.keys(files).length };
    }

    async function remove({ paths }) {
        for (const p of paths) removeFile(p);
        baseline = await listing();
        return { count: paths.length };
    }

    // Compile (never run) each source in the guest's Python.
    async function check({ sources }) {
        const d = await ensureDriver();
        const r = await driverRequest(d, { op: "check", sources: sources || {} });
        return { results: r && r.results && typeof r.results === "object" ? r.results : {} };
    }

    // EXTRAS.md §7: warm the driver up (imports in the background, right after boot).
    async function warm({ modules }) {
        const d = await ensureDriver();
        const t0 = performance.now();
        const r = await driverRequest(d, { op: "warm", modules: (Array.isArray(modules) ? modules : []).filter(m => typeof m === "string" && /^[\w.]{1,60}$/.test(m)).slice(0, 20) });
        return { done: Array.isArray(r.done) ? r.done : [], failed: Array.isArray(r.failed) ? r.failed : [], ms: Math.round(performance.now() - t0) };
    }

    // v1 loads packages per step; here everything is in the layer already.
    function imports() { return { imports: [], loaded: [] }; }
    function load() { return { loaded: [], installed: [], failed: [], errors: [], netAttempts: [], ms: 0 }; }

    // One step: Python in the driver's namespace, or (lang "sh") a bash command. On timeout
    // the driver gets SIGINT, which Python turns into a KeyboardInterrupt in the step: the
    // interpreter and its variables live on. A step that ignores it is killed with the
    // whole Python process; the next step starts a fresh one.
    async function run({ id, code, allowNetwork, step, lang, timeoutMs }) {
        const t0 = performance.now();
        const notes = [];
        netAttempts = [];
        const out = outputCollector(liveOutput(id));
        let status = "ok", errorText = "", figures = [];
        let fresh = false;
        if (!driver || driver.dead) {
            fresh = driverStarts > 0;
            try { await ensureDriver(); } catch (e) { throw new Error("Python didn't start: " + e.message); }
        }
        if (fresh) notes.push("A new Python process was started for this step: variables from earlier steps are gone (the files are not).");
        const d = driver;
        let timer = null, graceTimer = null, interruptedAt = 0, killed = false;
        netOpen = !!allowNetwork;
        inRun = true;
        try {
            const limit = Number.isFinite(timeoutMs) && timeoutMs > 0 ? timeoutMs : 0;
            let armTimer = () => {};
            const answer = driverRequest(d, { op: "run", code: String(code), step: Number.isInteger(step) ? step : 0, lang: lang === "sh" ? "sh" : "python" }, (s) => out.push(s), () => armTimer());
            const r = await new Promise((resolve, reject) => {
                answer.then(resolve, reject);
                if (limit) armTimer = () => { timer = setTimeout(() => {
                    interruptedAt = performance.now();
                    try { d.proc.kill("SIGINT"); } catch (e) { /* gone */ }
                    graceTimer = setTimeout(() => { killed = true; killDriver(d); reject(new Error("ignored the interrupt")); }, INTERRUPT_GRACE_MS);
                }, limit); };
            });
            if (!r.ok) {
                status = "error";
                errorText = String(r.error || (r.exit !== null && r.exit !== undefined ? `The command exited with status ${r.exit}.` : ""));
            }
            figures = Array.isArray(r.figures) ? r.figures : [];
            for (const e of Array.isArray(r.figureErrors) ? r.figureErrors : []) notes.push("A figure couldn't be saved: " + e);
            if (interruptedAt && lang !== "sh") notes.push(`The step ran longer than the ${Math.round(limit / 1000)} s time limit and was interrupted (SIGINT, a KeyboardInterrupt in Python). Variables from earlier steps are kept.`);
            if (interruptedAt && lang === "sh") notes.push(`The step's ${Math.round(limit / 1000)} s time limit was reached.`);
        } catch (e) {
            status = "error";
            if (killed) errorText = `The step ran longer than the ${Math.round(timeoutMs / 1000)} s time limit and didn't stop on SIGINT, so its Python process was killed. Variables from earlier steps are gone; the files are kept as the step left them.`;
            else errorText = "The Python process ended during the step (os._exit, a signal or a crash). Variables from earlier steps are gone; the files are kept as the step left them." + (d.stderr ? "\n" + d.stderr.slice(-600) : "");
            killDriver(d);
        } finally {
            clearTimeout(timer);
            clearTimeout(graceTimer);
            netOpen = false;
            inRun = false;
        }

        // What changed, relative to the workspace the main thread knows about: read here,
        // from the MemoryFs, not reported by the guest.
        const after = await listing();
        const files = {};
        for (const [p, h] of Object.entries(after)) {
            if (baseline[p] !== h) files[p] = work.readFile("/" + p);
        }
        baseline = after;
        let output = out.text();
        if (errorText) output += (output && !output.endsWith("\n") ? "\n" : "") + errorText;
        return {
            status, output, notes, netAttempts: netAttempts.slice(), listing: after, files, figures,
            durationMs: Math.round(performance.now() - t0),
        };
    }

    // What changed in /workspace since the page last knew it, outside any step: the
    // terminal's work. The page adds it to the workspace as the user's.
    async function pull() {
        const after = await listing();
        const files = {}, deleted = [];
        for (const [p, h] of Object.entries(after)) if (baseline[p] !== h) files[p] = work.readFile("/" + p);
        for (const p of Object.keys(baseline)) if (!(p in after)) deleted.push(p);
        baseline = after;
        return { files, deleted };
    }

    // ---------- The terminal ----------
    // One interactive bash on a pty. Its output goes to the page as { term: "data", data }
    // (bytes, shown by xterm.js as a terminal shows them), its end as { term: "exit" }.
    async function termOpen({ cols, rows }) {
        termCloseNow();
        const pty = await vm.spawn("bash", ["--rcfile", "/opt/hermit/bashrc", "-i"], {
            cwd: "/workspace", cols: clampSize(cols, 80), rows: clampSize(rows, 24),
        });
        const t = { pty };
        term = t;
        (async () => {
            const r = pty.output.getReader();
            for (;;) {
                const { value, done } = await r.read().catch(() => ({ done: true }));
                if (done) break;
                if (term === t) { const b = value.slice(); self.postMessage({ term: "data", data: b }, [b.buffer]); }
            }
            if (term === t) { term = null; self.postMessage({ term: "exit" }); }
        })();
        return { pid: pty.pid };
    }
    function clampSize(v, d) { return Number.isInteger(v) && v >= 2 && v <= 1000 ? v : d; }
    function termCloseNow() {
        const t = term;
        term = null;
        if (t) t.pty.close().catch(() => {});
    }
    async function termInput({ data }) {
        if (term && typeof data === "string") await term.pty.write(data);
        return {};
    }
    function termResize({ cols, rows }) {
        if (term) term.pty.resize(clampSize(cols, 80), clampSize(rows, 24));
        return {};
    }
    function termClose() { termCloseNow(); return {}; }

    // The kernel's counters, and (EXTRAS.md §5) memory, load and processes from /proc.
    async function stats() {
        let s = {};
        try { s = JSON.parse(JSON.stringify(vm.stats ? vm.stats() : {})); } catch (e) { s = {}; }
        let guest = null;
        try {
            const abort = new AbortController();
            const t = setTimeout(() => abort.abort(), 3000);
            const r = await vm.exec("sh", ["-c", "cat /proc/meminfo /proc/loadavg; ls -d /proc/[0-9]* | wc -l"], { signal: abort.signal });
            clearTimeout(t);
            const out = String(r.stdout || "");
            const kb = (k) => { const m = out.match(new RegExp("^" + k + ":\\s+(\\d+)", "m")); return m ? Number(m[1]) : 0; };
            const lines = out.trim().split("\n");
            const load = (out.match(/^(\d+\.\d+) (\d+\.\d+) (\d+\.\d+) /m) || []).slice(1, 4).map(Number);
            guest = { memTotalKb: kb("MemTotal"), memAvailKb: kb("MemAvailable"), load, processes: Number(lines[lines.length - 1]) || 0 };
        } catch (e) { guest = null; }
        return { ...bootInfo, driverStarts, stats: s, guest };
    }

    const OPS = { boot, seed, write, remove, imports, load, run, check, stats, pull, warm, termOpen, termInput, termResize, termClose };

    self.onmessage = async (e) => {
        const { id, op } = e.data || {};
        const fn = OPS[op];
        if (!fn) { self.postMessage({ id, ok: false, error: "unknown op " + op }); return; }
        try {
            const result = await fn(e.data);
            const transfer = op === "run" || op === "pull" ? Object.values(result.files).map(b => b.buffer) : [];
            self.postMessage({ id, ok: true, result }, transfer);
        } catch (err) {
            self.postMessage({ id, ok: false, error: String(err && (err.message || err)) });
        }
    };
}
