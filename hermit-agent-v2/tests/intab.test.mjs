// The model in this tab (wllama build, DESIGN §11): the pure parts shared with the endpoint
// path (tool-call deltas) and the in-tab helpers. Run: node tests/intab.test.mjs
import { check, section, report } from "./check.mjs";
import X from "./extract.mjs";

section("1. mergeToolCallDeltas (shared by streamChat and streamInTab)");
{
    const calls = [];
    check("no deltas: false, nothing added", X.mergeToolCallDeltas(calls, undefined) === false && X.mergeToolCallDeltas(calls, []) === false && calls.length === 0);
    X.mergeToolCallDeltas(calls, [{ index: 0, id: "call_1", function: { name: "run_shell", arguments: "" } }]);
    X.mergeToolCallDeltas(calls, [{ index: 0, function: { arguments: "{\"command\": " } }]);
    X.mergeToolCallDeltas(calls, [{ index: 0, function: { arguments: "\"uname -m\"}" } }]);
    check("pieces of one call's arguments are joined", calls.length === 1 && calls[0].name === "run_shell" && calls[0].id === "call_1" && JSON.parse(calls[0].arguments).command === "uname -m");
    X.mergeToolCallDeltas(calls, [{ index: 1, id: "call_2", function: { name: "finish", arguments: { answer: "ok" } } }]);
    check("a whole call with object arguments", calls.length === 2 && calls[1].arguments === "{\"answer\":\"ok\"}");
    X.mergeToolCallDeltas(calls, [{ index: 0, id: "call_1", function: { name: "run_shell", arguments: "" } }]);
    check("a repeated id and name don't double", calls[0].name === "run_shell" && calls[0].id === "call_1" && JSON.parse(calls[0].arguments).command === "uname -m");
    const unordered = [];
    X.mergeToolCallDeltas(unordered, [{ index: 1, function: { name: "b" } }, { index: 0, function: { name: "a" } }, null, "x"]);
    check("sorted by index; junk entries skipped", unordered.map(c => c.name).join() === "a,b");
    const noIndex = [];
    X.mergeToolCallDeltas(noIndex, [{ id: "x1", function: { name: "read_file", arguments: "{\"pa" } }]);
    X.mergeToolCallDeltas(noIndex, [{ id: "x1", function: { arguments: "th\": \"a\"}" } }]);
    check("without an index, matched by id", noIndex.length === 1 && JSON.parse(noIndex[0].arguments).path === "a");
}

section("2. normalizeGgufUrl, ggufFileName");
{
    check("hf: shorthand", X.normalizeGgufUrl("hf:Qwen/Qwen3-4B-GGUF/Qwen3-4B-Q4_K_M.gguf") === "https://huggingface.co/Qwen/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf");
    check("a Hugging Face /blob/ page becomes /resolve/", X.normalizeGgufUrl("https://huggingface.co/a/b/blob/main/m.gguf") === "https://huggingface.co/a/b/resolve/main/m.gguf");
    check("a direct link stays", X.normalizeGgufUrl(" https://example.org/x/m.gguf?download=1 ") === "https://example.org/x/m.gguf?download=1");
    let threw = [];
    for (const bad of ["", "m.gguf", "https://example.org/m.bin", "https://h/m-00001-of-00003.gguf", "ftp://h/m.gguf"]) { try { X.normalizeGgufUrl(bad); } catch (e) { threw.push(bad); } }
    check("empty, not a URL, not a .gguf, split, not http(s): refused", threw.length === 5, threw);
    check("file name, decoded", X.ggufFileName("https://h/a/My%20Model.gguf?x=1") === "My Model.gguf");
    check("file name with a malformed escape: raw", X.ggufFileName("https://h/a/m%E0.gguf") === "m%E0.gguf");
}

section("3. textOnlyContent");
{
    check("a string stays", X.textOnlyContent("hi") === "hi");
    const t = X.textOnlyContent([{ type: "text", text: "look" }, { type: "image_url", image_url: { url: "data:," } }, { type: "image_url", image_url: { url: "data:," } }]);
    check("images become a count; the text stays", t.startsWith("look\n") && t.includes("2 images not shown"), t);
    check("text parts only: joined, no note", X.textOnlyContent([{ type: "text", text: "a" }, { type: "text", text: "b" }]) === "a\nb");
}

report();
