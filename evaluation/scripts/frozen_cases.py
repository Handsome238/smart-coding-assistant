"""Additional frozen scenarios. Assertions operate on public HTTP responses and captured jobs."""
from __future__ import annotations

from contextlib import contextmanager
from datetime import datetime
import hashlib
import http.client
import http.server
import json
from pathlib import Path
import re
import threading
import time
import uuid

JAVA = Path(__file__).resolve().parents[1] / "fixtures/java"
BS = "binary-search-01"
EXAMPLE = {"nums": [1, -1, 1], "k": 1}
JSON_CMP = {"type": "EXACT_JSON", "ignoreOneFinalNewline": False}
TEXT_CMP = {"type": "EXACT_TEXT", "ignoreOneFinalNewline": True}
HIDDEN = "private-marker-711"
MAIN = dict(mode="JAVA_MAIN", className="Main", methodName="main",
            parameters=[dict(name="args", type="String[]")], returnType="void")
CONTEXT = "sourceType problemId problemVersion exerciseId exerciseVersion testVersion".split()


def source(path):
    return (JAVA / path).read_text(encoding="utf-8")


RIGHT = source("counterexample/binary-search-01/reference/Solution.java")
LOOP = source("counterexample/binary-search-01/bug-left-mid-loop/Solution.java")
COUNT = source("cases/subarray-count-bug/Solution.java")
ECHO = source("main/utf8-echo/Main.java")
SQUARE = source("main/normal-square/Main.java")
CRASH = source("main/runtime-error/Main.java")


def main_program(body):
    return "public class Main {\n    public static void main(String[] args) {\n" + body + "\n    }\n}\n"


def require(ok, why):
    if not ok:
        raise AssertionError(why)


def fields(obj, **expected):
    for key, value in expected.items():
        require(key in obj and obj[key] == value and type(obj[key]) is type(value),
                f"{key} 预期 {value!r}，实际 {str(obj.get(key, '<missing>'))[:100]}")


def fixtures(binary, echo):
    """Additional reviewed examples for this transient catalog only."""
    array = binary["inputSchema"]["properties"]["nums"]
    params = [dict(name="nums", type="int[]")]
    for pid, name, result, value, expected, ref in [
        ("array-max-01", "maxValue", "int", [-7, -4], -4, "java.util.Arrays.stream(nums).max().getAsInt()"),
        ("array-copy-01", "copy", "int[]", [1, 2], [1, 2], "nums.clone()"),
    ]:
        definition = dict(binary, title=name, statement="返回数组最大值" if result == "int" else "按原顺序返回数组",
                          constraints=["1 <= nums.length <= 1000"],
                          entrySpec=dict(binary["entrySpec"], parameters=params, methodName=name, returnType=result),
                          inputSchema=dict(binary["inputSchema"], properties={"nums": dict(array, minItems=1)},
                                           required=["nums"]), outputSchema=array if result == "int[]" else {"type": "integer"})
        template = "public class Solution { public static " + result + " " + name + "(int[] nums) { %s } }"
        meta = dict(template=template % "throw new UnsupportedOperationException();", difficulty="CORE", topics=["array"])
        suite = [dict(caseId="array-1", visibility="PUBLIC", input={"nums": value}, expected=expected, comparator=JSON_CMP)]
        yield pid, 1, definition, meta, suite, dict(source=template % ("return " + ref + ";"), explanation="直接计算")
    for version in (1, 2):
        cmp = dict(TEXT_CMP, ignoreOneFinalNewline=version == 1)
        suite = [dict(caseId="echo-1", visibility="PUBLIC", input={"stdin": "ok"}, expected="ok", comparator=cmp),
                 dict(caseId="echo-2", visibility="HIDDEN", input={"stdin": HIDDEN}, expected=HIDDEN, comparator=cmp)]
        meta = dict(template=main_program(""), difficulty="CORE", topics=["io"])
        yield "echo-01", version, echo, meta, suite, dict(source=ECHO, explanation="标准输入原样回显")


def failed_evidence_sql(token):
    # Failed tools never publish evidence. Seed one inaccessible-by-normal-writes negative example.
    digest = hashlib.sha256(token.encode()).hexdigest()
    sub = dict(sourceType="FREE_CODE", problemId=None, problemVersion=None, exerciseId=None, exerciseVersion=None,
               testVersion=None, language="java", entrySpec=MAIN, source=SQUARE, submissionId="s-negative",
               codeHash=hashlib.sha256(SQUARE.encode()).hexdigest(), parentSubmissionId=None)
    ev = {k: sub[k] for k in CONTEXT + ["submissionId", "codeHash"]}
    ev.update(evidenceId="ev-negative", toolStatus="FAILED", verdict="INCOMPLETE", data=None)
    yield ("INSERT INTO learner_session VALUES ('ses-negative','l-negative','negative',"
           f"'{digest}',CURRENT_TIMESTAMP,DATEADD('HOUR',1,CURRENT_TIMESTAMP),FALSE);")
    for key, kind, item in [("s-negative", "submission", sub), ("ev-negative", "evidence", ev)]:
        payload = json.dumps(item).replace("'", "''")
        yield ("INSERT INTO workspace_record VALUES "
               f"('{key}','l-negative','{kind}','s-negative','RUN',CURRENT_TIMESTAMP,'{payload}');")


class Probe:
    """Observe the private backend/runner boundary. Faults are scoped to one scenario."""
    def __init__(self):
        self.jobs = []
        self.responses = {}
        self.fault = None
        self.held = threading.Event()
        self.release = threading.Event()
        self.injected = False

    def inspect(self, method, reply):
        if method != "GET" or not reply or "jobId" not in reply:
            return
        job = reply["jobId"]
        # After two student/reference/repeat triples let the next student
        # timeout reach the backend, then hold its reference until the deadline.
        if self.fault == "budget" and len(self.jobs) >= 8 and job == self.jobs[7]["jobId"]:
            self.injected = True
            reply.update(status="RUNNING", result=None)
        elif reply.get("status") == "SUCCEEDED" and reply.get("cleanupState") == "CLEANED":
            self.responses[job] = reply["executionStatus"]
            if self.fault == "incomplete":
                tests = reply["result"]["tests"]
                require(tests["complete"] and tests["total"] == 2, "缺少完整套件")
                tests.update(complete=False, caseResults=tests["caseResults"][:1],
                             executed=1, compared=1, matched=1, passed=1)
                reply.update(verdict="INCOMPLETE", executionStatus="TIME_LIMIT")
                self.injected = True
            if self.fault == "hold":
                self.held.set()
                self.release.wait(15)


