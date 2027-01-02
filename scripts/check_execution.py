"""Exercise two packaged services with a throwaway in-memory H2 database and 30 isolated test fixtures."""
from contextlib import contextmanager
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import tempfile
import time
import urllib.error
import urllib.request
import uuid

ROOT = Path(__file__).resolve().parents[1]
MAIN = """public class Main {
    public static void main(String[] args) {
        int n = new java.util.Scanner(System.in).nextInt();
        System.out.println(n * n);
    }
}
"""
WRONG = """public class Solution {
    public static int solve(int[] nums) {
        int max = 0;
        for (int value : nums) max = Math.max(max, value);
        return max;
    }
}
"""


def check(ok, reason):
    if not ok:
        raise RuntimeError(reason)


def port():
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def fixture(folder):
    # These test doubles only exist in the throwaway H2 migration. Never write
    # approvals back to source files or to an operator's configured database.
    rows = []
    solution = None
    for i in range(1, 31):
        key = f"P{i:03d}"
        p = json.loads((ROOT / f"scripts/generated/{key}/payload.json").read_text(encoding="utf8"))
        version = p["problemVersion"]
        check(p["problemId"] == key, "problem ID mismatch")
        if i == 1:
            solution = p["reference_json"]["source"]
        p["definition_json"]["constraintsConfirmed"] = True
        if key in {"P001", "P004"}:
            p["metadata_json"].update(
                strategySet="array-v1",
                oracle=dict(oracleId="fixture-" + key, oracleVersion=version,
                            oracleType="REVIEWED_REFERENCE", oracleStatus="REVIEWED"),
                inputDomain=dict(sourceType="CURATED", resourceId=key,
                                 resourceVersion=version, constraintVersion=version))
        cols = ["definition_json", "metadata_json", "suite_json", "reference_json"]
        strings = ["'" + json.dumps(p[k], ensure_ascii=False).replace("'", "''") + "'" for k in cols]
        sql = "INSERT INTO published_problem (problem_id,problem_version,test_version," + ",".join(cols)
        sql += f") VALUES ('{key}',{version},{p['testVersion']}," + ",".join(strings) + ");"
        rows.append(sql)
    (folder / "V900__test_fixture.sql").write_text("\n".join(rows), encoding="utf8")
    return solution


@contextmanager
def service(module, url, env):
    jar, = (ROOT / module / "target").glob("*.jar")
    java = Path(os.environ["JAVA_HOME"]) / "bin/java" if "JAVA_HOME" in os.environ else "java"
    with tempfile.TemporaryFile() as log:
        proc = subprocess.Popen([java, "-jar", jar], cwd=ROOT, env=env, stdout=log, stderr=subprocess.STDOUT)
        try:
            for _ in range(90):
                if proc.poll() is not None:
                    log.seek(0)
                    raise RuntimeError(log.read().decode(errors="replace")[-1800:])
                try:
                    with urllib.request.urlopen(url + "/actuator/health", timeout=2):
                        break
                except OSError:
                    time.sleep(.5)
            else:
                raise RuntimeError(module + " startup timeout")
            yield
        finally:
            proc.terminate()
            proc.wait(timeout=15)


