"""Extra pre-publication checks. Executes only trusted repository Solution.java files."""
import json
from audit_problem_bank import ROOT, compile_and_run_problem, find_jdk_bin

LOW, HIGH = -2147483648, 2147483647
# One separately calculated boundary example for every question, in P001..P030 order.
EXTRA = [
    ({"nums": [LOW, LOW]}, LOW),
    ({"nums": [LOW, 0, HIGH]}, 1),
    ({"s": "a" * 1999 + "b"}, False),
    ({"nums": [LOW, 0, 0, HIGH], "target": 0}, 1),
    ({"nums": [LOW, LOW, HIGH, HIGH]}, 2),
    ({"n": 45}, 1836311903),
    ({"nums": [-1000000] * 1000}, "-1000000000"),
    ({"s": "A~0!z"}, "z!0~A"),
    ({"nums": [LOW, -3, 0, HIGH]}, 2),
    ({"nums": [HIGH, LOW, 0]}, LOW),
    ({"nums": [1000000] * 1000}, 1000000000),
    ({"s": "abbaabc"}, 3),
    ({"nums": [0] * 1000, "k": 0}, 500500),
    ({"nums": [2, 2, 2, 0, 2]}, 0),
    ({"nums": [2, 2, 4, 1, 4]}, [4, 4, -1, 4, -1]),
    ({"s": "(a)"}, False),
    ({"nums": [LOW, LOW, 3]}, "-4294967296"),
    ({"nums": [HIGH, HIGH, -3]}, "4294967291"),
    ({"weights": [2, 3], "values": [6, 7], "capacity": 4}, 7),
    ({"a": [LOW, 0], "b": [0, HIGH]}, [LOW, 0, 0, HIGH]),
    ({"nums": [HIGH, LOW, -1, -1, 0, 1]}, 4),
    ({"coins": [4, 6], "amount": 7}, -1),
    ({"nums": [3, 4, 0, 2, 0, 4, 0]}, -1),
    ({"n": 10}, 724),
    ({"a": "abc", "b": "yabd"}, 2),
    ({"n": 11}, "39916800"),
    ({"n": 997 * 997}, False),
    ({"a": 1000000000, "b": 0}, 1000000000),
    ({"nums": [1000000] * 1000}, 1000000000),
    ({"nums": [HIGH, 1], "target": LOW}, False),
]


def main():
    jdk = find_jdk_bin(None)
    if not jdk or len(EXTRA) != 30:
        raise RuntimeError("JDK 21 and 30 release checks required")
    failed = []
    count = 0
    for i, (values, expected) in enumerate(EXTRA, 1):
        key = f"P{i:03d}"
        folder = ROOT / "problem-bank" / key
        spec = json.loads((folder / "problem.json").read_text(encoding="utf-8-sig"))
        cases = json.loads((folder / "cases.json").read_text(encoding="utf-8-sig"))
        cases["cases"].append(dict(caseId=key + "-extra", input=values, expected=expected))
        result = compile_and_run_problem(folder, spec, cases, jdk)
        count += result["casesPassed"]
        if not result["compiled"] or result["casesPassed"] != len(cases["cases"]):
            failed.append(key)
            print(key, result, flush=True)
        else:
            print(key, result["casesPassed"], "PASS", flush=True)
    if failed:
        raise SystemExit("Failed: " + ", ".join(failed))
    print(f"Passed {count} checks including {len(EXTRA)} extra examples. Human review remains separate.")


if __name__ == "__main__":
    main()