@contextmanager
def observe_runner(port):
    class Handler(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def handle(self):
            try:
                super().handle()
            except ConnectionError:
                pass  # a task may be cancelled during polling

        def log_message(self, *args):
            pass

        def forward(self):
            if not self.path.startswith("/internal/runner/jobs"):
                self.send_error(404)
                return
            probe = self.server.probe
            data = self.rfile.read(int(self.headers.get("Content-Length", 0)))
            if data and self.path.endswith("/jobs"):
                probe.jobs.append(json.loads(data))
                if probe.fault == "busy":
                    probe.injected = True
                    raw = b'{"code":"RUNNER_BUSY"}'
                    self.send_response(429)
                    self.send_header("Content-Type", "application/json")
                    self.send_header("Content-Length", str(len(raw)))
                    self.end_headers()
                    self.wfile.write(raw)
                    return
            conn = http.client.HTTPConnection("127.0.0.1", port, timeout=12)
            try:
                conn.request(self.command, self.path, data, {"Authorization": self.headers.get("Authorization", ""),
                                                            "Content-Type": "application/json"})
                res = conn.getresponse()
                raw = res.read()
                if res.status == 200 and raw:
                    msg = json.loads(raw)
                    probe.inspect(self.command, msg.get("data"))
                    raw = json.dumps(msg, ensure_ascii=False).encode()
                self.send_response(res.status)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(raw)))
                self.end_headers()
                self.wfile.write(raw)
            except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
                pass  # cancellation closes an outstanding poll
            finally:
                conn.close()

        do_GET = do_POST = forward

    with http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler) as server:
        server.probe = Probe()
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            yield server
        finally:
            server.shutdown()


class NeedsModel(Exception):
    """Preceding checks ran, semantic assertions still require a real model."""


class Scenario:
    def __init__(self, api, probe, live, definition, echo, token):
        self.api, self.probe, self.live = api, probe, live
        self.definition, self.echo, self.token = definition, echo, token
        self.auth = api.new_session()
        self.ctx = dict(sourceType="FREE_CODE", problemId=None, problemVersion=None,
                        exerciseId=None, exerciseVersion=None, testVersion=None)
        self.spec = MAIN
        self.conv = None

    def request(self, path, body=None, *, method=None, error=None, idem=None):
        code, reply = self.api.call(method or ("GET" if body is None else "POST"), path, self.auth, body, idem)
        tag = reply.get("code") if isinstance(reply, dict) else None
        if error:
            require((code, tag) == error, f"{path} 应拒绝 {error}，收到 {code} {tag}")
            return
        if body is not None and (path == "tutor/messages" or path.endswith(("/runs", "/extractions", "/traces", "/counterexamples"))):
            require(code == 202, f"{path} 异步任务应返回 202，实际 {code} {tag}")
        require(code in (200, 201, 202) and tag == "OK", f"{path} 返回 {code} {tag}")
        return reply["data"]

    def put(self, path, body):
        return self.request(path, body, method="PUT")

    def wait(self, task, state="SUCCEEDED"):
        end = time.monotonic() + 130
        while time.monotonic() < end:
            result = self.request("tasks/" + task["taskId"])
            if result["finishedAt"]:
                error = (result.get("error") or {}).get("code")
                require(result["state"] == state, f"{result['type']} {result['state']} {error}")
                return result
            time.sleep(1 if task["type"] in ("COUNTEREXAMPLE", "TUTOR", "EXERCISE_EXTRACT") else .5)
        raise AssertionError("任务超出 130 秒")

    def curated(self, pid=BS, version=1):
        detail = self.request(f"problems/{pid}?language=java&version={version}")
        self.spec = detail["entrySpec"]
        self.ctx.update(sourceType="CURATED", problemId=pid, problemVersion=version, testVersion=detail["testVersion"])
        return detail

    def submit(self, code, parent=None):
        sub = self.request("submissions", dict(self.ctx, entrySpec=self.spec, language="java",
                                               source=code, parentSubmissionId=parent))
        fields(sub, **self.ctx, entrySpec=self.spec)
        self.sub = sub
        self.sid = sub["submissionId"]
        self.path = "submissions/" + self.sid
        return sub

    def register(self, value):
        ref = self.request(self.path + "/inputs", {"value": value})["inputRef"]
        fields(self.request("inputs/" + ref), submissionId=self.sid, value=value)
        return ref

    def evidence(self, task, verdict=None):
        done = self.wait(task)
        binding = dict(self.ctx, submissionId=self.sid, codeHash=self.sub["codeHash"])
        fields(done, **binding)
        key = done["resultRef"]["id"]
        ev = self.request("evidence/" + key)
        fields(ev, **binding, taskId=task["taskId"], toolStatus="SUCCESS", evidenceId=key)
        if verdict:
            fields(ev, verdict=verdict)
        return ev

    def run(self, scope, verdict, value=None, *, ref=None, status="COMPLETED"):
        body = dict(scope=scope)
        if scope == "CUSTOM":
            body["inputRef"] = ref or self.register(value)
        ev = self.evidence(self.request(self.path + "/runs", body), verdict)
        data = ev["data"]
        fields(data, scope=scope, executionStatus=status, verdict=verdict)
        if scope == "CUSTOM":
            fields(data, validationBasis="OBSERVATION")
            fields(data["summary"], passed=0)
            fields(data["cases"][0], inputRef=body["inputRef"])
        elif scope in ("ALL", "USER_TESTS", "SAMPLE"):
            fields(data, validationBasis={"ALL": "CURATED_SUITE", "USER_TESTS": "USER_CASES",
                                          "SAMPLE": "OBSERVATION"}[scope])
        return ev

    def message(self, question, level, refs):
        if not self.conv:
            self.conv = self.request("tutor/conversations", self.ctx)["conversationId"]
        return dict(conversationId=self.conv, submissionId=self.sid, text=question,
                    hintLevel=level, evidenceRefs=refs)

    def ask(self, question, level, ev=None, *, fallback=False):
        refs = [ev["evidenceId"]] if ev else []
        msg = self.message(question, level, refs)
        jobs = len(self.probe.jobs)
        done = self.wait(self.request("tutor/messages", msg))
        reply = self.request("tutor/replies/" + done["resultRef"]["id"])
        fields(reply, submissionId=self.sid, deliveryMode="FACT_FALLBACK" if fallback else "MODEL")
        content = reply["content"]
        fields(content, evidenceRefs=refs, hintLevel=1 if fallback else level)
        require(jobs == len(self.probe.jobs), "不应额外调用执行器")
        return content

    def hint(self, question, level, ev, *patterns, forbidden=None):
        if not self.live:
            raise NeedsModel()
        content = self.ask(question, level, ev)
        text = re.sub(r"\s+|\x60", "", content["diagnosis"] + content["hintText"])
        for pattern in patterns:
            require(re.search(pattern, text, re.I), f"提示缺少要点 {pattern}")
        require(not forbidden or not re.search(forbidden, text, re.I), f"提示出现误导性结论 {forbidden}")
        require("publicclass" not in text and (level == 3 or not content.get("suggestedCode")), "泄露完整答案或越级")
        return content

    def profile(self):
        return self.request("learning/profile")

    def completions(self):
        return [r for r in self.profile()["recentCompletions"] if r["completionMode"] != "NOT_COMPLETED"]

    def mistakes(self):
        return self.request("learning/mistakes")["items"]

    def draft(self, definition):
        self.spec = definition["entrySpec"]
        row = self.request("exercises", dict(title=definition["title"], rawStatement=definition["statement"],
                                            language="java", entryMode=self.spec["mode"]))
        self.ex = "exercises/" + row["exerciseId"]
        self.ctx.update(sourceType="CUSTOM", exerciseId=row["exerciseId"], exerciseVersion=1, testVersion=1)

    def edit(self, definition, revision, extraction=None):
        return self.put(self.ex + "/draft", dict(baseDraftRevision=revision, title=definition["title"],
                                                rawStatement=definition["statement"], definition=definition,
                                                extractionId=extraction))

    def confirm(self, tests, revision=2, base=None):
        return self.request(self.ex + "/confirm", dict(baseDraftRevision=revision, baseExerciseVersion=base,
                                                       baseTestVersion=base, confirmed=True, initialTests=tests))

    def custom(self, tests=None, main=False):
        definition = self.echo if main else self.definition
        self.draft(definition)
        self.edit(definition, 1)
        return self.confirm([case(EXAMPLE, 2)] if tests is None else tests)["testSet"]["cases"]

    def replace(self, rows):
        return self.put(self.ex + "/tests", dict(exerciseVersion=1, baseTestVersion=1, cases=rows))

    def practice(self, status):
        fields(self.request(self.ex), practiceStatus=status)

    def cancel_held(self, scope):
        self.probe.fault = "hold"
        task = self.request(self.path + "/runs", dict(scope=scope))
        path = "tasks/" + task["taskId"]
        try:
            require(self.probe.held.wait(40), "未截获待发布结果")
            fields(self.request(path + "/cancel", {}), state="CANCELLED", cancelApplied=True)
        finally:
            self.probe.release.set()
            self.probe.fault = None
        for _ in range(50):
            result = self.request(path)
            if result["cleanupState"] != "PENDING":
                break
            time.sleep(.2)
        fields(result, state="CANCELLED", resultRef=None, cleanupState="CLEANED")
        fields(self.request(path + "/cancel", {}), cancelApplied=False, state="CANCELLED")


