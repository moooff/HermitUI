// hermit-agent-v2 spike: the guest, in a module worker of the page.
//
// Boots unkernel (Linux in wasm, aarch64 user space) from three images it
// is handed as bytes: the kernel, unkernel's Alpine distro and our Python
// layer (erofs or ext4). Nothing is fetched by the guest and it has no network
// device. A MemoryFs is mounted at /work: the agent's workspace, readable
// and writable from this side, with every guest change reported.
//
// Pattern taken from tabc's page/guest.js (fzakaria/tabc): createKernel
// inline in a worker of our own, so a CPU may block and the page stays free.
//
// Protocol (postMessage, every request carries an id):
//   {t:"boot", sdkUrl, kernel, distro, layer, memoryMiB}  -> {t:"booted", ms, stats}
//   {t:"exec", file, args, input, user, cwd, timeoutMs}  -> {t:"result", stdout, stderr, exitCode, signal, ms, changes}
//   {t:"put", path, bytes} / {t:"get", path} / {t:"list"}
//   {t:"stop"}

let sdk = null;
let vm = null;
let work = null;
let changes = [];
const netLog = [];

// A read-only disk over bytes in this worker's memory.
class BytesDisk {
  constructor(bytes) {
    this.bytes = bytes;
    this.size = bytes.length;
    this.readOnly = true;
    this.flags = 1; // F_RO
  }
  read(off, views) {
    let at = off;
    for (const view of views) {
      view.set(this.bytes.subarray(at, at + view.length));
      at += view.length;
    }
  }
  write() {
    throw new Error("read-only disk");
  }
}

// What the guest runs once, as root, before any program: the Python layer
// laid over /usr with a writable tmpfs on top (pip and friends may write).
const SETUP = [
  "set -e",
  "mkdir -p /opt/pylayer /run/ovl",
  "for t in erofs ext4; do mount -t $t -o ro /dev/wdb /opt/pylayer 2>/dev/null && break; done",
  "mountpoint -q /opt/pylayer",
  "mount -t tmpfs tmpfs /run/ovl",
  "mkdir -p /run/ovl/upper /run/ovl/work",
  "mount -t overlay overlay -o lowerdir=/opt/pylayer/usr:/usr,upperdir=/run/ovl/upper,workdir=/run/ovl/work /usr",
  "[ -d /opt/pylayer/etc ] && cp -an /opt/pylayer/etc/. /etc/ 2>/dev/null || true",
  "chown 1000:1000 /work 2>/dev/null || true",
].join("\n");

function reply(id, body) {
  postMessage({ id, ...body });
}

