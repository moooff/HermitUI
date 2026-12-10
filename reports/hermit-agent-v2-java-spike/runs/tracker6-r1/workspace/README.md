# Issue Tracker

A small issue-tracker web app: Java 21 backend (JDK only + SQLite JDBC), a Vue 3
frontend served by the backend, JUnit unit tests and a curl-based API test suite.

## Layout

```
src/main/java/tracker/
  Main.java              entry point: HTTP server, env config, static dir
  model/                 records, enums (Status, Priority), ApiException
  repository/            JDBC repositories (prepared statements), Db (schema)
  service/               business rules (status workflow, project rules)
  http/                  HttpHandler (routing + JSON), Json (parse/escape)
static/                  index.html (Vue 3 SPA) + vue.global.prod.js
src/test/java/           JUnit 5 service tests
build.sh                 compile, run tests, build jar + zip
api-test.sh              end-to-end API test (curl)
ui-test.sh               end-to-end frontend test (check-page)
start.sh                 run the built jar
```

## Requirements

- Java 21 or newer (JDK).
- For building/testing on this machine: the SQLite JDBC driver and the JUnit
  console launcher (both under `/usr/share/java/`). Override with
  `SQLITE_JDBC=...` and `JUNIT_JAR=...` if they live elsewhere.
- `python3` (to assemble the zip) and `jq` (used by `api-test.sh`).

## Build

```sh
./build.sh
```

This compiles the main and test sources, runs the JUnit tests, then produces:

- `dist/issue-tracker.jar` — self-contained: app classes + SQLite driver + frontend
- `dist/issue-tracker-1.0.zip` — deployment bundle (jar + `start.sh` + this README)

## Run

```sh
./start.sh                 # or: java -jar dist/issue-tracker.jar
```

Then open <http://localhost:8080>.

Configuration via environment variables:

| Variable     | Default      | Meaning                          |
|--------------|--------------|----------------------------------|
| `PORT`       | `8080`       | HTTP port                        |
| `DB_PATH`    | `tracker.db` | SQLite database file (path)     |
| `STATIC_DIR` | *(bundled)*  | Frontend directory, if not using the copy inside the jar |

The frontend and the SQLite driver are packaged inside the jar, so the app runs
on any machine with Java 21+ and nothing else installed.

## Tests

```sh
./build.sh                 # runs the JUnit service tests during the build
./api-test.sh              # starts the app on a fresh DB, hits every endpoint
./ui-test.sh               # drives the frontend with check-page
```

`api-test.sh` covers the happy paths and the error cases (400 bad input, 404
missing resources, 409 illegal status transitions and project deletion with
open issues). It starts its own server on a fresh database, stops it, and exits
non-zero on any mismatch.

`ui-test.sh` starts the app and drives the Vue frontend with `check-page`:
create a project, create an issue, move it between statuses, open an issue and
add a comment, and confirm the error banner shows on a bad input. It uses its
own port (`UI_PORT`, default 8091) and a fresh database, and exits non-zero on
any failure.

### Proving the deployment bundle

Unpack the zip into a fresh folder outside the project and test the unpacked
jar directly:

```sh
mkdir /tmp/probe && unzip dist/issue-tracker-1.0.zip -d /tmp/probe
JAR=/tmp/probe/issue-tracker.jar API_PORT=8093 ./api-test.sh
```

All 63 API tests pass against the unpacked jar, confirming the bundle is
self-contained (frontend and SQLite driver included in the jar).

## REST API

All bodies are JSON. Errors are `{"error": "message"}`.

| Method & path | Description |
|---|---|
| `POST /api/projects` | Create project (`name` required). 409 on duplicate name. |
| `GET /api/projects` | List projects. |
| `GET /api/projects/{id}` | Get one project. 404 if missing. |
| `PUT /api/projects/{id}` | Rename (`name`). 409 if the name is taken by another project. |
| `DELETE /api/projects/{id}` | Delete. 409 if it still has issues that are not done. |
| `GET /api/projects/{id}/issues` | List issues. Filters: `?status=`, `?priority=`, `?q=` (title/description). Paging: `?limit=` (1–500), `?offset=`. |
| `POST /api/projects/{id}/issues` | Create issue (`title` required, `priority` low/medium/high). |
| `GET /api/issues/{id}` | Get one issue. |
| `PUT /api/issues/{id}` | Update title/description/priority. |
| `PATCH /api/issues/{id}/status` | Change status (`status`). 409 on illegal transition. |
| `DELETE /api/issues/{id}` | Delete issue. |
| `GET /api/issues/{id}/comments` | List comments. |
| `POST /api/issues/{id}/comments` | Add comment (`body` required). |
| `GET /api/projects/{id}/stats` | Issue counts per status: `{"open":n,"in_progress":n,"done":n}`. |

### Status workflow

`open → in_progress → done`, and `in_progress → open`. Any other transition
(e.g. `open → done` or anything out of `done`) is rejected with `409`.

## Deploy

Unzip the bundle anywhere and run it:

```sh
unzip issue-tracker-1.0.zip
cd <extracted folder>
./start.sh            # or: java -jar issue-tracker.jar
```

No build tools or extra libraries are needed at deploy time — just Java 21+.