def exercise(base, solution):
    auth = {}

    def api(path, body=None, method=None):
        headers = {**auth, "Content-Type": "application/json", "Idempotency-Key": str(uuid.uuid4())}
        if path == "sessions":
            headers["X-Client-Id"] = str(uuid.uuid4())
        req = urllib.request.Request(base + "/api/" + path, None if body is None else json.dumps(body).encode(), headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=10) as resp:
                return json.load(resp)["data"]
        except urllib.error.HTTPError as e:
            raise RuntimeError((path, e.code, e.read()[:300])) from e

    def execute(path, body):
        task = api(path, body)
        for _ in range(135):
            time.sleep(1)
            state = api("tasks/" + task["taskId"])
            if state["finishedAt"]:
                check(state["state"] == "SUCCEEDED", state)
                return api("evidence/" + state["resultRef"]["id"])
        raise RuntimeError("execution timed out")

    auth["Authorization"] = "Bearer " + api("sessions", {"displayName": "smoke"})["accessToken"]
    items = api("problems?limit=100")["items"]
    check(len(items) == 30 and all(x["capabilities"]["judge"] for x in items), "fixture catalog")
    check({x["id"] for x in items if x["capabilities"]["counterexample"]} == {"P001", "P004"}, "search scope")
    detail = api("problems/P001?language=java")
    ctx = dict(language="java", sourceType="CURATED", problemId="P001", problemVersion=1, testVersion=1,
               exerciseId=None, exerciseVersion=None, entrySpec=detail["entrySpec"])
    main_spec = dict(mode="JAVA_MAIN", className="Main", methodName="main", returnType="void",
                     parameters=[dict(name="args", type="String[]")])
    free = api("submissions", dict(ctx, source=MAIN, entrySpec=main_spec, sourceType="FREE_CODE",
                                   problemId=None, problemVersion=None, testVersion=None))
    path = "submissions/" + free["submissionId"]
    stdin = api(path + "/inputs", {"value": {"stdin": "3\n"}})
    run = execute(path + "/runs", {"scope": "CUSTOM", "inputRef": stdin["inputRef"]})
    check(run["verdict"] == "NOT_APPLICABLE" and run["data"]["stdout"].strip() == "9", "free-code result")
    print("PASS free-code observation", flush=True)

    title, statement = "Max", "Find the largest number in a non-empty array."
    draft = api("exercises", dict(title=title, rawStatement=statement, entryMode="JAVA_METHOD", language="java"))
    path = "exercises/" + draft["exerciseId"]
    definition = dict(title=title, statement=statement, constraints=["1 <= nums.length <= 10"],
                      constraintsConfirmed=True, constraintSchema=None, entrySpec=detail["entrySpec"],
                      inputSchema={"type": "object", "required": ["nums"], "additionalProperties": False,
                                   "properties": {"nums": {"type": "array", "minItems": 1, "maxItems": 10,
                                                           "items": {"type": "integer"}}}},
                      outputSchema={"type": "integer"})
    saved = api(path + "/draft", dict(title=title, rawStatement=statement, definition=definition,
                                      baseDraftRevision=draft["draftRevision"], extractionId=None), method="PUT")
    case = dict(input={"nums": [-2, -3]}, expectedProvided=True, expected=-2, userConfirmed=True,
                comparator={"type": "EXACT_JSON", "ignoreOneFinalNewline": False})
    observe = dict(case, input={"nums": [3]}, expectedProvided=False, expected=None, userConfirmed=False)
    api(path + "/confirm", dict(baseDraftRevision=saved["draftRevision"], baseExerciseVersion=None,
                                baseTestVersion=None, confirmed=True, initialTests=[case, observe]))
    custom = dict(ctx, sourceType="CUSTOM", problemId=None, problemVersion=None,
                  exerciseId=draft["exerciseId"], exerciseVersion=1)
    for program, verdict in [(WRONG, "EXPECTED_MISMATCH"), (solution, "PASSED_USER_TESTS")]:
        attempt = api("submissions", dict(custom, source=program))
        tests = execute("submissions/" + attempt["submissionId"] + "/runs", {"scope": "USER_TESTS"})
        check(tests["verdict"] == verdict and tests["data"]["cases"][1]["matched"] is None, tests)
    print("PASS custom exercise, mismatch, correction, observation", flush=True)

    correct = api("submissions", dict(ctx, source=solution))
    path = "submissions/" + correct["submissionId"]
    official = execute(path + "/runs", {"scope": "ALL"})
    check(official["verdict"] == "PASSED_TESTS", official["verdict"])
    hidden = [c for c in official["data"]["cases"] if c["visibility"] == "HIDDEN"]
    check(hidden and all(c["actual"] is None and c["expected"] is None for c in hidden), "hidden data")
    print("PASS full suite, hidden results filtered", flush=True)
    inp = api(path + "/inputs", {"value": {"nums": [5, 8, -1]}})
    trace = execute(path + "/traces", {"inputRef": inp["inputRef"]})
    events = api("traces/" + trace["data"]["traceId"] + "/events")["items"]
    check(any(e["arrays"].get("nums") == [5, 8, -1] for e in events), "no captured array")
    print("PASS trace and events", flush=True)
    wrong = api("submissions", dict(ctx, source=WRONG))
    path = "submissions/" + wrong["submissionId"]
    example = execute(path + "/counterexamples", {"seed": "99"})
    result = example["data"]
    check(result["found"] and result["confirmations"] >= 2 and result["expected"] < 0, result)
    replay = execute(path + "/runs", {"scope": "CUSTOM", "inputRef": result["inputRef"]})
    check(replay["data"]["cases"][0]["actual"]["value"] == 0, "replay mismatch")
    print("PASS reproducible counterexample", result["input"], result["shrink"])


@contextmanager
def services(model_port=None):
    with tempfile.TemporaryDirectory() as td:
        folder = Path(td)
        source = fixture(folder)
        runner, backend = port(), port()
        while runner == backend:
            backend = port()
        url = f"http://127.0.0.1:{runner}"
        base = f"http://127.0.0.1:{backend}"
        env = dict(os.environ, RUNNER_PORT=str(runner), BACKEND_PORT=str(backend), RUNNER_BASE_URL=url,
                   RUNNER_ENABLED="true", RUNNER_TRACE_ENABLED="true", RUNNER_SERVICE_TOKEN=secrets.token_hex(32),
                   RUNNER_BIND_ADDRESS="127.0.0.1", SERVER_ADDRESS="127.0.0.1", MODEL_ENABLED="false",
                   MODEL_PROMPT_VERSION="v0", SPRING_PROFILES_ACTIVE="dev",
                   SPRING_DATASOURCE_URL="jdbc:h2:mem:execution;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                   SPRING_FLYWAY_LOCATIONS="classpath:db/migration,filesystem:" + folder.as_posix())
        if model_port:
            env.update(MODEL_ENABLED="true", MODEL_NAME="offline-fixture", MODEL_PROMPT_VERSION="v3",
                       MODEL_EVIDENCE_ENABLED="true",
                       MODEL_BASE_URL=f"http://127.0.0.1:{int(model_port)}", MODEL_API_KEY="local-fixture-only")
        with service("runner-java", url, env), service("backend", base, env):
            yield base, source


def main():
    with services() as (base, source):
        exercise(base, source)


if __name__ == "__main__":
    main()
