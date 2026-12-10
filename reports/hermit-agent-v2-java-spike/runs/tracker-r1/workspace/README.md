# Issue Tracker

A small issue-tracker web app built as a realistic Java exercise: Java 21 with **only the
JDK and the SQLite JDBC driver** — no frameworks. The backend is a single self-contained
jar; the frontend is a Vue 3 single page served by the backend (no CDN).

## Layout

```
src/main/java/it/
  Main.java                 entry point (HttpServer, schema on startup)
  model/Models.java         Project, Issue, Comment
  repository/Repository.java  JDBC with prepared statements, schema creation
  service/Service.java      business rules (status machine, validation, 409/400/404)
  http/ApiHandler.java      REST endpoints (JSON)
  http/Json.java            tiny JSON encode/parse
  http/ClasspathStaticHandler.java  serves the frontend from inside the jar
  http/StaticHandler.java   (dev) serves static/ from disk
static/
  index.html                Vue 3 SPA
  vue.global.prod.js        Vue 3 (bundled, no CDN)
src/test/java/it/service/ServiceTest.java   JUnit unit tests for the service rules
build.sh                    compile + unit tests + build the bundle
api-test.sh                 end-to-end API test (curl), incl. error cases
dist/                       build output: issue-tracker-1.0.zip
```

## Build

Requires a JDK 21+ and the SQLite JDBC driver and JUnit console jar (on this machine at
`/usr/share/java/sqlite-jdbc.jar` and `/usr/share/java/junit-platform-console-standalone.jar`).

```bash
./build.sh
```

This compiles the main sources, compiles and runs the JUnit unit tests, then packages
`issue-tracker.jar` (app classes + frontend + the SQLite driver) and
`dist/issue-tracker-1.0.zip`.

## Test

- Unit tests (service rules): run by `build.sh`, or manually:
  ```bash
  javac -cp out:/usr/share/java/sqlite-jdbc.jar:/usr/share/java/junit-platform-console-standalone.jar \
        -d test-out $(find src/test/java -name '*.java')
  java -jar /usr/share/java/junit-platform-console-standalone.jar execute \
        --class-path out:test-out:/usr/share/java/sqlite-jdbc.jar --scan-class-path
  ```
- End-to-end API tests: `api-test.sh` starts the server on a fresh database, exercises
  every endpoint with curl (including the 400/404/409 error cases), then stops it and
  fails on any mismatch.
  ```bash
  PORT=8090 DB=/tmp/it-test.db ./api-test.sh java -jar dist/issue-tracker.jar
  ```

## Deploy

Unzip the bundle on any machine with Java 21+ (nothing else needed — the frontend and the
SQLite driver are inside the jar):

```bash
unzip issue-tracker-1.0.zip
./start.sh                 # or: java -jar issue-tracker.jar
```

Then open `http://localhost:8080`.

Configuration via environment variables:

| Variable | Default         | Meaning                        |
|----------|-----------------|--------------------------------|
| `PORT`   | `8080`          | HTTP port to listen on         |
| `DB`     | `issue-tracker.db` | SQLite database file path   |

```bash
PORT=9000 DB=/tmp/my.db ./start.sh
```

The database schema is created automatically on first start.

## API

All endpoints are JSON under `/api`.

Projects:
- `POST /api/projects` `{name}` → 201 (400 blank, 409 duplicate)
- `GET /api/projects` → `{projects:[...]}`
- `GET /api/projects/{id}` → project (404)
- `PUT /api/projects/{id}` `{name}` → rename (400 blank, 409 duplicate, 404)
- `DELETE /api/projects/{id}` → 200 (409 if it still has non-done issues, 404)
- `GET /api/projects/{id}/stats` → `{open, in_progress, done}` (404)

Issues:
- `POST /api/projects/{id}/issues` `{title, description, priority}` → 201 (400 no title / bad priority, 404)
- `GET /api/projects/{id}/issues?status=&priority=&q=&limit=&offset=` → `{issues:[...], total}` (400 bad filter)
- `GET /api/issues/{id}` → issue (404)
- `PUT /api/issues/{id}` `{title, description, priority}` → update (400/404)
- `PATCH /api/issues/{id}/status` `{status}` → 200 (409 illegal transition, 400 bad value, 404)
- `DELETE /api/issues/{id}` → 200 (404)

Comments:
- `POST /api/issues/{id}/comments` `{body}` → 201 (400 blank, 404)
- `GET /api/issues/{id}/comments` → `{comments:[...]}` (404)

Status machine: `open → in_progress → done`, or `in_progress → open`. Any other change is
rejected with **409**.

## Frontend

Pick or create a project, see a three-column board (one per status), create issues, move
them between statuses (the server's error is shown when a move isn't allowed), open an
issue to view and add comments, and filter/search with status, priority and text.
