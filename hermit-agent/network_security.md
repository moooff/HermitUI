# HermitUI Agent: network security review

Reviewed against v0.3.37, fixed in v0.3.38 (2026-11-10). DESIGN §10 stays the source of
truth for the security model; this file records one review of it: what was checked, what
was found, what changed and what was left alone. Function names are given without line
numbers, which go stale.

## Summary

The model in DESIGN §10 holds. Two layers protect against agent code sending data out:

1. The worker's JS guard (`installNetworkGuard` in `src/worker.js`) replaces `fetch`, XHR,
   WebSocket and the other network APIs and records every attempt. It is supervision,
   not a boundary: agent code shares the worker's JS realm through Pyodide's `js` module.
2. The connection lock (`connectionLockPolicy`, `lockConnections`, `applyConnectionLock`
   in `src/script.js`) inserts a second CSP `<meta>` when the first task starts. It
   narrows `connect-src` to the endpoint's origin, plus the pinned jsDelivr path in the
   standalone build. The browser enforces it, whatever agent code does to the worker.

The review found one real hole in layer 1, proved it with a test and closed it. It also
found one case where layer 2 is missing without the user being told, and three weak spots
in the link guard. The other points it raised were already documented in DESIGN §10 as
known limits or as the owner's decisions.

## Risk by build

The offline build is the safest and the one to use when the workspace holds anything
private: `dist/hermit-agent-offline.html`, or `dist/hermit-agent-offline-full.html` when
scipy is needed. The two are equal in network terms. After the first
task starts, the browser lets such a tab connect to the endpoint and to nothing else.

| | Offline builds | Standalone build | Unbuilt source (`src/index.html`) |
|---|---|---|---|
| Use | recommended, the safest | 11 MB instead of 38 MB, or a package outside the offline set | development only |
| Requests at boot | none | none | Pyodide, libraries and fonts from CDNs |
| Hosts the lock allows | the endpoint | the endpoint and the pinned jsDelivr path | the endpoint, the jsDelivr path and PyPI |
| Third party that sees anything | none | jsDelivr: IP address, user agent, which packages load | jsDelivr, cdnjs, Google Fonts, PyPI |
| Guard mode that lets requests through | none (`cdn` passes nothing) | `cdn`, during package loads | `cdn`, during package loads |
| Finding 1 (package window) | never affected | affected up to v0.3.37, fixed | affected up to v0.3.37, fixed |
| Remote scripts (`import()`) | blocked by the CSP | blocked by the CSP | allowed from jsDelivr and cdnjs |

What is the same in every build:

| Risk | State |
|---|---|
| The model reads workspace files and they reach the endpoint | by design: pick an endpoint you trust |
| Network re-runs turned on | no lock, a re-run can reach any host; off by default |
| An IPv6 endpoint | no lock; a banner says so since v0.3.38 (finding 2) |
| A link the user clicks | asks first with the full address (finding 3) |
| A downloaded file opened in another program | outside the sandbox |

## Findings

### 1. The guard's package window let requests through (fixed)

Standalone build only. Before a step runs, the harness loads the packages it imports and
sets the guard's mode to `cdn` for that time. The old `gatedFetch` had two faults:

- It passed any address that began with the CDN path, so a query or an invented file name
  under that path went out.
- It checked `input.url` but fetched `input`. An object with a `url` under the CDN path
  and a `toString` that returns another address passed the check and fetched the other
  address.

Agent code can't run during the load by itself, but a timer it left behind in an earlier
step can (`js.setInterval` with a proxy). `tests/e2e_network.py` now does exactly that.
Against v0.3.37 the timer sent more than 120 requests to the endpoint's `/exfil` and more
than 120 to an address with a query under the CDN path during one package load. No step
note mentioned them.