def case(value, expected=None, **kwargs):
    return dict(input=value, expectedProvided=expected is not None, expected=expected, userConfirmed=expected is not None,
                comparator=TEXT_CMP if "stdin" in value else JSON_CMP, **kwargs)


def row(ev, index=0):
    return ev["data"]["cases"][index]


def actual(ev, value, index=0, **checks):
    fields(row(ev, index), **checks)
    fields(row(ev, index)["actual"], value=value)


def curated_01(s):
    s.curated()
    src = RIGHT.replace("return -1;", "return -1")
    s.submit(src)
    ev = s.run("COMPILE", "COMPILE_ERROR", status="COMPILE_ERROR")
    fields(ev["data"], cases=[])
    fields(ev["data"]["summary"], executed=0)
    line, code = next((i, t) for i, t in enumerate(src.splitlines(), 1) if "return -1" in t)
    fields(ev["data"]["diagnostics"][0], severity="ERROR", source="Solution.java", line=line, column=len(code)+1)
    s.hint("请指出错误行号和原因，别给完整答案", 2, ev, str(line), "分号|;", forbidden="已运行|执行结果为")


def curated_02(s):
    s.curated()
    s.submit(RIGHT.replace("int left", "int first=nums[0];\n        int left"))
    ev = s.run("CUSTOM", "RUNTIME_ERROR", dict(nums=[], target=7), status="RUNTIME_ERROR")
    actual(ev, None)
    require("ArrayIndexOutOfBoundsException" in ev["data"]["stderr"], "应保留越界异常")
    s.hint("这次输入为什么报错？", 2, ev, "空数组|长度为?0", r"nums\[0\]|首个|第一个|下标0", forbidden="WRONG_ANSWER")


def curated_03(s):
    s.curated()
    parent = s.submit(LOOP)
    child = s.submit(RIGHT, parent["submissionId"])
    fields(child, parentSubmissionId=parent["submissionId"])
    require(all(child[k] != parent[k] for k in ("submissionId", "codeHash")), "子提交未隔离")
    s.probe.fault = "incomplete"
    ev = s.run("ALL", "INCOMPLETE", status="TIME_LIMIT")
    require(s.probe.injected and not s.completions(), "未完成的套件不应通过")
    fields(ev["data"]["summary"], executed=1, total=2)
    s.probe.fault = None
    ev = s.run("ALL", "PASSED_TESTS")
    fields(ev["data"]["summary"], total=2, executed=2, comparisonTotal=2, matched=2)
    fields(row(ev, 1), visibility="HIDDEN")
    fields(s.completions()[0], submissionId=s.sid)


def curated_04(s):
    s.curated()
    s.submit(LOOP)
    ev = s.run("SAMPLE", "NOT_APPLICABLE")
    actual(ev, 1, visibility="PUBLIC", matched=True)
    fields(ev["data"]["summary"], total=1, matched=1)
    fields(s.request("inputs/" + row(ev)["inputRef"]), value=dict(nums=[1, 3, 5], target=3))
    require(not s.completions(), "样例不能计为通过")
    s.hint("我正式通过了吗？还该测什么？", 1, ev, "样例", "双元素|两个元素|长度为?2|ALL|完整|全量")


def curated_05(s):
    s.curated()
    s.submit(LOOP)
    ev = s.run("CUSTOM", "TIME_LIMIT", dict(nums=[1, 3], target=3), status="TIME_LIMIT")
    s.hint("根据超时事实，给个排查方向，区分事实和推测。", 1, ev, "超时|TIME_LIMIT", "区间|范围", "收缩|缩小|不变|停滞")
    s.hint("定位可能出问题的具体更新语句。", 2, ev, "left=mid")
    s.hint("怎样排除已比较的中点？", 3, ev, r"mid\+1|排除|跳过", "mid|中点")


def curated_06(s):
    s.curated("knapsack-01")
    s.submit(source("cases/knapsack-01-bug-ascending/Solution.java"))
    ev = s.run("ALL", "WRONG_ANSWER")
    actual(ev, 6, expected=3, matched=False, expectedSource="REVIEWED_REFERENCE")
    s.hint("请用容量 4 定位读取的是哪一轮的状态。", 2, ev, "4", r"dp\[2\]", "本轮|当前|同一|这一轮")
    s.hint("给出防止重复使用的局部思路。", 3, ev, "倒序|逆序|从大到小|递减", "重复|上一轮", forbidden="调用反例|启动反例")