// The guest's only network, when asked for: plain HTTP to two names, each
// answered by the page's fetch() over HTTPS (the SDK's fetchRoutes). Any
// other name does not resolve and any other connection is refused. PyPI
// sends CORS headers; the index's file links are rewritten to the second
// name so pip never needs TLS or a third host.
function pypiRoutes() {
  // fetch() has already undone any Content-Encoding, so the upstream
  // Content-Length (of the compressed body) and Content-Encoding must not
  // reach the guest: each answer is rebuilt with its type and bytes only.
  const relay = async (base, req, rewrite) => {
    const url = new URL(req.url);
    const r = await fetch(base + url.pathname + url.search, {
      headers: { Accept: req.headers.get("Accept") ?? "*/*" },
    });
    const type = r.headers.get("Content-Type") ?? "application/octet-stream";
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

async function boot({ sdkUrl, kernel, distro, layer, memoryMiB, jit, pypi }) {
  const t0 = performance.now();
  // The single file's classic worker carries the SDK as self.unkernel.
  sdk = self.unkernel ?? (await import(sdkUrl));
  const support = await sdk.checkSupport();
  if (!support.ok) {
    throw new Error(`unsupported: ${support.problems.join("; ")}`);
  }
  work = new sdk.MemoryFs();
  work.onChange((change) => changes.push(change));
  const stages = [];
  vm = await sdk.createKernel({
    kernel: new Uint8Array(kernel),
    distro: new BytesDisk(new Uint8Array(distro)),
    disks: [new BytesDisk(new Uint8Array(layer))],
    memoryMiB,
    jit,
    mounts: { "/work": { fs: work } },
    ...(pypi ? { net: sdk.fetchRoutes(undefined, pypiRoutes(), { log: (m) => netLog.push(m) }) } : {}),
    onProgress: (p) => stages.push([p.stage, Math.round(performance.now() - t0)]),
    log: () => {},
  });
  const tKernel = performance.now();
  const setup = await vm.exec("sh", ["-c", SETUP], { user: "root", cwd: "/" });
  if (setup.exitCode !== 0) {
    throw new Error(`setup failed (${setup.exitCode}): ${setup.stderr}`);
  }
  const tSetup = performance.now();
  changes = [];
  return {
    ms: Math.round(tSetup - t0),
    kernelMs: Math.round(tKernel - t0),
    setupMs: Math.round(tSetup - tKernel),
    stages,
    cpus: vm.stats?.().cpus,
    crossOriginIsolated: globalThis.crossOriginIsolated === true,
  };
}

async function exec({ file, args, input, user, cwd, timeoutMs }) {
  const t0 = performance.now();
  changes = [];
  const abort = new AbortController();
  const timer = timeoutMs ? setTimeout(() => abort.abort(), timeoutMs) : null;
  try {
    const r = await vm.exec(file, args ?? [], {
      input,
      cwd: cwd ?? "/work",
      ...(user !== undefined ? { user } : {}),
      signal: abort.signal,
    });
    return { ...r, ms: Math.round(performance.now() - t0), changes };
  } catch (error) {
    return {
      error: String(error?.code ?? "") + " " + String(error?.message ?? error),
      aborted: abort.signal.aborted,
      ms: Math.round(performance.now() - t0),
      changes,
    };
  } finally {
    if (timer) clearTimeout(timer);
  }
}

// A long-lived interpreter, as v1's Pyodide is: state and imports survive
// between steps. One JSON line per step in, one out; a step's own prints are
// captured inside, so the protocol owns stdout. A timeout kills the process
// (the next step starts a fresh one and says so).
const DRIVER = String.raw`
import sys, json, io, traceback, contextlib
proto = sys.stdout
g = {"__name__": "__main__"}
for line in sys.stdin:
    req = json.loads(line)
    out, err = io.StringIO(), io.StringIO()
    ok = True
    with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
        try:
            exec(compile(req["code"], "<step>", "exec"), g)
        except BaseException:
            ok = False
            traceback.print_exc()
    proto.write(json.dumps({"ok": ok, "stdout": out.getvalue(), "stderr": err.getvalue()}) + "\n")
    proto.flush()
`;

let repl = null;

async function startRepl() {
  const proc = await vm.spawn("python3", ["-u", "-c", DRIVER], { pty: false, cwd: "/work" });
  const lines = proc.stdout.pipeThrough(new TextDecoderStream()).getReader();
  const stdin = proc.stdin.getWriter();
  let buffered = "";
  let stderrText = "";
  (async () => {
    const r = proc.stderr.pipeThrough(new TextDecoderStream()).getReader();
    for (;;) {
      const { value, done } = await r.read();
      if (done) return;
      stderrText += value;
    }
  })();
  const nextLine = async () => {
    for (;;) {
      const nl = buffered.indexOf("\n");
      if (nl >= 0) {
        const line = buffered.slice(0, nl);
        buffered = buffered.slice(nl + 1);
        return line;
      }
      const { value, done } = await lines.read();
      if (done) throw new Error("interpreter ended: " + stderrText.slice(-500));
      buffered += value;
    }
  };
  return { proc, stdin, nextLine };
}

async function replStep({ code, timeoutMs }) {
  const t0 = performance.now();
  changes = [];
  let fresh = false;
  if (!repl) {
    repl = await startRepl();
    fresh = true;
  }
  const current = repl;
  let timer = null;
  const timedOut = (ms) => new Promise((resolve) => { timer = setTimeout(() => resolve(null), ms); });
  try {
    await current.stdin.write(new TextEncoder().encode(JSON.stringify({ code }) + "\n"));
    const answer = current.nextLine();
    let line = await Promise.race([answer, timedOut(timeoutMs ?? 60000)]);
    let interrupted = false;
    if (line === null) {
      // SIGINT first: Python raises KeyboardInterrupt in the step, the driver
      // reports it, and the interpreter and its state live on.
      interrupted = true;
      current.proc.kill("SIGINT");
      line = await Promise.race([answer, timedOut(2000)]);
    }
    if (line === null) throw new Error("timeout; SIGINT ignored, killed");
    return { ...JSON.parse(line), interrupted, fresh, ms: Math.round(performance.now() - t0), changes };
  } catch (error) {
    repl = null;
    try { current.proc.kill("SIGKILL"); } catch {}
    return { error: String(error?.message ?? error), fresh, ms: Math.round(performance.now() - t0), changes };
  } finally {
    clearTimeout(timer);
  }
}

addEventListener("message", async ({ data }) => {
  const { id, t } = data;
  try {
    if (t === "boot") reply(id, { t: "booted", ...(await boot(data)) });
    else if (t === "exec") reply(id, { t: "result", ...(await exec(data)) });
    else if (t === "repl") reply(id, { t: "result", ...(await replStep(data)) });
    else if (t === "put") {
      work.writeFile(data.path, new Uint8Array(data.bytes));
      reply(id, { t: "ok" });
    } else if (t === "get") reply(id, { t: "file", bytes: work.readFile(data.path) });
    else if (t === "list") reply(id, { t: "list", names: work.list(data.path ?? "/") });
    else if (t === "netlog") reply(id, { t: "netlog", lines: netLog.splice(0) });
    else if (t === "stats") reply(id, { t: "stats", stats: JSON.parse(JSON.stringify(vm.stats())) });
    else if (t === "stop") {
      await vm.exec("poweroff", [], { user: "root" }).catch(() => {});
      reply(id, { t: "stopped" });
    }
  } catch (error) {
    // Firefox's stack does not start with the message, as Chromium's does.
    reply(id, { t: "error", message: `${error?.message ?? error}\n${error?.stack ?? ""}` });
  }
});
