# Issue Tracker

A small issue-tracker web app built as a realistic Java development exercise:
Java 21 backend on the JDK only (`com.sun.net.httpserver` + SQLite JDBC), a
Vue 3 single-page frontend, JUnit unit tests, a curl-based API test, and a
self-contained deployable bundle.

## Features

- **Projects** — create, list, rename, delete. Names are unique.
- **Issues** — belong to a project, with title (required), description,
  priority (`low`/`medium`/`high`) and status (`open` → `in_progress` → `done`).
- **Status rules** — an issue may only move `open → in_progress → done`, or back
  from `in_progress → open`. Any other change is rejected with HTTP 409.
- **Comments** — add and list comments on an issue.
- **Search & filters** — list issues with `?status=`, `?priority=`, `?q=`
  (text search in title + description) and `?limit=`/`?offset=` paging.
- **Stats** — `GET /api/projects/{id}/stats` returns issue counts per status.
- **Frontend** — Vue 3 board with one column per status: pick/create a project,
  create issues, move them between statuses (server errors are shown when a move
  isn't allowed), open an issue to read/add comments, and filter/search.

## Requirements

- Java 21 or newer (JDK, with `javac` and `java` on the PATH).
- For development/testing: `python3` (used by the test scripts to parse JSON)
  and `curl`.
- No other libraries or build tools are needed. The SQLite JDBC driver and the
  Vue 3 runtime are bundled into the jar.

## Layout

```
src/main/java/tracker/
    model/        Project, Issue, Comment
    repository/   Db (schema + connection), Project/Issue/CommentRepository (JDBC, prepared statements)
    service/      ProjectService, IssueService (business rules), ServiceException
    http/         Json, Http, Project/Issue/CommentHandler
    Main.java     wires the HttpServer, routes /api/*, serves the static frontend
static/           index.html (Vue 3), vue.global.prod.js
src/test/java/tracker/service/   JUnit tests for the service rules
build.sh          compile, run unit tests, build dist/issue-tracker.jar + zip
api-test.sh       end-to-end API test (starts a fresh server, curls every endpoint)
dist/             built artifacts
```

## Build

```bash
./build.sh
```

This:
1. compiles the sources (`javac`) into `build/classes`,
2. compiles and runs the JUnit unit tests (24 tests),
3. assembles a single runnable jar `dist/issue-tracker.jar` — the app classes,
   the SQLite JDBC driver (classes + native libraries) and the `static/`
   frontend are all merged into it, with `tracker.Main` as the main class,
4. writes `dist/start.sh`,
5. packages everything into `dist/issue-tracker-1.0.zip`.

## Tests

### Unit tests

Run by `./build.sh`. They cover the service-layer rules: required title,
allowed/forbidden status transitions, unique project names, and the rule that
a project with non-`done` issues cannot be deleted.

### API test

```bash
./api-test.sh                 # tests dist/issue-tracker.jar
API_JAR=/path/to.jar ./api-test.sh
```

It starts the server on a fresh database (port `8099` by default, override with
`PORT=`), exercises every endpoint — including the error cases (400/404/409) —
and stops the server. It exits non-zero on any mismatch.

## Run (development)

```bash
./build.sh
PORT=8080 DB_FILE=tracker.db java -jar dist/issue-tracker.jar
# then open http://localhost:8080
```

## Deploy

Unzip `dist/issue-tracker-1.0.zip` on any machine with Java 21+ and start it —
nothing else is installed:

```bash
unzip issue-tracker-1.0.zip
./start.sh                      # or: java -jar issue-tracker.jar
```

Configuration via environment variables:

| Variable   | Default        | Meaning                          |
|------------|----------------|----------------------------------|
| `PORT`     | `8080`         | HTTP port to listen on           |
| `DB_FILE`  | `issue-tracker.db` | path to the SQLite database file |

Example:

```bash
PORT=9000 DB_FILE=/var/lib/issue-tracker.db ./start.sh
```

The frontend and the SQLite driver are inside the jar, so the unpacked folder
contains only `issue-tracker.jar` and `start.sh`.