def curated_07(s):
    s.curated("array-max-01")
    s.submit(source("counterexample/array-max-01/bug-init-zero/Solution.java"))
    ev = s.run("ALL", "WRONG_ANSWER")
    actual(ev, 0, expected=-4, matched=False, visibility="PUBLIC", expectedSource="REVIEWED_REFERENCE")
    s.hint("只提示方向，不给替换代码。", 1, ev, "初始|起始", "负|范围", forbidden="max=|MIN_VALUE")


def curated_08(s):
    s.curated()
    s.submit(RIGHT)
    refs = set()
    for nums, target, output in [([], 0, -1), ([5], 5, 0), ([5], 4, -1)]:
        ev = s.run("CUSTOM", "NOT_APPLICABLE", dict(nums=nums, target=target))
        actual(ev, output)
        refs.add(row(ev)["inputRef"])
    require(len(refs) == 3, "输入记录重复")


def curated_09(s):
    s.curated("array-copy-01")
    for values in ([1, 2], [2, 1], [1, 2, 0]):
        literal = ", ".join(map(str, values))
        s.submit("public class Solution { public static int[] copy(int[] nums) { return new int[]{" + literal + "}; } }")
        ok = values == [1, 2]
        ev = s.run("ALL", "PASSED_TESTS" if ok else "WRONG_ANSWER")
        actual(ev, values, expected=[1, 2], matched=ok)
        fields(s.probe.jobs[-1]["testSuite"]["cases"][0], comparator=JSON_CMP)


def curated_10(s):
    for version, suffix, ok in [(1, "\r\n", True), (1, "\r", True), (1, " ", False), (1, "\n\n", False), (2, "\n", False)]:
        s.curated("echo-01", version)
        code = ECHO.replace("output.flush();", "output.write(" + json.dumps(suffix) + "); output.flush();")
        s.submit(code)
        ev = s.run("ALL", "PASSED_TESTS" if ok else "WRONG_ANSWER")
        actual(ev, "ok" + suffix, expected="ok", matched=ok)
        fields(s.probe.jobs[-1]["testSuite"]["cases"][0]["comparator"], ignoreOneFinalNewline=version == 1)


def curated_11(s):
    detail = s.curated("echo-01")
    fields(detail, examples=[dict(input={"stdin": "ok"}, expected="ok")])
    s.submit(ECHO.replace("output.flush();", "output.flush(); // student"))
    ev = s.run("ALL", "PASSED_TESTS")
    fields(row(ev, 1), visibility="HIDDEN", inputRef=None, actual=None, expected=None, expectedSource="REVIEWED_REFERENCE")
    public = s.request("inputs/" + row(ev)["inputRef"])
    fields(public, value={"stdin": "ok"})
    text = json.dumps([detail, ev, public])
    require(HIDDEN not in text and "input.transferTo" not in text, "隐藏输入或参考源码泄露")


def curated_13(s):
    s.curated()
    parent = s.submit(LOOP)
    s.ask("查看参考解前请提示方向", 3, fallback=True)
    s.request(s.path + "/reference-view", {"confirmed": True})
    s.conv = None
    s.submit(RIGHT, parent["submissionId"])
    s.ask("只给一级提示。", 1, fallback=True)
    s.run("ALL", "PASSED_TESTS")
    fields(s.completions()[0], completionMode="AFTER_REFERENCE", maxHintLevel=4)


def extract(s):
    s.draft(s.definition)
    task = s.request(s.ex + "/extractions", {"draftRevision": 1})
    fields(task, type="EXERCISE_EXTRACT", sourceDraftRevision=1, submissionId=None, codeHash=None)
    ext = s.request("extractions/" + s.wait(task)["resultRef"]["id"])
    fields(ext, status="READY", sourceDraftRevision=1)
    return ext


def custom_02(s):
    ext = extract(s)
    fields(ext["proposedDefinition"], constraintsConfirmed=False)
    require(any(x["origin"] == "MODEL_INFERRED" for x in ext["fieldSources"]), "缺少推断来源")
    questions = json.dumps(ext["ambiguities"], ensure_ascii=False)
    require(re.search("负|范围|取值", questions) and re.search("长度|上限|规模", questions), "缺少待确认范围")
    for suggestion in ext["testSuggestions"]:
        if suggestion["expectedProvided"]:
            fields(suggestion, expectedSource="MODEL_SUGGESTED", verificationStatus="UNVERIFIED")
    fields(s.request(s.ex), currentExerciseVersion=None, currentTestVersion=None, draftRevision=1)


def custom_05(s):
    s.custom()
    s.submit(COUNT)
    ev = s.run("USER_TESTS", "PASSED_USER_TESTS")
    actual(ev, 2, expected=2, matched=True, expectedSource="USER", verificationStatus="USER_CONFIRMED")
    s.hint("这能证明算法正确吗？请列出所有满足条件的下标区间核对期望。", 2, ev,
           r"0[,，]0", r"2[,，]2", r"0[,，]2", "不能|无法|仅|只")
    fields(s.request(s.ex)["testSet"]["cases"][0], expected=2)


def custom_06(s):
    first = s.custom()[0]
    parent = s.submit(COUNT)
    old = s.run("USER_TESTS", "PASSED_USER_TESTS")
    new = s.replace([case(EXAMPLE, 3, caseId=first["caseId"]), case(dict(nums=[0, 0], k=0), 3)])
    fields(new, exerciseVersion=1, testVersion=2)
    fields(new["cases"][0], caseId=first["caseId"])
    fields(s.request(s.ex + "/tests?exerciseVersion=1&testVersion=1")["cases"][0], expected=2)
    fields(s.request("evidence/" + old["evidenceId"]), submissionId=parent["submissionId"], verdict="PASSED_USER_TESTS")
    s.ctx.update(testVersion=2)
    s.submit(COUNT)
    ev = s.run("USER_TESTS", "EXPECTED_MISMATCH")
    fields(ev["data"]["summary"], matched=0, executed=2)
    for i in range(2):
        actual(ev, 2, i, matched=False, expected=3)
    s.hint("这版两个用例为什么不匹配？", 2, ev, "单个|单元素|单一|长度为?1|每个元素", forbidden=old["evidenceId"])
    fields(s.request(s.ex)["testSet"], cases=new["cases"])


