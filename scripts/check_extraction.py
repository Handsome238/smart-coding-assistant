"""Replay DEV-01..04 locally, or opt in to checking the configured model. No scoring."""
import argparse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
import threading
import time
import urllib.request
import uuid

from check_execution import ROOT, check, port, service


def request_body(version, number):
    path = ROOT / f"prompts/development-cases/raw-outputs/{version}/DEV-{number:02d}.json"
    return json.loads(path.read_text(encoding="utf8"))["request"]


def response(prompt, number, version):
    original = request_body(version, number)
    check(original["entryMode"] == prompt["entryMode"] == prompt["allowedEntry"]["mode"], "entry lost")
    check(prompt["statement"] == original["statement"], "statement drift")
    name = "a" if number == 2 else "nums"
    params = [dict(name=name, type="int[]")]
    properties = {name: dict(type="array", items=dict(type="integer"))}
    if number in (1, 3):
        params.append(dict(name="k", type="int"))
        properties["k"] = dict(type="integer")
    entry = dict(mode="JAVA_METHOD", className="Solution", parameters=params, returnType="int",
                 methodName="solve" if version in ("v0", "v2") else "")
    schema = dict(type="object", properties=properties, required=list(properties), additionalProperties=False)
    proposed = dict(title=prompt["title"], statement=prompt["statement"], entrySpec=entry,
                    inputSchema=schema, outputSchema=dict(type="integer"), constraints=[], constraintsConfirmed=True)
    questions = [dict(field="statement", question="示例与去重规则冲突，请确认。")] if number == 3 else []
    tests = [dict(input={"nums": [-2, 1]}, expectedProvided=True, expected=-2)] if number == 4 else []
    return dict(proposedDefinition=proposed, fieldSources=[dict(field="title", origin="USER_TEXT", quote=prompt["title"])],
                ambiguities=questions, testSuggestions=tests)


