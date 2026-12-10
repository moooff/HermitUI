# Issue Tracker

A small issue tracker: projects, issues with a status workflow, and comments.
Java 21 with only the JDK and the SQLite JDBC driver — no frameworks, no build
tools, no network at runtime. The Vue 3 frontend is served by the backend itself.

## Requirements

- **Java 21 or newer** (`java`, `javac`, `jar` on the PATH) for building.
- `python3` only for the test scripts (`api-test.sh` uses it to check JSON bodies).
- Nothing else: the SQLite JDBC driver and the frontend are bundled into the jar.

## Build

```sh
./build.sh
```

`build.sh` compiles the sources, runs the JUnit service tests, and produces two
artifacts:

| Artifact | What it is |
|---|---|
| `build/issue-tracker.jar` | runnable jar (frontend + SQLite driver inside) |
| `dist/issue-tracker-1.0.zip` | deployment bundle: jar + `start.sh` + `README.txt` |

The JUnit console jar is taken from `/usr/share/java/junit-platform-console-standalone.jar`.

## Run (from the build)

```sh
java -jar build/issue-tracker.jar          # http://localhost:8080
PORT=9090 DB_PATH=/tmp/it.db java -jar build/issue-tracker.jar
```

## Test

```sh
./build.sh        # compiles + 25 JUnit unit tests (service rules)
./api-test.sh     # starts the server on a fresh database, exercises every endpoint,
                  # exits non-zero on any mismatch
./api-test.sh path/to/issue-tracker.jar   # test a specific jar (e.g. a deployed one)
```

`api-test.sh` starts its own server on port 8123 with a throw-away SQLite file,
runs 81 checks covering every endpoint and the error cases (400/404/405/409),
stops the server, and fails on any mismatch.

The unit tests cover the business rules in `src/test/java/issue/service/`:
status transitions (`open -> in_progress -> done`, `in_progress -> open` allowed;
everything else rejected), required titles, unique project names, filters and
paging, project deletion rules, and comment validation.

## Deploy

Unzip the bundle anywhere on a machine with Java 21+ — nothing else is needed:

```sh
unzip dist/issue-tracker-1.0.zip -d /opt/issue-tracker
cd /opt/issue-tracker
./start.sh                          # or: java -jar issue-tracker.jar
PORT=9090 DB_PATH=/var/lib/issue-tracker.db ./start.sh
```

Then open `http://localhost:8080/`. The database schema is created on startup,
so a fresh database file simply works.

### Settings (environment variables)

| Variable | Meaning | Default |
|---|---|---|
| `PORT` | HTTP port to listen on | `8080` |
| `HOST` | address to bind | `0.0.0.0` |
| `DB_PATH` | SQLite database file | `issue-tracker.db` next to the jar |
| `STATIC_DIR` | frontend folder | `static/` next to the jar (falls back to the jar's own copy) |
| `JAVA_OPTS` | extra JVM options for `start.sh` | (empty) |

## REST API

All bodies and responses are JSON. Errors look like:

```json
{"error": {"code": "invalid_transition", "message": "cannot move an issue from done to open", "status": 409}}
```

### Projects

| Method | Path | Result |
|---|---|---|
| `GET` | `/api/projects` | list of projects (`id`, `name`, `created_at`, `issue_count`) |
| `POST` | `/api/projects` | create — body `{"name": "..."}` → **201**; duplicate name → 409; blank name → 400 |
| `GET` | `/api/projects/{id}` | one project; missing → 404 |
| `PUT` | `/api/projects/{id}` | rename — body `{"name": "..."}`; duplicate name → 409 |
| `DELETE` | `/api/projects/{id}` | → **204**; rejected with 409 while the project still has issues that are not done |
| `GET` | `/api/projects/{id}/stats` | `{"project_id", "open", "in_progress", "done", "total"}` |

### Issues

| Method | Path | Result |
|---|---|---|
| `GET` | `/api/projects/{id}/issues` | page of issues: `{"items", "total", "limit", "offset"}`; filters `?status=`, `?priority=`, `?q=` (case-insensitive search in title and description), paging `?limit=` (1–200, default 50) and `?offset=`; ordered by priority (high first) then newest |
| `POST` | `/api/projects/{id}/issues` | create — body `{"title", "description", "priority", "status"}` → **201**; missing/blank title → 400; bad priority/status → 400 |
| `GET` | `/api/issues/{id}` | one issue; missing → 404 |
| `PUT` | `/api/issues/{id}` | update title/description/priority; blank title → 400 |
| `PATCH` | `/api/issues/{id}/status` | change status — body `{"status": "..."}`; only `open -> in_progress`, `in_progress -> done`, `in_progress -> open` are allowed, any other change → **409**; setting the same status is a no-op |
| `DELETE` | `/api/issues/{id}` | → **204** |

### Comments

| Method | Path | Result |
|---|---|---|
| `GET` | `/api/issues/{id}/comments` | list of comments, oldest first |
| `POST` | `/api/issues/{id}/comments` | add — body `{"body", "author"}` → **201**; blank body → 400; author defaults to `anonymous` |
| `DELETE` | `/api/comments/{id}` | → **204**; missing → 404 |

### Misc

| Method | Path | Result |
|---|---|---|
| `GET` | `/api/health` | `{"status": "ok"}` |
| any | `/api/...` unknown | 404 JSON; known path, wrong method → 405 |

## Frontend

`static/index.html` + `static/app.js` (Vue 3, served from the jar, no CDN):
pick or create a project, a board with one column per status, create issues,
move them between columns (the server's rejection message is shown when a move
is not allowed), open an issue to see and add comments, filter by status/priority
and search. Delete buttons ask for confirmation first.

## Project layout

```
src/main/java/issue/
  Main.java            entry point: env settings, HTTP server, shutdown hook
  model/               records: Project, Issue, Comment, Status, Priority, inputs, ApiError
  repository/          JDBC with prepared statements; Database creates the schema on startup
  service/             the business rules (status workflow, uniqueness, deletion rules)
  http/                Json, Router, ApiHandler, Http plumbing (status mapping)
src/test/java/issue/service/   JUnit tests for the service rules
static/                index.html, app.js, vue.global.prod.js
build.sh               compile + unit tests + bundle
api-test.sh            end-to-end API test with curl
```

## Notes

- SQLite runs in `journal_mode=DELETE` (WAL needs shared memory, which some
  sandboxes deny); this keeps the database a single file that works everywhere.
- The database file is created (with schema) on first start; delete it to reset.
