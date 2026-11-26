#!/usr/bin/env python3
"""Generate docs/superpowers/reports/build-time-report.md from git commit
timestamps and task-metrics.json.

Method: a task's elapsed time = (time of its LAST commit) - (time of the previous
task's last commit in build order; the plan commit for the first task). That span
includes implementation, review and every fix round for the task. Known user
pauses are subtracted (overlap with the span). Spans over IDLE_FLAG_MIN minutes
after pause subtraction are flagged: they usually contain machine sleep/idle time
rather than work.
Run:  python3 docs/superpowers/reports/gen_build_report.py
"""
import json, subprocess, sys
from datetime import datetime, timedelta
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
HERE = Path(__file__).resolve().parent
IDLE_FLAG_MIN = 90

def git_time(h):
    out = subprocess.check_output(["git", "-C", str(ROOT), "show", "-s", "--format=%aI", h], text=True).strip()
    return datetime.fromisoformat(out)

def fmt(td):
    s = int(td.total_seconds()); neg = s < 0; s = abs(s)
    h, r = divmod(s, 3600); m, s = divmod(r, 60)
    return ("-" if neg else "") + (f"{h}h {m:02d}m" if h else f"{m}m {s:02d}s")

m = json.loads((HERE / "task-metrics.json").read_text())
pauses = [(datetime.fromisoformat(p["from"]), datetime.fromisoformat(p["to"])) for p in m["pauses"]]
plan_t = git_time(m["plan_commit"])
start_approx = datetime.fromisoformat(m["session_start_approx"])

def pause_overlap(a, b):
    tot = timedelta()
    for pf, pt in pauses:
        lo, hi = max(a, pf), min(b, pt)
        if hi > lo: tot += hi - lo
    return tot

rows, prev = [], plan_t
total_raw = total_net = timedelta()
flagged = []
for tid in m["build_order"]:
    t = m["tasks"][tid]
    if not t["commits"]:
        rows.append((tid, t, None, None, None, None)); continue
    times = [git_time(h) for h in t["commits"]]
    first, last = min(times), max(times)
    raw = last - prev
    paused = pause_overlap(prev, last)
    net = raw - paused
    total_raw += raw; total_net += net
    flag = net > timedelta(minutes=IDLE_FLAG_MIN)
    if flag: flagged.append((tid, net))
    rows.append((tid, t, last, raw, paused, net, flag))
    prev = last

done = [r for r in rows if r[2] is not None]
last_commit = max(r[2] for r in done)
lines = []
A = lines.append
A("# RFI Portal: Build Time Report")
A("")
A(f"_Generated {datetime.now().astimezone().isoformat(timespec='seconds')} by `gen_build_report.py` from git history and `task-metrics.json`._")
A("")
A("## Summary")
A("")
A(f"| Measure | Value |")
A(f"|---|---|")
A(f"| Brainstorming + design + plan (session start approx. {start_approx:%H:%M} to plan commit {plan_t:%H:%M}, 2026-11-25) | {fmt(plan_t - start_approx)} (start time approximate) |")
A(f"| Build wall-clock (plan commit to last task commit {last_commit:%Y-%m-%d %H:%M}) | {fmt(last_commit - plan_t)} |")
A(f"| Minus user pause(s) | {fmt(sum((pause_overlap(plan_t, last_commit),), timedelta()))} |")
A(f"| **Build time excluding pauses** | **{fmt(total_net)}** |")
A(f"| Tasks completed | {len(done)} of {len(rows)} |")
A(f"| Tasks with fix rounds after review | {sum(1 for r in done if r[1]['fix_rounds']>0)} of {len(done)} (total fix rounds: {sum(r[1]['fix_rounds'] for r in done)}) |")
if flagged:
    A(f"| Spans flagged as containing idle/sleep time (> {IDLE_FLAG_MIN} min) | " + ", ".join(f"{t} ({fmt(n)})" for t, n in flagged) + " |")
A("")
A("## Per-task time")
A("")
A("Time per task = last commit of the task minus the last commit of the previous task in build order. It covers implementation, independent review and all fix rounds. Tasks are listed in build order (T8A before T8, T17-T24 before T16/T25).")
A("")
A("| Task | Name | Commits | Fix rounds | Last commit | Elapsed (raw) | Pause removed | **Elapsed (net)** | Tests at completion |")
A("|---|---|---|---|---|---|---|---|---|")
for r in rows:
    tid, t = r[0], r[1]
    if r[2] is None:
        A(f"| {tid} | {t['name']} | - | - | pending | - | - | - | - |"); continue
    _, _, last, raw, paused, net, flag = r
    A(f"| {tid} | {t['name']} | {len(t['commits'])} | {t['fix_rounds']} | {last:%m-%d %H:%M} | {fmt(raw)} | {fmt(paused) if paused else '-'} | **{fmt(net)}**{' ⚠' if flag else ''} | {t['tests']} |")
A("")
A("⚠ = the span is longer than 90 minutes after removing the known pause; it most likely includes time the machine was asleep or heavily loaded (for example the harness reported about 4.2 hours for the Task 22 implementer overnight). Treat those rows as upper bounds.")
A("")
A("## What the reviews found (per task)")
A("")
for r in done:
    t = r[1]
    if t["notes"]:
        A(f"- **{r[0]} {t['name']}** ({t['fix_rounds']} fix round{'s' if t['fix_rounds']!=1 else ''}): {t['notes']}")
A("")
A("## Method and caveats")
A("")
A("- Clock source: git author timestamps of each task's commits (local time, CST). Fix-round commits are included, so a task's time includes review and rework.")
A("- Subagents ran one at a time (no parallel implementers), so wall-clock is also the sum of agent working time plus the controller's own coordination time.")
A("- The user paused the build once (19:20 to 22:37 on 2026-11-25) because of a session token limit. That window is subtracted.")
A("- Idle/sleep time cannot be separated from work using commit times alone; flagged rows are upper bounds.")
A("- Token usage was not tracked per task.")
out = HERE / "build-time-report.md"
out.write_text("\n".join(lines) + "\n")
print(f"wrote {out}")
print(f"net build time: {fmt(total_net)}  tasks done: {len(done)}/{len(rows)}")
