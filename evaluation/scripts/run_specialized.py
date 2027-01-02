"""Offline diagnostics for fixed, reviewed fixtures only. No service or arbitrary source input."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import random
import subprocess
import tempfile
import time
import zipfile

import frozen_cases as cases
from run_model_eval import method_entry
from summarize_results import STRATEGIES, counterexamples, trace_checks

ROOT = Path(__file__).resolve().parents[2]
SEED = 20261229
BUDGET = 12000
PINS = {
    "counterexample/array-max-01/bug-init-zero/Solution.java": "48a9a72ea83fe5f25419e81611998cc81addfd1b4ea199b0c25ba9f4be00e06c",
    "counterexample/array-max-01/bug-skip-last/Solution.java": "78ee7413bb36532447b3b7b9571bae6b7add17e59c8f044ed8c661949d29b31a",
    "counterexample/array-max-01/reference/Solution.java": "b84e4c2d7e05f5278fbf93106c7122b641bdcb3d1d98d85da0ae9f40bb505ffb",
    "counterexample/binary-search-01/bug-left-mid-loop/Solution.java": "0aed26e876bbb6ba552bfbd9d868ca4a5cea21e6a1ebc77fef7dfda7d2854746",
    "counterexample/binary-search-01/bug-strict-less/Solution.java": "d61bfd6b9c119811b6626b7e7b9e0e3cad1f351d38bfd0f09210089e93497c41",
    "counterexample/binary-search-01/bug-wrong-not-found/Solution.java": "20cc7731a4e967040b79da78c8ca9c7a5502071195d594c1e53f921aa004f308",
    "counterexample/binary-search-01/reference/Solution.java": "208ee1f5419ca36fd02b989b37941d035d86c32126bb0e801ff10612a869fa1e",
    "counterexample/count-positive-01/bug-count-zero/Solution.java": "415e7686d5cfc5a2ef43541f3fa09bc5c6ea7e43068a6eaa6369ef051ed1cf5c",
    "counterexample/count-positive-01/reference/Solution.java": "b38653e459a685b35350c2bbe4b17d659dd45cb9385d77ead3765a4e1ba45d54",
    "count": "d404d0c39a9aed39b950f9a8e033fbb931278776f39db5444a43b72ce164488f",
    "fact": "b304ad61f806f837ab25396d8a16e9624ec3050930b1cd85c4472c17e523a00f",
    "loop": "807ed427e9f840fed86f0ec90e48c1c47c58e4bee1ca08a40dcda641aa9a318c",
    "objects": "651439ba913e0031666ca7d05949a26500907212dc5ac697e8b3e5781dde6684",
}


def compile_fixed(folder, name, code, key):
    if hashlib.sha256(code.encode()).hexdigest() != PINS[key]:
        raise ValueError(f"Unreviewed fixture {key}")
    folder.mkdir()
    (folder / (name + ".java")).write_text(code, encoding="utf8", newline="\n")
    subprocess.run(["javac", "-g", "-proc:none", "-encoding", "UTF-8", name + ".java"],
                   cwd=folder, check=True, timeout=20)


def traces(tmp):
    jar, = (ROOT / "runner-java/target").glob("*.jar")
    with zipfile.ZipFile(jar) as archive:
        for member in archive.namelist():
            if member.startswith(("BOOT-INF/classes/", "BOOT-INF/lib/jackson-")):
                archive.extract(member, tmp)
    rows = []

    def check(key, kind, expected, actual):
        rows.append(dict(status="CHECKED", checkId=key, kind=kind, matched=expected == actual,
                         expected=expected, actual=actual, environment="LOCAL_JDI"))

    def collect(key, code, main=False):
        folder = tmp / key
        entry = cases.MAIN if main else method_entry("countSubarrays", "int", ("nums", "int[]"), ("k", "int"))
        compile_fixed(folder, entry["className"], code, key)
        job = dict(entrySpec=entry, input={"stdin": ""} if main else cases.EXAMPLE,
                   traceOptions=dict(maxEvents=800, maxStackDepth=32, maxArrayElements=100, traceId=key),
                   submissionId=key, inputRef=key)
        cp = os.pathsep.join(map(str, [folder, tmp/"BOOT-INF/classes", tmp/"BOOT-INF/lib/*"]))
        result = subprocess.run(["java", "-cp", cp, "cn.edu.smartcoding.runner.trace.TraceMain"],
                                input=json.dumps(job).encode(), cwd=folder, stdout=subprocess.PIPE,
                                check=True, timeout=25)
        data = json.loads(result.stdout)
        if key != "loop" and data["executionStatus"] != "COMPLETED":
            raise RuntimeError(f"Trace did not complete: {key}")
        return data["events"]

    events = collect("count", cases.COUNT)
    points = [e for e in events if e["kind"] == "LOCATION" and e["line"] == 5]
    check("count.line", "SOURCE_LINE", [["Solution.java", 5, "BEFORE_LOCATION"]] * 3,
          [[e["source"], e["line"], e["phase"]] for e in points])
    check("count.locals", "VARIABLE", [[1, 0], [-1, 1], [1, 1]],
          [[e["locals"].get("value"), e["locals"].get("count")] for e in points])
    check("count.array", "ARRAY", [[1, -1, 1]] * 3, [e["arrays"].get("nums") for e in points])
    check("count.return", "RETURN", [2], [e["returnValue"] for e in events if e["kind"] == "METHOD_EXIT"])
    events = collect("fact", cases.FACT, True)
    stack, exits, exceptions, frames = [], [], [], set()
    valid = True
    for e in events:
        frame = e["frameId"]
        if e["kind"] == "METHOD_ENTER":
            stack.insert(0, frame)
            frames.add(frame)
        valid &= [x["frameId"] for x in e["stack"]] == stack and stack[:1] == [frame]
        if e["kind"] == "METHOD_EXIT":
            if e["method"] == "Main.fact":
                exits.append(e["returnValue"])
            stack = stack[1:]
        if e["kind"] == "EXCEPTION":
            exceptions.append([e["phase"], e["exception"]["type"], e["exception"]["caught"]])
    check("fact.stack", "STACK_FRAME", [True, 4, []], [valid, len(frames), stack])
    check("fact.returns", "RETURN", [1, 2, 6], exits)
    check("fact.caught", "EXCEPTION", [["ON_EXCEPTION", "java.lang.IllegalArgumentException", True]], exceptions)
    events = collect("loop", cases.LOOP_2000, True)
    check("loop.limit", "TRUNCATION", [800, "TRUNCATION", "EVENT_LIMIT"],
          [len(events), events[-1]["kind"], events[-1].get("truncationReason")])
    events = collect("objects", cases.source("trace/unsupported-collection/Solution.java"))
    for name, kind in [("frequencies", "java.util.HashMap"), ("initial", "Solution$Frequency")]:
        objects = [e["locals"][name] for e in events if name in e["locals"]]
        check("objects." + name, "UNSUPPORTED", True,
              bool(objects) and len({o.get("objectId") for o in objects}) == 1 and
              all(o.get("objectId") and o.get("type") == kind and o.get("displayStatus") == "UNSUPPORTED"
                  and set(o) == {"objectId", "type", "displayStatus"} for o in objects))
    check("objects.noCalls", "VARIABLE", [0], sorted({e["locals"]["toStringCalls"] for e in events
                                                      if "toStringCalls" in e["locals"]}))
    return rows


BINARY = "binary-search-01"
MAXIMUM = "array-max-01"


def valid(pid, nums, target):
    return (0 <= len(nums) <= 1000 and (pid != MAXIMUM or bool(nums))
            and (pid != BINARY or (nums == sorted(set(nums)) and abs(target) <= 1000000))
            and all(abs(n) <= 1000000 for n in nums))


def candidates(pid, strategy):
    rng = random.Random(SEED)
    if strategy == "FIXED_BOUNDARY":
        pool = [([], 0), ([0], 0), ([-1], 0), ([0, 1], 1), ([-2, -1], -3), ([-1, 0, 2], 1)]
    else:
        pool = []
        for _ in range(12):
            nums = [rng.randint(-9, 9) for _ in range(rng.randint(1, 8))]
            target = rng.randint(-9, 9)
            if pid == BINARY:
                nums = sorted(set(nums))
            pool.append((nums, target))
        if strategy == "CONSTRAINED_SHRINK":
            pool = [([-5, -3, -1], -1), ([-1, 0, 2], 1), ([0], 0)] + pool[:9]
    return [(a, b) for a, b in pool if valid(pid, a, b)]


def search(pid, program, strategy, reference, bug):
    start = time.monotonic()
    row = dict(problemId=pid, programId=program, strategy=strategy, seed=str(SEED),
               budgetMs=BUDGET, status="COMPLETED", found=False, environment="LOCAL_JDK")
    attempts = 0

    def run(folder, nums, target):
        try:
            result = subprocess.run(["java", "-cp", ".", "Probe", str(target), *map(str, nums)],
                                    cwd=folder, stdout=subprocess.PIPE, check=True, timeout=1.2)
            return int(result.stdout.removeprefix(b"ready\n"))
        except subprocess.TimeoutExpired as err:
            if folder == bug and err.stdout == b"ready\n":
                return "TIME_LIMIT"
            raise

    def compare(nums, target):
        nonlocal attempts
        if not valid(pid, nums, target):
            raise ValueError("Invalid test input")
        if time.monotonic() - start > BUDGET / 1000:
            raise TimeoutError("Experiment budget exhausted")
        attempts += 1
        expected = run(reference, nums, target)
        actual = run(bug, nums, target)
        failure = None if actual == expected else "TIME_LIMIT" if actual == "TIME_LIMIT" else "WRONG_ANSWER"
        return failure, expected, actual

    for nums, target in candidates(pid, strategy):
        failure, expected, actual = compare(nums, target)
        if not failure:
            continue
        original = nums
        if strategy == "CONSTRAINED_SHRINK":
            i = 0
            while i < len(nums):
                smaller = nums[:i] + nums[i+1:]
                if valid(pid, smaller, target) and compare(smaller, target)[0] == failure:
                    nums = smaller
                else:
                    i += 1
        repeats = [compare(nums, target) for _ in range(2)]
        confirmations = sum(r[0] == failure for r in repeats)
        row.update(found=True, validInput=valid(pid, nums, target), sameFailure=confirmations == 2,
                   confirmations=confirmations, failure=failure, beforeSize=len(original), afterSize=len(nums),
                   originalNums=original, nums=nums, expected=repeats[0][1], actual=repeats[0][2])
        if pid == BINARY:
            row["target"] = target
        break
    row.update(durationMs=round(1000 * (time.monotonic() - start)), attempts=attempts)
    if row["durationMs"] > BUDGET:
        raise TimeoutError("Experiment over budget")
    return row


def experiments(tmp):
    rows, programs = [], {}
    for key in PINS:
        if not key.startswith("counterexample/"):
            continue
        _, pid, name, _ = key.split("/")
        folder = tmp / (pid + name)
        compile_fixed(folder, "Solution", cases.source(key), key)
        call = {BINARY: "search(nums, Integer.parseInt(args[0]))", MAXIMUM: "maxValue(nums)",
                "count-positive-01": "countPositive(nums)"}[pid]
        probe = """class Probe {
            public static void main(String[] args) {
                int[] nums = java.util.Arrays.stream(args).skip(1).mapToInt(Integer::parseInt).toArray();
                System.out.print("ready\\n");
                System.out.flush();
                System.out.print(Solution.CALL);
            }
        }"""
        (folder / "Probe.java").write_text(probe.replace("CALL", call), encoding="utf8")
        subprocess.run(["javac", "-proc:none", "-cp", ".", "Probe.java"], cwd=folder, check=True, timeout=20)
        programs[pid, name] = folder
    for (pid, name), folder in programs.items():
        if name == "reference":
            continue
        for strategy in STRATEGIES:
            rows.append(search(pid, name, strategy, programs[pid, "reference"], folder))
    return rows


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output-dir", type=Path, required=True)
    out = parser.parse_args().output_dir
    out.mkdir(parents=True, exist_ok=False)
    with tempfile.TemporaryDirectory() as temp:
        for filename, run, summarize in [("trace", traces, trace_checks), ("search", experiments, counterexamples)]:
            rows = run(Path(temp))
            path = out / (filename + ".json")
            path.write_text(json.dumps(rows, ensure_ascii=False, indent=2) + "\n", encoding="utf8")
            print(summarize(path), flush=True)
            if any(r.get("matched") is False or r.get("sameFailure") is False for r in rows):
                raise SystemExit(1)


if __name__ == "__main__":
    main()
