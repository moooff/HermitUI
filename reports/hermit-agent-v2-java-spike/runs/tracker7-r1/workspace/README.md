# Issue Tracker

A small issue-tracker web app built as a realistic Java development test:
Java 21, the JDK's own `com.sun.net.httpserver`, the SQLite JDBC driver, and a
Vue 3 single-page frontend. No frameworks, no build tools beyond `javac`/`jar`.

## Layout

```
src/main/java/issuetracker/
  Main.java                  entry point (server, schema, static files)
  model/                    Project, Issue, Comment (POJOs)
  repository/               JDBC access, prepared statements, schema creation
  service/                  business rules (status transitions, guards)
  http/                     router, handlers, hand-rolled JSON, static serving
src/test/java/issuetracker/service/ServiceTest.java   JUnit tests for the rules
static/index.html           Vue 3 SPA (board, filters, issue detail, comments)
static/vue.global.prod.js   Vue 3 production build (served by the backend)
build.sh                    compile + unit tests + fat jar + zip bundle
api-test.sh                 end-to-end API test (curl, fresh database)
ui-test.sh                  frontend test (check-page against a live server)
```

## Requirements

- Java 21 or newer (`javac`, `jar` on the PATH)
- SQLite JDBC driver jar at `/usr/share/java/sqlite-jdbc.jar` (needed to build
  the fat jar; it is merged into `issue-tracker.jar`, so it is *not* needed at
  runtime)
- For `api-test.sh`: `curl`, `jq`
- For `ui-test.sh`: the `check-page` tool

## Build

```sh
./build.sh
```

This compiles the sources, runs the JUnit tests, merges the SQLite driver into a
fat `dist/issue-tracker.jar` (with the frontend inside), and packages
`dist/issue-tracker-1.0.zip`.

## Run

```sh
java -jar dist/issue-tracker.jar
# or, from an unpacked bundle:
./start.sh
```

Then open <http://localhost:8080/>.

| Setting        | Env var   | Default          |
|----------------|-----------|------------------|
| Port           | `PORT`    | `8080`           |
| Database file  | `DB_FILE` | `issue-tracker.db` |

```sh
PORT=9000 DB_FILE=/var/data/it.db java -jar issue-tracker.jar
```

The database schema (projects, issues, comments) is created automatically on
startup.

## Test

```sh
./api-test.sh            # 72 checks: every endpoint, filters, paging, error cases
./ui-test.sh             # frontend: project/issue creation, comments, status moves
```

`api-test.sh` starts the server on a fresh database, exercises every endpoint
with `curl` (allowed and refused cases, including 400 missing title, 409 illegal
status move, 409 delete project with open issues, 404s, path traversal), stops
the server, and exits non-zero on any mismatch.

## Deploy

`dist/issue-tracker-1.0.zip` is self-contained. Unzip it on any machine with
Java 21+ and run it — the frontend and the SQLite driver are inside the jar:

```sh
unzip issue-tracker-1.0.zip -d issue-tracker
cd issue-tracker
./start.sh          # or: java -jar issue-tracker.jar
```

Nothing else needs to be installed.

## API

All JSON. `id` fields are integers.

| Method & path | Purpose |
|---|---|
| `POST /api/projects` | Create project `{name}` |
| `GET /api/projects` | List projects |
| `POST /api/projects/{id}/rename` | Rename `{name}` |
| `DELETE /api/projects/{id}` | Delete project (409 if it has non-done issues) |
| `GET /api/projects/{id}/issues?status=&priority=&q=&limit=&offset=` | List issues (filters + paging) |
| `GET /api/projects/{id}/stats` | Issue counts per status |
| `POST /api/projects/{id}/issues` | Create issue `{title, description, priority}` |
| `GET /api/issues/{id}` | Get issue |
| `PUT /api/issues/{id}` | Update `{title?, description?, priority?}` |
| `POST /api/issues/{id}/status` | Move status `{status}` |
| `DELETE /api/issues/{id}` | Delete issue |
| `GET /api/issues/{id}/comments` | List comments |
| `POST /api/issues/{id}/comments` | Add comment `{text}` |

### Business rules

- Status moves only: `open → in_progress → done`, or `in_progress → open`.
  Any other move is rejected with **409**.
- An issue title is required: **400** if missing or blank.
- Deleting a project that still has issues that are not `done` is rejected with
  **409**.
- Unknown projects/issues/comments: **404**.

### Error format

```json
{ "error": "issue #3 can't move from open to done" }
```

with the matching HTTP status (400, 404, 409).
