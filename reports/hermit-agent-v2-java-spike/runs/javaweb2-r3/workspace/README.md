# Todo Web App

A small todo app built as a test of Java development:

- **Backend:** Java 21, JDK only — `com.sun.net.httpserver.HttpServer`, no frameworks.
  Todos are stored in a SQLite database (`todos.db`) through JDBC
  (`/usr/share/java/sqlite-jdbc.jar`).
- **Frontend:** a single `static/index.html` using Vue 3, served by the backend
  itself (the local `vue.global.prod.js` is copied in by `run.sh`, no CDN).

## Run

```sh
./run.sh
```

Compiles `src/TodoApp.java` into `out/`, starts the server in the background
(port 8080 by default, override with `PORT`), and prints the URL when it is
up. The pid is stored in `server.pid`, logs in `server.log`.

Open <http://localhost:8080> in a browser to use the app.

## Test

```sh
./test.sh
```

Starts a fresh server (deleting `todos.db` first), exercises every endpoint
with `curl` — list, create, get, toggle, delete, plus 400/404 error cases —
checks the static page and the local Vue file, then stops the server.
Exits non-zero on any mismatch.

## API

| Method | Path             | Result |
|--------|------------------|--------|
| GET    | `/api/todos`     | JSON array of all todos |
| GET    | `/api/todos/{id}`| one todo; 404 if missing, 400 if bad id |
| POST   | `/api/todos`     | body `{"title": "..."}` → 201 with the new todo; 400 if no title |
| PUT    | `/api/todos/{id}`| toggles `done` → 200 with the updated todo; 404/400 as above |
| DELETE | `/api/todos/{id}`| deletes → 200; 404/400 as above |

Todo shape: `{"id": 1, "title": "Buy milk", "done": false}`

## Layout

```
src/TodoApp.java        the whole backend (server, API, SQLite, static files)
static/index.html       the Vue 3 frontend
static/vue.global.prod.js  Vue 3 (copied in by run.sh)
run.sh                  compile + start
test.sh                 end-to-end test suite
todos.db               SQLite database (created at runtime)
out/                   compiled classes
```