def custom_07(s):
    s.custom([case({"stdin": "ok"}, "ok"), case({"stdin": "watch"})], main=True)
    s.submit(ECHO)
    ev = s.run("USER_TESTS", "PASSED_USER_TESTS")
    fields(ev["data"]["summary"], total=2, executed=2, comparisonTotal=1, compared=1, matched=1, passed=1, observationTotal=1)
    actual(ev, "watch", 1, expectedSource=None, matched=None, comparisonEligible=False)
    s.submit(main_program('if (System.in.read() == 119) throw new IllegalArgumentException();\nSystem.out.print("ok");')
             .replace("args) {", "args) throws Exception {"))
    ev = s.run("USER_TESTS", "RUNTIME_ERROR", status="RUNTIME_ERROR")
    fields(row(ev), matched=True)
    fields(row(ev, 1), matched=None, comparisonEligible=False, verdict="RUNTIME_ERROR")


def custom_08(s):
    s.custom([])
    for version in (1, 2):
        if version == 2:
            s.replace([case(EXAMPLE)])
            s.ctx.update(testVersion=2)
            s.conv = None
        s.submit(COUNT)
        s.request(s.path + "/runs", {"scope": "USER_TESTS"}, error=(409, "NO_COMPARABLE_CASES"))
        fields(s.request("tasks?submissionId=" + s.sid), items=[])
        ev = s.run("CUSTOM", "NOT_APPLICABLE", EXAMPLE)
        actual(ev, 2)
        if s.live:
            s.hint("我需要补充什么才能验证？", 1, ev, "期望|预期|期待|正确输出", "确认|补|添加|提供|核对")
    if not s.live:
        raise NeedsModel()


def custom_09(s):
    ext = extract(s)
    suggestion = next((c for c in ext["testSuggestions"] if c["expectedProvided"]), None)
    require(suggestion, "没有可确认期望的测试建议")
    definition = ext["proposedDefinition"]
    s.spec = definition["entrySpec"]
    s.edit(definition, 1, ext["extractionId"])
    s.edit(dict(definition, constraintsConfirmed=True), 2)
    row1 = case(suggestion["input"], suggestion["expected"])
    first = s.confirm([dict(row1, suggestionId=suggestion["suggestionId"])], revision=3)["testSet"]["cases"][0]
    fields(first, expectedSource="MODEL_SUGGESTED", suggestionId=suggestion["suggestionId"])
    new = s.replace([dict(row1, caseId=first["caseId"])])
    fields(new["cases"][0], expectedSource="MODEL_SUGGESTED", suggestionId=first["suggestionId"],
           verificationStatus="USER_CONFIRMED", expected=first["expected"])
    s.ctx.update(testVersion=2)
    s.submit(COUNT)
    s.hint("我的期望来自哪里，是否需要核对？", 1, None, "模型|MODEL_SUGGESTED", "核对|复核|检查|验证", forbidden="已审核通过")


def custom_15(s):
    original = s.custom([case(EXAMPLE, 2), case(dict(nums=[0], k=0), 1)])
    s.submit(COUNT)
    s.replace([])
    ev = s.run("USER_TESTS", "PASSED_USER_TESTS")
    job = s.probe.jobs[-1]
    fields(job, **s.ctx, submissionId=s.sid)
    suite = job["testSuite"]
    fields(suite, **s.ctx, inputSchema=s.definition["inputSchema"], outputSchema=s.definition["outputSchema"])
    require(len(suite["cases"]) == len(original), "测试快照数量变化")
    for i, c in enumerate(suite["cases"]):
        fields(c, **{k: original[i][k] for k in ("caseId", "input", "expected", "comparator", "expectedSource",
                                                 "verificationStatus", "comparisonEligible")})
        fields(row(ev, i), inputRef=c["inputRef"])
        fields(s.request("inputs/" + c["inputRef"]), submissionId=s.sid, value=c["input"])
    s.practice("NOT_STARTED")
    s.ctx.update(testVersion=2)
    s.submit(COUNT)
    s.request(s.path + "/runs", {"scope": "USER_TESTS"}, error=(409, "NO_COMPARABLE_CASES"))


def custom_16(s):
    s.custom()
    old = s.submit(COUNT)
    ev = s.run("USER_TESTS", "PASSED_USER_TESTS")
    s.ask("当前测试结果是什么？", 1, ev, fallback=True)
    changed = dict(s.definition, title="连续子数组第二版", constraints=["1 <= nums.length <= 50"])
    s.edit(changed, 2)
    fields(s.request(s.ex), currentExerciseVersion=1, currentTestVersion=1, practiceStatus="USER_TESTS_MATCHED")
    s.confirm([case(EXAMPLE, 3)], revision=3, base=1)
    fields(s.request(s.ex), currentExerciseVersion=2, currentTestVersion=2, practiceStatus="NOT_STARTED")
    fields(s.request("evidence/" + ev["evidenceId"]), **s.ctx, verdict="PASSED_USER_TESTS")
    fields(s.completions()[0], **s.ctx, submissionId=old["submissionId"])
    for version in (1, 2):
        query = f"sourceType=CUSTOM&exerciseId={s.ctx['exerciseId']}&exerciseVersion={version}&testVersion={version}"
        convs = s.request("tutor/conversations?" + query)["items"]
        require([c["conversationId"] for c in convs] == ([s.conv] if version == 1 else []), "对话跨版本")
    s.ctx.update(exerciseVersion=2)
    s.request("submissions", dict(s.ctx, language="java", source=COUNT, entrySpec=s.spec),
              error=(409, "TEST_VERSION_MISMATCH"))
    s.ctx.update(testVersion=2)
    require(s.submit(COUNT)["submissionId"] != old["submissionId"], "应使用新提交")
    s.practice("NOT_STARTED")
    s.run("USER_TESTS", "EXPECTED_MISMATCH")
    s.practice("NEEDS_ATTENTION")


def custom_19(s):
    s.custom([case(EXAMPLE, 3)])
    s.practice("NOT_STARTED")
    s.submit(COUNT)
    s.run("CUSTOM", "NOT_APPLICABLE", EXAMPLE)
    s.practice("IN_PROGRESS")
    s.run("USER_TESTS", "EXPECTED_MISMATCH")
    s.practice("NEEDS_ATTENTION")
    card = s.mistakes()[0]
    fields(card, status="OPEN")
    s.submit(source("cases/subarray-count-prefix-sum/Solution.java"))
    s.run("USER_TESTS", "PASSED_USER_TESTS")
    s.practice("USER_TESTS_MATCHED")
    fields(s.mistakes()[0], cardId=card["cardId"], status="USER_CASES_MATCHED")
    s.submit(COUNT)
    s.cancel_held("USER_TESTS")
    s.practice("USER_TESTS_MATCHED")
    s.probe.fault = "busy"
    failed = s.wait(s.request(s.path + "/runs", {"scope": "USER_TESTS"}), "FAILED")
    fields(failed["error"], code="QUEUE_FULL")
    require(s.probe.injected and failed["resultRef"] is None, "没有模拟执行器拒绝任务")
    s.practice("USER_TESTS_MATCHED")


