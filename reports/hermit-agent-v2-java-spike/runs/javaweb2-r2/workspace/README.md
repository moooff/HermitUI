# Todo Web App

A small todo app built to test Java development: a JDK-only backend
(`com.sun.net.httpserver`, no frameworks), SQLite storage via JDBC, and a
single-page Vue 3 frontend served by the backend itself (no CDN).

## Layout

```
src/TodoApp.java     the whole backend (HTTP server + SQLite + static files)
static/index.html    the Vue 3 frontend
static/vue.global.prod.js  Vue 3 global build, served locally
run.sh               compile and start the server
test.sh              start the server, test every endpoint, stop it
todos.db             SQLite database (created on first start)
```

## Run

```sh
./run.sh            # compiles to build/ and starts on http://localhost:8080
PORT=9000 ./run.sh  # or pick another port
```

Open http://localhost:8080 for the todo page.

## API

| Method | Path             | Body                 | Result                          |
|--------|------------------|----------------------|---------------------------------|
| GET    | /api/todos       | —                    | `200` JSON array of todos       |
| POST   | /api/todos       | `{"title": "..."}`   | `201` the created todo          |
| PUT    | /api/todos/{id}  | —                    | `200` the todo with `done` flipped |
| DELETE | /api/todos/{id}  | —                    | `204` no content                |

Todos are `{"id": 1, "title": "Buy milk", "done": false}`.
Errors return a JSON `{"error": "..."}` with `400`, `404` or `405`.

## Test

```sh
./test.sh
```

Compiles the app, starts it on :8080, exercises every endpoint with curl
(create, list, toggle, delete, plus 400/404/405 paths and the static page),
prints PASS/FAIL per check, stops the server, and exits non-zero on any
mismatch.

## Requirements

- Java 21 (JDK)
- SQLite JDBC driver at `/usr/share/java/sqlite-jdbc.jar`
- bash, curl, jq (for the test script)