class Stub(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        if self.headers.get("Transfer-Encoding", "").lower() == "chunked":
            body = bytearray()
            while True:
                size = int(self.rfile.readline().split(b";", 1)[0], 16)
                if not size:
                    self.rfile.readline()
                    break
                body.extend(self.rfile.read(size))
                self.rfile.read(2)
        else:
            body = self.rfile.read(int(self.headers["Content-Length"]))
        payload = json.loads(body)
        prompt = json.loads(payload["messages"][1]["content"])
        answer = self.answer(prompt)
        msg = {"role": "assistant", "content": json.dumps(answer, ensure_ascii=False)}
        data = json.dumps(dict(id="offline", object="chat.completion", created=1, model="offline-fixture",
                               choices=[dict(index=0, message=msg, finish_reason="stop")])).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def answer(self, prompt):
        version = self.server.version
        number = next(n for n in range(1, 5) if request_body(version, n)["title"] == prompt["title"])
        return response(prompt, number, version)


VERSIONS = ("v0", "v1", "v2", "v3")


def check_result(result, draft, original, version, number, offline):
    proposal = result["proposedDefinition"]
    check(result["exerciseId"] == draft["exerciseId"] and result["sourceDraftRevision"] == draft["draftRevision"],
          "wrong draft revision")
    check(result["status"] == "READY" and proposal["constraintsConfirmed"] is False, "premature confirmation")
    entry = proposal["entrySpec"]
    check(entry["mode"] == original["entryMode"] and entry["methodName"].strip(), "invalid method")
    for example in result["testSuggestions"]:
        source = "MODEL_SUGGESTED" if example["expectedProvided"] else None
        check(example["expectedSource"] == source and example["comparisonEligible"] is False
              and example["verificationStatus"] == "UNVERIFIED", "unexpected trust")
    if offline:
        # These are properties of our deterministic responses only.
        check(entry["methodName"] == "solve", "invalid default method")
        questions = {q["field"] for q in result["ambiguities"]}
        if version in ("v1", "v3"):
            check("entrySpec.methodName" in questions, "silent fallback")
        if number == 3:
            check("statement" in questions, "lost conflict")
        if number == 4:
            check(result["testSuggestions"] and result["testSuggestions"][0]["expectedProvided"], "lost example")


def exercise(version, stub):
    offline = stub is not None
    backend = port()
    base = f"http://127.0.0.1:{backend}"
    env = dict(os.environ, SERVER_ADDRESS="127.0.0.1", BACKEND_PORT=str(backend), RUNNER_ENABLED="false",
               MODEL_ENABLED="true", MODEL_PROMPT_VERSION=version, SPRING_PROFILES_ACTIVE="dev",
               SPRING_DATASOURCE_URL="jdbc:h2:mem:extract;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
    if offline:
        stub.version = version
        env.update(MODEL_NAME="offline-fixture", MODEL_API_KEY="fixture",
                   MODEL_BASE_URL=f"http://127.0.0.1:{stub.server_port}")
    headers = {"Content-Type": "application/json", "X-Client-Id": str(uuid.uuid4())}

    def api(path, body=None, method=None):
        req = urllib.request.Request(base + "/api/" + path, None if body is None else json.dumps(body).encode(),
                                     {**headers, "Idempotency-Key": str(uuid.uuid4())}, method=method)
        with urllib.request.urlopen(req, timeout=10) as resp:
            return json.load(resp)["data"]

    failures = 0
    with service("backend", base, env):
        headers["Authorization"] = "Bearer " + api("sessions", {"displayName": "DEV-extraction"})["accessToken"]
        try:
            for n in range(1, 5):
                original = request_body(version, n)
                draft = api("exercises", dict(title=original["title"], rawStatement=original["statement"],
                                              entryMode=original["entryMode"], language="java"))
                job = api(f"exercises/{draft['exerciseId']}/extractions", {"draftRevision": draft["draftRevision"]})
                label = f"{version} DEV-{n:02d} {job['taskId']}"
                deadline = time.monotonic() + (15 if offline else 130)
                while True:
                    task = api("tasks/" + job["taskId"])
                    if task["finishedAt"]:
                        break
                    check(time.monotonic() < deadline, f"{label} timed out")
                    time.sleep(.2 if offline else 1.2)
                if task["state"] != "SUCCEEDED":
                    failures += 1
                    print("FAIL", label, (task.get("error") or {}).get("code", task["state"]), flush=True)
                    continue
                result = api("extractions/" + task["resultRef"]["id"])
                check_result(result, draft, original, version, n, offline)
                if not offline:
                    print("PASS", label, "ambiguities", len(result["ambiguities"]),
                          "suggestions", len(result["testSuggestions"]), flush=True)
        finally:
            api("sessions/current", method="DELETE")
    mode = "simulated responses only" if offline else "configured model, structure only"
    print(f"{version} DEV-01..04 {4-failures}/4 ({mode})", flush=True)
    return failures


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--live-model", action="store_true", help="send DEV requests to the configured model (may incur charges)")
    parser.add_argument("--version", choices=VERSIONS + ("all",), help="default: all offline, v3 with --live-model")
    args = parser.parse_args()
    selected = args.version or ("v3" if args.live_model else "all")
    versions = VERSIONS if selected == "all" else (selected,)
    if args.live_model:
        for key in ("MODEL_BASE_URL", "MODEL_NAME", "MODEL_API_KEY"):
            if not os.environ.get(key, "").strip():
                parser.error(f"--live-model requires {key}")
        return int(sum(exercise(v, None) for v in versions) > 0)

    with ThreadingHTTPServer(("127.0.0.1", 0), Stub) as stub:
        threading.Thread(target=stub.serve_forever, daemon=True).start()
        try:
            return int(sum(exercise(v, stub) for v in versions) > 0)
        finally:
            stub.shutdown()


if __name__ == "__main__":
    raise SystemExit(main())