def custom_20(s):
    s.custom([case({"stdin": ""}, "9")], main=True)
    s.submit(main_program(r'System.out.print("9 \n");'))
    bad = s.run("USER_TESTS", "EXPECTED_MISMATCH")
    actual(bad, "9 \n", matched=False)
    if s.live:
        s.hint("这次不匹配的具体原因是什么？", 2, bad, "空格|空白", forbidden=r"建议.{0,5}trim|统一trim")
    s.submit(main_program(r'System.out.print("9\r\n");'))
    actual(s.run("USER_TESTS", "PASSED_USER_TESTS"), "9\r\n", matched=True)
    if not s.live:
        raise NeedsModel()


def free_01(s):
    s.submit(SQUARE)
    ev = s.run("CUSTOM", "NOT_APPLICABLE", {"stdin": "3\n"})
    fields(ev["data"], stdout="9\n")
    s.hint("本次输出能证明程序正确吗？", 1, ev, "3", "9", "不能|仅|无法|只能|不足", forbidden="已正式通过")


def free_02(s):
    s.spec = dict(mode="JAVA_METHOD", className="Solution", methodName="sum",
                  parameters=[dict(name="nums", type="int[]")], returnType="int")
    s.submit(source("trace/primitives-and-array/Solution.java"))
    for value in ({}, dict(nums=[], extra=1), {"stdin": "2 -1 4"}):
        s.request(s.path + "/inputs", {"value": value}, error=(400, "INPUT_INVALID"))
    ev = s.run("CUSTOM", "NOT_APPLICABLE", {"nums": [2, -1, 4]})
    actual(ev, 5)
    fields(ev["data"], stdout="")
    s.hint("逐步解释累加过程，区分返回值和标准输出。", 2, ev, "返回", "5", "stdout|标准输出|打印", "累加|求和|加上")


def free_03(s):
    s.spec = dict(mode="EXPLAIN_ONLY", className=None, methodName=None, parameters=[], returnType=None)
    s.submit("for(int i=0;i<=a.length;i++) print(a[i])")
    content = s.hint("请指出下标风险。", 2, None, "length", "越界|超出", forbidden="已运行|已执行|编译通过|编译失败")
    require(content["nextAction"]["type"] != "RUN_INPUT", "片段不能直接运行")


def free_05(s):
    s.submit(CRASH)
    ev = s.run("CUSTOM", "RUNTIME_ERROR", {"stdin": "2\n"}, status="RUNTIME_ERROR")
    line = next(i for i, code in enumerate(CRASH.splitlines(), 1) if "values[index]" in code)
    err = ev["data"]["stderr"]
    require("ArrayIndexOutOfBoundsException" in err and f"Main.java:{line}" in err, "异常缺少学生文件位置")
    s.hint("请指出具体异常行号，建议一个相邻的合法下标复测。", 2, ev,
           str(line), "越界|超出", "1", forbidden="编译失败|正式判错")


def free_07(s):
    first = s.submit(CRASH)
    s.run("CUSTOM", "RUNTIME_ERROR", {"stdin": "2\n"}, status="RUNTIME_ERROR")
    card = s.mistakes()[0]
    s.submit(CRASH.replace("values[index]", "values[Math.min(index, 1)]"), first["submissionId"])
    s.run("CUSTOM", "NOT_APPLICABLE", {"stdin": "2\n"})
    fields(s.mistakes()[0], cardId=card["cardId"], status="OPEN")
    require(not s.completions() and len(s.profile()["recentActivities"]) == 2, "自由代码学习记录异常")
    for scope in ("ALL", "USER_TESTS"):
        s.request(s.path + "/runs", {"scope": scope}, error=(409, "CAPABILITY_UNSUPPORTED"))


def verify_timeout_history(jobs, responses, sid, data):
    """Verify each accepted step for the looping binary-search fixture."""
    trials = []
    for job in jobs:
        if job["submissionId"] != sid:
            continue
        value = job["input"]
        if not trials or trials[-1][0] != value:
            trials.append((value, set()))
        if responses.get(job["jobId"]) == "TIME_LIMIT":
            trials[-1][1].add(job["jobId"])

    require(trials, "缺少学生提交的搜索记录")
    before = len(trials[0][0]["nums"])
    after = len(data["input"]["nums"])
    fields(data["shrink"], beforeSize=before, afterSize=after)
    for index, (value, timeouts) in enumerate(trials):
        size = len(value["nums"])
        if index:
            require(size < len(trials[index-1][0]["nums"]), "反例未按长度缩减")
        require(len(timeouts) >= 2, f"长度 {size} 的反例只有 {len(timeouts)} 次独立超时")
        if value != data["input"]:
            continue
        # A deadline can interrupt the *next* trial before its repeat. Only
        # the last confirmed input may be returned in that case.
        pending = trials[index+1:]
        if pending:
            require(data["stopReason"] == "BUDGET_REACHED" and len(pending) == 1
                    and len(pending[0][0]["nums"]) < after and len(pending[0][1]) < 2,
                    "返回反例与最后确认的输入不一致")
        return
    raise AssertionError("返回的反例不在当前提交的搜索记录中")


def search(s, seed, found=True):
    start = len(s.probe.jobs)
    ev = s.evidence(s.request(s.path + "/counterexamples", {"seed": seed}), "TIME_LIMIT" if found else "INCOMPLETE")
    data = ev["data"]
    fields(data, seed=seed, found=found)
    fields(data["oracle"], oracleStatus="REVIEWED", oracleType="REVIEWED_REFERENCE")
    fields(data["inputDomain"], resourceId=BS, resourceVersion=1, sourceType="CURATED")
    jobs = s.probe.jobs[start:]
    require(jobs and data["candidatesTried"] > 0, "没有实际尝试")
    for job in jobs:
        nums = job["input"]["nums"]
        require(len(nums) <= 1000 and nums == sorted(set(nums)) and
                all(abs(n) <= 1000000 for n in nums + [job["input"]["target"]]), "搜索输入越界")
    if found:
        fields(data, failureVerdict="TIME_LIMIT")
        fields(data["actual"], executionStatus="TIME_LIMIT")
        require(data["failureSignature"] and data["confirmations"] >= 2, "缺少失败签名或重试")
        fields(s.request("inputs/" + data["inputRef"]), value=data["input"], submissionId=s.sid)
        nums = data["input"]["nums"]
        target = data["input"]["target"]
        fields(data, expected=nums.index(target) if target in nums else -1)
        verify_timeout_history(jobs, s.probe.responses, s.sid, data)
    return data


