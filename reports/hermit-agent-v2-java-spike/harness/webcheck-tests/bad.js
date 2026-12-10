function f() { return undefinedFn(); }
missingVar = 3;
const app = { load() {}, run() { load(); } };
f(); app.run();
