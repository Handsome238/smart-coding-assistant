"""Replay the four DEV requests with controlled response shapes. Never writes model scores."""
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


def exercise(version, stub):
    stub.version = version
    backend = port()
    base = f"http://127.0.0.1:{backend}"
    env = dict(os.environ, SERVER_ADDRESS="127.0.0.1", BACKEND_PORT=str(backend), RUNNER_ENABLED="false",
               MODEL_NAME="offline-fixture", MODEL_API_KEY="fixture", MODEL_ENABLED="true", MODEL_PROMPT_VERSION=version,
               MODEL_BASE_URL=f"http://127.0.0.1:{stub.server_port}", SPRING_PROFILES_ACTIVE="dev",
               SPRING_DATASOURCE_URL="jdbc:h2:mem:extract;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
    headers = {"Content-Type": "application/json", "X-Client-Id": str(uuid.uuid4())}

    def api(path, body=None):
        req = urllib.request.Request(base + "/api/" + path, None if body is None else json.dumps(body).encode(),
                                     {**headers, "Idempotency-Key": str(uuid.uuid4())})
        with urllib.request.urlopen(req, timeout=10) as resp:
            return json.load(resp)["data"]

    with service("backend", base, env):
        headers["Authorization"] = "Bearer " + api("sessions", {"displayName": "offline"})["accessToken"]
        for n in range(1, 5):
            original = request_body(version, n)
            draft = api("exercises", dict(title=original["title"], rawStatement=original["statement"],
                                          entryMode=original["entryMode"], language="java"))
            path = "exercises/" + draft["exerciseId"]
            job = api(path + "/extractions", {"draftRevision": draft["draftRevision"]})
            for _ in range(100):
                task = api("tasks/" + job["taskId"])
                if task["finishedAt"]:
                    break
                time.sleep(.1)
            check(task["state"] == "SUCCEEDED", (version, n, task.get("error")))
            result = api("extractions/" + task["resultRef"]["id"])
            proposal = result["proposedDefinition"]
            check(result["status"] == "READY" and not proposal["constraintsConfirmed"], "premature confirmation")
            check(proposal["entrySpec"]["methodName"] == "solve", "invalid method")
            if version in ("v1", "v3"):
                check(any(q["field"] == "entrySpec.methodName" for q in result["ambiguities"]), "silent fallback")
            if n == 3:
                check(any(q["field"] == "statement" for q in result["ambiguities"]), "lost conflict")
            if n == 4:
                example = result["testSuggestions"][0]
                check(example["expectedSource"] == "MODEL_SUGGESTED" and not example["comparisonEligible"]
                      and example["verificationStatus"] == "UNVERIFIED", "unexpected trust")
        print("PASS", version, "DEV-01 to DEV-04, simulated responses only", flush=True)


if __name__ == "__main__":
    with ThreadingHTTPServer(("127.0.0.1", 0), Stub) as stub:
        threading.Thread(target=stub.serve_forever, daemon=True).start()
        try:
            for version in ("v0", "v1", "v2", "v3"):
                exercise(version, stub)
        finally:
            stub.shutdown()