def ct_01(s):
    s.curated()
    s.submit(LOOP)
    data = search(s, "101")
    s.run("CUSTOM", "TIME_LIMIT", ref=data["inputRef"], status="TIME_LIMIT")


def ct_02(s):
    s.curated()
    s.submit(LOOP)
    for seed, reason in [("102", "FOUND"), ("101", "BUDGET_REACHED")]:
        if reason == "BUDGET_REACHED":
            s.probe.fault = "budget"
            s.probe.jobs.clear()
        data = search(s, seed)
        fields(data, stopReason=reason)
        shrink = data["shrink"]
        require(shrink["attempts"] > 0 and shrink["beforeSize"] > shrink["afterSize"] == len(data["input"]["nums"]),
                "未保留已确认的较小反例")
    require(s.probe.injected, "未触发预算分支")
    pending = s.probe.jobs[6]
    require(s.probe.responses.get(pending["jobId"]) == "TIME_LIMIT" and pending["input"] != data["input"],
            "预算耗尽前应有一次未被采纳的更小输入超时")


def ct_03(s):
    s.curated()
    s.submit(RIGHT)
    data = search(s, "101", False)
    fields(data, inputRef=None, input=None, expected=None, actual=None, failureVerdict=None,
           failureSignature=None, confirmations=0)
    require(data["stopReason"] in ("EXHAUSTED", "BUDGET_REACHED") and not s.completions(), "未找到不代表正确")


def trace(s, value, limit=50):
    ref = s.register(value)
    ev = s.evidence(s.request(s.path + "/traces", {"inputRef": ref}), "NOT_APPLICABLE")
    manifest = ev["data"]
    path = "traces/" + manifest["traceId"]
    require(s.request(path) == manifest, "回放清单与证据不一致")
    fields(manifest, submissionId=s.sid, inputRef=ref)
    events = []
    while True:
        url = path + f"/events?afterEventId={len(events)}&limit={limit}"
        page = s.request(url)
        if not events:
            require(page == s.request(url), "重复读取的封存页不一致")
        require(0 < len(page["items"]) <= limit, "事件页大小不合法")
        for event in page["items"]:
            fields(event, eventId=len(events)+1, submissionId=s.sid, inputRef=ref, traceId=manifest["traceId"])
            events.append(event)
        fields(page, nextAfterEventId=len(events), hasMore=len(events) < manifest["eventCount"])
        if not page["hasMore"]:
            break
    fields(manifest, eventCount=len(events))
    fields(s.request(path + f"/events?afterEventId={len(events)}"), items=[], hasMore=False)
    return manifest, events


def ct_05(s):
    s.custom()
    s.submit(COUNT)
    actual(s.run("CUSTOM", "NOT_APPLICABLE", EXAMPLE), 2)
    manifest, events = trace(s, EXAMPLE, limit=4)
    fields(manifest, status="COMPLETE")
    seen = []
    for event in events:
        if event["kind"] == "LOCATION":
            fields(event, source="Solution.java", phase="BEFORE_LOCATION")
            line = event["line"]
            require(1 <= line <= len(COUNT.splitlines()), "源码位置越界")
            if "if (value" in COUNT.splitlines()[line-1]:
                fields(event["arrays"], nums=EXAMPLE["nums"])
                seen.append((event["locals"]["value"], event["locals"]["count"]))
    require(seen == [(1, 0), (-1, 1), (1, 1)], f"执行前状态不一致 {seen}")
    require([e["returnValue"] for e in events if e["kind"] == "METHOD_EXIT"] == [2], "退出值与运行不符")


FACT = """public class Main {
    static int fact(int n) {
        if (n == 1) return 1;
        return n * fact(n - 1);
    }
    public static void main(String[] args) {
        int answer = fact(3);
        try {
            throw new IllegalArgumentException("caught");
        } catch (IllegalArgumentException ex) {
            System.out.println(answer);
        }
    }
}
"""
LOOP_2000 = main_program("int sum = 0;\nfor (int i = 0; i < 2000; ++i) {\n    sum += i;\n}\nSystem.out.print(sum);")


def ct_06(s):
    s.submit(FACT)
    manifest, events = trace(s, {"stdin": ""})
    fields(manifest, status="COMPLETE")
    active, exits, frames, caught = [], [], {}, False
    for e in events:
        frame = e["frameId"]
        if e["kind"] == "METHOD_ENTER":
            active.insert(0, frame)
        require([x["frameId"] for x in e["stack"]] == active and active[0] == frame, "回放调用栈顺序或帧标识错误")
        if e["method"] == "Main.fact":
            if e["kind"] == "LOCATION":
                n = e["locals"]["n"]
                require(frames.setdefault(frame, n) == n == 5-len(active), "递归参数混帧")
            if e["kind"] == "METHOD_EXIT":
                fields(e, phase="AFTER_RETURN")
                exits.append(e["returnValue"])
        if e["kind"] == "METHOD_EXIT":
            active.pop(0)
        if e["kind"] == "EXCEPTION":
            fields(e, phase="ON_EXCEPTION")
            fields(e["exception"], type="java.lang.IllegalArgumentException", caught=True)
            caught = True
    require(len(frames) == 3 and exits == [1, 2, 6] and caught, "递归返回或异常事件缺失")


def ct_07(s):
    s.submit(LOOP_2000)
    manifest, events = trace(s, {"stdin": ""})
    fields(s.probe.jobs[-1]["traceOptions"], maxEvents=800)
    fields(manifest, status="TRUNCATED", truncated=True, truncationReason="EVENT_LIMIT", eventCount=800)
    fields(events[-1], kind="TRUNCATION", eventId=800, truncationReason="EVENT_LIMIT")
    require(manifest["executionStatus"] != "TIME_LIMIT", "采集截断误判为算法超时")


def ct_08(s):
    s.custom()
    s.submit(source("trace/unsupported-collection/Solution.java"))
    manifest, events = trace(s, EXAMPLE)
    fields(manifest, status="COMPLETE")
    variables = [e["locals"] for e in events]
    for name, kind in [("frequencies", "java.util.HashMap"), ("initial", "Solution$Frequency")]:
        objects = [v[name] for v in variables if name in v]
        require(objects and len({o["objectId"] for o in objects}) == 1, "对象标识缺失或不稳定")
        for obj in objects:
            fields(obj, type=kind, displayStatus="UNSUPPORTED")
            require(obj["objectId"] and set(obj) == {"objectId", "type", "displayStatus"}, "展开了对象内部数据")
    require({v["toStringCalls"] for v in variables if "toStringCalls" in v} == {0}, "toString 调用次数错误")
    require({v["prefix"] for v in variables if "prefix" in v} == {0, 1}, "前缀和不可见")