What limited the damage: the connection lock. With it set, the only reachable
destinations were the endpoint (the user's own server) and the pinned jsDelivr path
(whose logs only jsDelivr reads). No other host was reachable. Without the lock (network
re-runs on, or an IPv6 endpoint) the same trick reached any host.

The offline builds were not affected. They have no package address, so `cdn` mode passes
nothing. This follows from the code (`packageBase` is empty); the probe was run against
the old standalone build only, and passes on all three builds now.

Fix (v0.3.38): `gatedFetch` reads the address once, as a string. In `cdn` mode it passes
only the exact package files that `pyodide-lock.json` names (`packageUrlSet`, built at
boot), fetches that string, not the caller's object, as a plain GET, and keeps only the
`integrity` option that Pyodide sets. The `startsWith` and `Set.has` it uses are taken
before agent code runs, so replacing the prototypes' methods changes nothing.

### 2. An IPv6 endpoint is never locked, and only the debug console said so (warning added)

CSP host sources have no syntax for `[::1]`, so `connectionLockPolicy` returns no policy
and `connect-src *` stays. This was known (REVIEW_NOTES.md) but invisible in normal use.
Since v0.3.38 a red "Connections not locked" banner shows while such an endpoint is set
and advises the host name or IPv4 address.

Not built: a lock on scheme and port only (`connect-src http://*:8080`). Whether browsers
match an IPv6 host against `*` is unmeasured, and it would still allow every host on that
port.

### 3. The link guard's data warning could be dodged (tightened)

A click on a link in rendered Markdown opens a dialog with the full address
(`confirmLink`), and `externalLinkInfo` adds a warning when the address carries much
data. The dialog was never bypassed; the warning could be:

- Data split over path segments of 24 characters or fewer was not counted. Now a path
  over 100 characters counts as a whole.
- Data in subdomain labels was not counted. Now a host name over 50 characters, or with
  a label over 24, counts.
- `mailto:`, `ftp:` and other schemes opened without any dialog. Now they ask too, and
  the dialog says another program opens them.

Still true: the context menu's "open in new tab" bypasses the dialog (DESIGN §10).
Replacing `href` with a data attribute would close that, but it breaks "copy link
address" and the Markdown viewer's workspace links, so it was not done.

## Checked and left as they are

These were raised in the first draft of this review. Each is already in DESIGN §10.

| Point | Why nothing changed |
|---|---|
| The model can read workspace files, and what it reads goes to the endpoint | The endpoint is the user's own choice and sees the chat anyway. Gating `read_file` by file name would not help: a Python step can open the same file. |
| Network re-runs remove the lock, and a re-run can reach any host | Owner's decision of 2026-11-03: off by default, a confirmation to turn on, a red banner while on. A CSP can't be loosened, so the lock can't follow per-step approvals. |
| Worker code can post forged results | Worker messages are untrusted by rule (AGENTS.md). The gate judges what would be committed, so a forged result can't get a change past it. A forged result can drop its own blocked attempts from the note; those are display only. |
| Worker code could reach other paths on the endpoint's origin | Only through a guard bypass; none is known after finding 1. The worker never has the API key. |
| The lock allows the whole pinned jsDelivr path | The guard now allows only the lock file's files there. An attacker can't read jsDelivr's logs. |
| A downloaded .html, .svg or office file can fetch when opened elsewhere | Outside the sandbox by nature; DESIGN says to review such files. |
| The unbuilt `src/index.html` has a looser CSP | Development only; no build ships it. |
| WebRTC, `<link rel=prefetch>` and removing the `<meta>` get past the CSP in the page | Agent code doesn't run in the page: `eval` is blocked, worker messages are validated, DOMPurify drops `<link>`. A worker has none of these APIs. |

## Open question: the CDN build

Finding 1 existed only because the standalone build downloads packages while agent state
is alive. The offline builds have no such window and no second destination in the lock.
The offline build is therefore the recommended one (see "Risk by build"), and the README
and the project page already link it first. Whether the standalone build should be
dropped is noted in REVIEW_NOTES.md for the owner.

## Tests

- `tests/e2e_network.py` (all three builds): the timer probe of finding 1.
- `tests/lock.test.mjs`: the link cases of finding 3.
- `tests/e2e_agent.py`, scenario `inject`: the IPv6 banner and the `mailto:` dialog.
