# Issue Tracker

A small issue-tracker web app built as a realistic test of Java development.

- **Backend:** Java 21, JDK only (`com.sun.net.httpserver`) plus the SQLite JDBC driver. No frameworks.
- **Frontend:** Vue 3 (single `index.html`, served by the backend, no CDN).
- **Storage:** SQLite, schema created on startup.

## Layout

```
src/main/java/it/
  Main.java                 entry point (port, db file from env)
  model/                    Project, Issue, Comment
  repository/Db.java        JDBC layer, prepared statements, schema
  service/Service.java      business rules (throws ServiceException -> HTTP status)
  http/                     ApiHandler (REST routing), StaticHandler, Json (mini codec)
static/                     index.html, vue.global.prod.js
src/test/java/it/service/   JUnit 5 unit tests for the service rules
build.sh                    compile, run unit tests, build the jar + zip
api-test.sh                 end-to-end API test with curl (fresh db)
```

## Build and test

Requires Java 21+ and the two jars on the system (overridable via env):

- `SQLITE_JDBC` (default `/usr/share/java/sqlite-jdbc.jar`)
- `JUNIT` (default `/usr/share/java/junit-platform-console-standalone.jar`)

```sh
./build.sh
```

This compiles main + tests, runs the JUnit tests, builds `issue-tracker.jar`
(frontend + SQLite driver bundled inside) and packages `dist/issue-tracker-1.0.zip`.

Run the API tests against the built jar:

```sh
./api-test.sh                 # uses ./issue-tracker.jar
./api-test.sh path/to.jar     # or any built jar
```

`api-test.sh` starts the server on a fresh database, exercises every endpoint
(including the 400/404/409 error cases) with `curl`, stops the server, and exits
non-zero on any mismatch.

## Business rules

- Issue status moves only `open -> in_progress -> done`, or `in_progress -> open`;
  any other change is rejected with **409**.
- An issue title is required (**400** if missing/blank).
- Deleting a project that still has issues that are not `done` is rejected with **409**.

## REST API (JSON)

| Method | Path | Notes |
|---|---|---|
| `POST` | `/api/projects` | create project `{name}` (name must be unique) |
| `GET` | `/api/projects` | list projects |
| `GET` | `/api/projects/{id}` | one project |
| `PUT` | `/api/projects/{id}` | rename project `{name}` |
| `DELETE` | `/api/projects/{id}` | delete project (409 if it has non-done issues) |
| `GET` | `/api/projects/{id}/stats` | issue counts per status |
| `POST` | `/api/projects/{id}/issues` | create issue `{title, description, priority}` |
| `GET` | `/api/projects/{id}/issues` | list issues; filters `?status=`, `?priority=`, `?q=`; paging `?limit=`, `?offset=` |
| `GET` | `/api/issues/{id}` | one issue |
| `PUT` | `/api/issues/{id}` | update `{title, description, priority}` |
| `PATCH` | `/api/issues/{id}/status` | change status `{status}` |
| `DELETE` | `/api/issues/{id}` | delete issue |
| `POST` | `/api/issues/{id}/comments` | add comment `{body}` |
| `GET` | `/api/issues/{id}/comments` | list comments |

## Run

```sh
java -jar issue-tracker.jar
# or, from the zip:
./start.sh
```

The app serves the frontend at `/` and the API under `/api`.

### Environment variables

- `PORT` — listen port (default `8080`)
- `DB_FILE` — SQLite database file (default `issue-tracker.db`)
- `WEB_ROOT` — directory served for the frontend (default `static`, only relevant
  when running from an unpacked source layout; the jar bundles the frontend)

## Deploy

`dist/issue-tracker-1.0.zip` is self-contained. Unzip it anywhere with Java 21+
and start it — nothing else is installed, the frontend and the SQLite driver are
inside the jar:

```sh
unzip issue-tracker-1.0.zip
cd <unzipped dir>
java -jar issue-tracker.jar      # or ./start.sh
```

Example:

```sh
PORT=9000 DB_FILE=/tmp/it.db java -jar issue-tracker.jar
```
