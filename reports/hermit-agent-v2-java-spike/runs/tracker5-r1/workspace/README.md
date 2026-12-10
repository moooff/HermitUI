# Issue Tracker

A small issue tracker web app written as a realistic test of Java development.
Backend is **Java 21** using only the JDK (`com.sun.net.httpserver`) and the
SQLite JDBC driver — no frameworks. The frontend is a single **Vue 3** page
served by the backend (no CDN).

## Features

- Projects: create, list, rename, delete. A project's name is unique.
- Issues: create, list (with `?status=`, `?priority=`, `?q=` text search and
  `?limit=`/`?offset=` paging), update, change status, delete.
- Comments on issues: add and list.
- Per-status counts per project: `GET /api/projects/{id}/stats`.
- Business rules enforced by the service layer:
  - Status moves only `open → in_progress → done`, or `in_progress → open`.
    Any other change is rejected with **409**.
  - An issue title is required (**400** if missing).
  - Deleting a project that still has issues that aren't `done` is rejected
    with **409**.

## Project layout

```
src/main/java/issuetracker/
  model/          Project, Issue, Comment (POJOs)
  repository/     Repository (JDBC, prepared statements), NotFound, Conflict
  service/        Service (business rules)
  http/           Json, HttpUtil, ApiHandler, StaticHandler
  Main.java       entry point
src/test/java/issuetracker/service/ServiceTest.java
static/index.html Vue 3 frontend
build.sh          compile, run unit tests, build the bundle
api-test.sh       end-to-end API test (curl)
start.sh          runs the jar from its directory
```

## Requirements

- Java 21 (JDK)
- SQLite JDBC driver at `/usr/share/java/sqlite-jdbc.jar`
  (override with `SQLITE_JDBC`)
- Vue 3 at `/usr/share/javascript/vue/vue.global.prod.js`
  (override with `VUE_JS`)
- JUnit 5 at `/usr/share/java/junit-platform-console-standalone.jar`
  (override with `JUNIT_JAR`; unit tests are skipped if absent)

## Build

```bash
./build.sh
```

This compiles the main sources, compiles and runs the JUnit service tests,
then builds:

- `dist/issue-tracker.jar` — runnable jar with the frontend and the SQLite
  driver merged in (so `java -jar` works with nothing else on the classpath).
- `dist/issue-tracker-1.0.zip` — the deployable bundle (jar + `start.sh`).

## Run

From the project (uses the freshly built jar):

```bash
java -jar dist/issue-tracker.jar
```

or

```bash
./start.sh
```

Configuration via environment variables:

- `PORT` — HTTP port (default `8080`)
- `DB_FILE` — path to the SQLite database file (default `issue-tracker.db`)

Example:

```bash
PORT=9000 DB_FILE=/var/data/issue-tracker.db java -jar dist/issue-tracker.jar
```

Open <http://localhost:8080> in a browser.

## Tests

Unit tests (service rules):

```bash
./build.sh          # runs the JUnit tests as part of the build
```

End-to-end API test. Starts the server on a fresh database, exercises every
endpoint (including the error cases), stops the server, and exits non-zero on
any mismatch:

```bash
./api-test.sh
```

Useful overrides: `PORT`, `BASE_URL`, `JAR`, `DB_FILE`.

## Deploy

The bundle is self-contained: the frontend and the SQLite driver are inside
the jar. Unzipped on any machine with Java 21 or newer, it starts with nothing
else installed:

```bash
unzip issue-tracker-1.0.zip -d issue-tracker
cd issue-tracker
./start.sh          # or: java -jar issue-tracker.jar
```

Set `PORT` and `DB_FILE` as shown above.
