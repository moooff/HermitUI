"use strict";
function hoisted() { return later(); }
function later() { return 1; }
const { a, b: [c, ...rest], ...others } = { a: 1, b: [2, 3] };
let x = 1; x += a + c + rest.length + Object.keys(others).length;
class K extends Array { #p = 1; static s = 2; m() { return this.#p + K.s; } static { const z = 1; void z; } }
try { JSON.parse("{"); } catch ({ message }) { console.log(message); }
try { null.x; } catch (e) { console.log(e); } finally { hoisted(); }
outer: for (const i of [1]) { for (let j in {}) { void i, j; continue outer; } }
const f = (p = 1, { q } = {}) => p + q;
const o = { m() { return 1; }, ['k' + x]: 2, n: function named() { return named; } };
if (typeof notDefinedButTypeof === "undefined") { f(); }
const t = `${x}`; o?.m?.(); new Promise(r => setTimeout(r, 1)); void t;
var v1; { var v2 = 1; } v2; v1;
document.querySelector("#a"); fetch("/x"); window.alert; localStorage; Vue.createApp; structuredClone({});
label2: { break label2; }
let [d1 = x] = []; void d1;
({ a: x } = { a: 2 });
async function* gen() { for await (const y of []) yield y; } gen();
const { createApp } = Vue; createApp({ data() { return { n: 1 }; }, methods: { go() { this.n++; } } });
