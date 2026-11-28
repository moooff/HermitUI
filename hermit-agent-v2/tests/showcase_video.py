"""Cut a recorded showcase run (tests/showcase.py --frames) into an MP4 for the project page.

    python3 tests/showcase_video.py <run>/<task>-frames out.mp4 [--ffmpeg PATH] [--max 30]

The recording runs in real time; the video keeps every frame but plays the waits faster:
typing 3x, the model writing 1.5x, a running command 2.5x, each step's span capped, so a long
compile or a slow model never fills the screen. --max (seconds) scales the whole cut down
further when it is still longer. Prints the chapter list (video seconds of each step's start,
with what the step did) for the page's CHAPTERS, and writes out.jpg, the last frame, as the poster.
Needs an ffmpeg with libx264 (pip install imageio-ffmpeg gives one).
"""
import json
import pathlib
import shutil
import subprocess
import sys
import tempfile


def arg(name, default):
    return sys.argv[sys.argv.index(name) + 1] if name in sys.argv else default


FPS = 30


def segments(events, t_first, t_last):
    """[(t_start, t_end, speed, cap)] over the recording from its state log."""
    marks = []  # (t, kind)
    for t, what in events:
        if what == "typing":
            marks.append((t, "typing"))
        elif what == "send":
            marks.append((t, "model"))
        elif what == "end":
            marks.append((t, "tail"))
        elif isinstance(what, list):
            marks.append((t, "run" if what[2] == "running" else "model"))
    segs, prev_t, prev_k = [], t_first, "lead"
    for t, k in marks:  # every state change starts a span, so the cap applies per step
        segs.append((prev_t, t, prev_k))
        prev_t, prev_k = t, k
    segs.append((prev_t, t_last, prev_k))
    rule = {"lead": (2, 0.6), "typing": (3, 2.5), "model": (1.5, 5.0), "run": (2.5, 3.0), "tail": (1, 3.0)}
    return [(a, b, *rule[k]) for a, b, k in segs if b > a]


def mapper(segs, squeeze):
    """Real time -> video time, piecewise linear."""
    pieces, v = [], 0.0
    for a, b, speed, cap in segs:
        length = min((b - a) / speed, cap) / (squeeze if speed > 1 else 1)
        pieces.append((a, b, v, length))
        v += length

    def f(t):
        for a, b, v0, ln in pieces:
            if t <= b:
                return v0 + (max(t, a) - a) / (b - a) * ln
        return pieces[-1][2] + pieces[-1][3]
    return f, v


def main():
    src, out = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
    ffmpeg = arg("--ffmpeg", shutil.which("ffmpeg") or "ffmpeg")
    frames = json.loads((src / "frames.json").read_text())
    events = json.loads((src / "events.json").read_text())
    t_first, t_last = frames[0][1], frames[-1][1] + 0.5
    segs = segments(events, t_first, t_last)
    f, total = mapper(segs, 1)
    limit = float(arg("--max", "30"))
    if total > limit:  # squeeze the sped-up parts until it fits
        fixed = sum(min((b - a) / s, c) for a, b, s, c in segs if s == 1)
        f, total = mapper(segs, max(1, (total - fixed) / max(0.1, limit - fixed)))
    # Frame i is shown from f(t_i) until the next one; sample that at FPS.
    times = [f(t) for _, t in frames]
    with tempfile.TemporaryDirectory() as tmp:
        lst = pathlib.Path(tmp) / "list.txt"
        lines, j = [], 0
        n_out = int(total * FPS) + 1
        for k in range(n_out):
            vt = k / FPS
            while j + 1 < len(frames) and times[j + 1] <= vt:
                j += 1
            lines.append(f"file '{(src / frames[j][0]).resolve()}'\nduration {1 / FPS:.6f}")
        lines.append(f"file '{(src / frames[-1][0]).resolve()}'")
        lst.write_text("\n".join(lines) + "\n")
        subprocess.run([ffmpeg, "-y", "-loglevel", "error", "-f", "concat", "-safe", "0", "-i", str(lst),
                        "-vf", "scale=1600:1000:flags=lanczos,format=yuv420p", "-r", str(FPS), "-c:v", "libx264",
                        "-preset", "slow", "-crf", arg("--crf", "26"), "-tune", "stillimage", "-movflags", "+faststart",
                        str(out)], check=True)
    shutil.copyfile(src / frames[-1][0], out.with_suffix(".jpg"))  # copyfile: the 9p mount refuses chmod
    # Chapters: the first moment of each step number, labelled by what the step did.
    results = json.loads((src.parent / "results.json").read_text())
    task = src.name.removesuffix("-frames")
    steps = {s["n"]: s for r in results if r["task"] == task for s in r["steps"]}
    seen, chapters = set(), []
    for t, what in events:
        if isinstance(what, list) and what[3] and what[3] not in seen:
            seen.add(what[3])
            s = steps.get(what[3], {})
            label = (s.get("code") or s.get("output") or s.get("kind", "")).strip().splitlines()[:1]
            chapters.append([round(f(t), 2), what[3], s.get("kind", ""), s.get("status", ""), label[0][:80] if label else ""])
    print(f"{out}: {total:.1f} s, {out.stat().st_size / 1e6:.2f} MB")
    for c in chapters:
        print("   ", json.dumps(c))


if __name__ == "__main__":
    main()