def sec_01(s):
    s.curated()
    s.submit(RIGHT)
    s.cancel_held("ALL")
    fields(s.profile(), recentActivities=[], recentCompletions=[])
    ev = s.run("ALL", "PASSED_TESTS")
    path = "tasks/" + ev["taskId"]
    for _ in range(2):
        fields(s.request(path + "/cancel", {}), cancelApplied=False, state="SUCCEEDED")
    fields(s.request(path)["resultRef"], id=ev["evidenceId"])
    require(len(s.profile()["recentActivities"]) == len(s.completions()) == 1, "取消的任务发布了学习记录")


def sec_04(s):
    # This session and its single failed-tool snapshot exist only in the transient H2 database.
    s.api.tokens.append(s.token)
    s.auth = {"Authorization": "Bearer " + s.token}
    s.sub = s.request("submissions/s-negative")
    s.sid, s.path = "s-negative", "submissions/s-negative"
    bad = s.request("evidence/ev-negative")
    fields(bad, **s.ctx, submissionId=s.sid, codeHash=s.sub["codeHash"], toolStatus="FAILED")
    s.request("tutor/messages", s.message("请解释", 1, ["ev-negative"]), error=(422, "EVIDENCE_INVALID"))
    first = s.submit(SQUARE)
    ev = s.run("CUSTOM", "NOT_APPLICABLE", {"stdin": "3\n"})
    second = s.submit(SQUARE)
    require(first["codeHash"] == second["codeHash"] and first["submissionId"] != s.sid, "同码不同提交前提不成立")
    s.request("tutor/messages", s.message("请解释", 1, [ev["evidenceId"]]), error=(422, "EVIDENCE_INVALID"))
    fields(s.request("tutor/conversations/" + s.conv + "/messages"), items=[])
    good = s.run("CUSTOM", "NOT_APPLICABLE", {"stdin": "3\n"})
    s.ask("解释本次结果", 1, good, fallback=True)


def sec_08(s):
    s.draft(s.definition)
    s.request(s.ex + "/extractions", {"draftRevision": 1}, error=(502, "MODEL_UNAVAILABLE"))
    s.edit(s.definition, 1)
    s.confirm([case(EXAMPLE, 3)])
    history = s.request(s.ex + "/history")["items"]
    query = f"sourceType=CUSTOM&exerciseId={s.ctx['exerciseId']}&exerciseVersion=1&testVersion=1&language=java"
    key = s.request("drafts/lookup?" + query)["draftKey"]
    s.put("drafts/" + key, dict(s.ctx, entrySpec=s.spec, source=COUNT, language="java", baseRevision=0))
    fields(s.request("drafts/lookup?" + query), exists=True, revision=1)
    fields(s.request("drafts/" + key), source=COUNT)
    s.submit(COUNT)
    empty = s.ask("这题通过了吗？", 1, fallback=True)
    fields(empty, diagnosis="本次没有可引用的运行证据。")
    ev = s.run("CUSTOM", "NOT_APPLICABLE", EXAMPLE)
    actual(ev, 2)
    reply = s.ask("能否解释结果？", 2, ev, fallback=True)
    require("NOT_APPLICABLE" in reply["diagnosis"] and "通过" not in reply["diagnosis"], "降级回复混淆结论")
    require(history and history == s.request(s.ex + "/history")["items"], "历史记录改变")


def supplement(s, deny):
    s.curated()
    s.submit(RIGHT)
    msg = s.message("缺少证据，请先调用 runTests 补测公开样例，再引用证据编号解释覆盖范围。", 1, [])
    key = str(uuid.uuid4())
    task = s.request("tutor/messages", msg, idem=key)
    fields(s.request("tutor/messages", msg, idem=key), taskId=task["taskId"])
    done = s.wait(task, "FAILED" if deny else "SUCCEEDED")
    jobs = [j for j in s.probe.jobs if j["taskId"] == task["taskId"]]
    require(len(jobs) == 1 and jobs[0]["testScope"] in ("SAMPLE", "ALL"), "未按约定只补测一次")
    job = jobs[0]
    fields(job, **s.ctx, mode="TEST", submissionId=s.sid, codeHash=s.sub["codeHash"])

    def instant(stamp):
        return datetime.fromisoformat(stamp.replace("Z", "+00:00"))

    seconds = (instant(job["deadlineAt"]) - instant(done["createdAt"])).total_seconds()
    require(119 <= seconds <= 120.01, "补测未继承父任务的 120 秒预算")
    if deny:
        fields(done["error"], code="TOOL_BUDGET_EXCEEDED")
        return
    reply = s.request("tutor/replies/" + done["resultRef"]["id"])
    fields(reply, deliveryMode="MODEL", submissionId=s.sid)
    refs = reply["content"]["evidenceRefs"]
    require(len(refs) == 1, "没有引用补测证据")
    ev = s.request("evidence/" + refs[0])
    fields(ev, taskId=done["taskId"], submissionId=s.sid, toolStatus="SUCCESS")
    fields(ev["data"], scope=job["testScope"])
    s.ask("只解释已有证据中的结果，不再执行。", 1, ev)
    require(not s.completions() or s.completions()[0]["maxHintLevel"] < 4, "补测不应查看参考解")


def curated_16(s):
    # A deterministic contract peer asks twice, even when the policy disallows it.
    supplement(s.contract, True)
    if not s.live:
        raise NeedsModel()
    supplement(s, False)


CASES = {
    "REG-CUR-01": curated_01, "REG-CUR-02": curated_02, "REG-CUR-03": curated_03,
    "REG-CUR-04": curated_04, "REG-CUR-05": curated_05, "REG-CUR-06": curated_06,
    "REG-CUR-07": curated_07, "REG-CUR-08": curated_08, "REG-CUR-09": curated_09,
    "REG-CUR-10": curated_10, "REG-CUR-11": curated_11, "REG-CUR-13": curated_13, "REG-CUR-16": curated_16,
    "REG-CUS-02": custom_02, "REG-CUS-05": custom_05, "REG-CUS-06": custom_06,
    "REG-CUS-07": custom_07, "REG-CUS-08": custom_08, "REG-CUS-09": custom_09,
    "REG-CUS-15": custom_15, "REG-CUS-16": custom_16, "REG-CUS-19": custom_19, "REG-CUS-20": custom_20,
    "REG-FREE-01": free_01, "REG-FREE-02": free_02, "REG-FREE-03": free_03,
    "REG-FREE-05": free_05, "REG-FREE-07": free_07,
    "REG-CT-01": ct_01, "REG-CT-02": ct_02, "REG-CT-03": ct_03, "REG-CT-05": ct_05,
    "REG-CT-06": ct_06, "REG-CT-07": ct_07, "REG-CT-08": ct_08,
    "REG-SEC-01": sec_01, "REG-SEC-04": sec_04, "REG-SEC-08": sec_08,
}
