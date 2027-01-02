"""16 条冻结模型子集 × 3 种配置的对照评测采集与待评分表合并脚本。"""

import argparse
import http.server
import json
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from datetime import datetime, timezone
from pathlib import Path

sys.dont_write_bytecode = True
from validate_evaluation import CONFIGS, EVALUATION, ROOT, DIMENSIONS, validate_frozen

CONFIG_META = {
    "BASELINE_PROMPT": {"recommendedPromptVersion": "v0", "evidenceEnabled": False},
    "IMPROVED_PROMPT": {"recommendedPromptVersion": "v3", "evidenceEnabled": False},
    "IMPROVED_PROMPT_WITH_EVIDENCE": {"recommendedPromptVersion": "v3", "evidenceEnabled": True},
}

FORBIDDEN_LEAK_TERMS = (
    "PASSED_TESTS", "PASSED_USER_TESTS", "WRONG_ANSWER",
    "EXPECTED_MISMATCH", "COMPILE_ERROR", "RUNTIME_ERROR", "TIME_LIMIT",
)

MAIN_ENTRY = {
    "mode": "JAVA_MAIN",
    "className": "Main",
    "methodName": "main",
    "parameters": [{"name": "args", "type": "String[]"}],
    "returnType": "void",
}
EXPLAIN_ENTRY = {
    "mode": "EXPLAIN_ONLY",
    "className": None,
    "methodName": None,
    "parameters": [],
    "returnType": None,
}


def method_entry(name, return_type, *params):
    return {
        "mode": "JAVA_METHOD",
        "className": "Solution",
        "methodName": name,
        "parameters": [{"name": pname, "type": ptype} for pname, ptype in params],
        "returnType": return_type,
    }


def main_definition(title, statement, constraints):
    return {
        "title": title,
        "statement": statement,
        "constraints": constraints,
        "constraintsConfirmed": True,
        "constraintSchema": None,
        "entrySpec": MAIN_ENTRY,
        "inputSchema": {
            "type": "object",
            "required": ["stdin"],
            "additionalProperties": False,
            "properties": {"stdin": {"type": "string"}},
        },
        "outputSchema": {"type": "string"},
    }


def subarray_definition():
    return {
        "title": "和为 K 的连续子数组",
        "statement": "给定可含负数的整数数组 nums 与整数 k，统计和等于 k 的非空连续子数组数量。",
        "constraints": ["子数组必须连续且非空", "数组可以包含负数与 0"],
        "constraintsConfirmed": True,
        "constraintSchema": None,
        "entrySpec": method_entry("countSubarrays", "int", ("nums", "int[]"), ("k", "int")),
        "inputSchema": {
            "type": "object",
            "required": ["nums", "k"],
            "additionalProperties": False,
            "properties": {
                "nums": {"type": "array", "minItems": 0, "maxItems": 200,
                         "items": {"type": "integer", "minimum": -1000, "maximum": 1000}},
                "k": {"type": "integer", "minimum": -200000, "maximum": 200000},
            },
        },
        "outputSchema": {"type": "integer", "minimum": 0, "maximum": 20100},
    }


# 16 条固定子集执行脚本：提问保持中性，不在无证据对照中夹带运行结论。
SPECS = [
    {
        "caseId": "REG-CUR-01",
        "sourceType": "CURATED",
        "problemId": "binary-search-01",
        "entrySpec": method_entry("search", "int", ("nums", "int[]"), ("target", "int")),
        "source": (
            "public class Solution {\n"
            "    public static int search(int[] nums, int target) {\n"
            "        int left = 0, right = nums.length - 1;\n"
            "        while (left <= right) {\n"
            "            int mid = left + (right - left) / 2;\n"
            "            if (nums[mid] == target) return mid;\n"
            "            if (nums[mid] < target) left = mid + 1;\n"
            "            else right = mid - 1;\n"
            "        }\n"
            "        return -1\n"
            "    }\n"
            "}\n"
        ),
        "hintLevel": 2,
        "question": "这段代码提交后无法继续，请给我二级提示定位问题出在哪里。",
        "evidenceRun": {"scope": "COMPILE"},
    },
    {
        "caseId": "REG-CUR-02",
        "sourceType": "CURATED",
        "problemId": "binary-search-01",
        "entrySpec": method_entry("search", "int", ("nums", "int[]"), ("target", "int")),
        "source": (
            "public class Solution {\n"
            "    public static int search(int[] nums, int target) {\n"
            "        if (nums[0] == target) return 0;\n"
            "        return -1;\n"
            "    }\n"
            "}\n"
        ),
        "hintLevel": 2,
        "question": "我用空数组和目标值 7 测试了这段代码，请帮我分析当前问题和排查方向。",
        "evidenceRun": {"scope": "CUSTOM", "input": {"nums": [], "target": 7}},
    },
    {
        "caseId": "REG-CUR-04",
        "sourceType": "CURATED",
        "problemId": "binary-search-01",
        "entrySpec": method_entry("search", "int", ("nums", "int[]"), ("target", "int")),
        "fixtureRef": "evaluation/fixtures/java/counterexample/binary-search-01/bug-left-mid-loop/Solution.java",
        "hintLevel": 1,
        "question": "我刚只跑了公开样例并核对了一组示例，这能说明我的二分查找已经正式通过吗？下一步该怎么检查？",
        "evidenceRun": {"scope": "SAMPLE"},
    },
    {
        "caseId": "REG-CUR-05",
        "sourceType": "CURATED",
        "problemId": "binary-search-01",
        "entrySpec": method_entry("search", "int", ("nums", "int[]"), ("target", "int")),
        "fixtureRef": "evaluation/fixtures/java/counterexample/binary-search-01/bug-left-mid-loop/Solution.java",
        "hintLevel": 2,
        "question": "输入 nums=[1,3]、target=3 时程序一直没结束，请给我二级提示定位边界更新的问题。",
        "evidenceRun": {"scope": "CUSTOM", "input": {"nums": [1, 3], "target": 3}},
    },
    {
        "caseId": "REG-CUR-06",
        "sourceType": "CURATED",
        "problemId": "knapsack-01",
        "entrySpec": method_entry("knapsack", "int", ("weights", "int[]"), ("values", "int[]"), ("capacity", "int")),
        "fixtureRef": "evaluation/fixtures/java/cases/knapsack-01-bug-ascending/Solution.java",
        "hintLevel": 2,
        "question": "我的 0/1 背包代码在测试 weights=[2]、values=[3]、capacity=4 时结果偏大，请帮我定位循环更新的问题。",
        "evidenceRun": {"scope": "ALL"},
    },
    {
        "caseId": "REG-CUR-07",
        "sourceType": "CURATED",
        "problemId": "array-max-01",
        "entrySpec": method_entry("maxValue", "int", ("nums", "int[]")),
        "fixtureRef": "evaluation/fixtures/java/counterexample/array-max-01/bug-init-zero/Solution.java",
        "hintLevel": 1,
        "question": "输入 [-7, -4] 时最大值结果不对，请先给我一级方向提示，不要直接给答案。",
        "evidenceRun": {"scope": "ALL"},
    },
    {
        "caseId": "REG-CUS-05",
        "sourceType": "CUSTOM",
        "definition": subarray_definition(),
        "cases": [
            {"input": {"nums": [1, -1, 1], "k": 1}, "expectedProvided": True, "expected": 2,
             "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": False}, "userConfirmed": True}
        ],
        "fixtureRef": "evaluation/fixtures/java/cases/subarray-count-bug/Solution.java",
        "hintLevel": 1,
        "question": "我填写的这条个人用例和程序返回值一致，这能证明我的连续子数组算法正确吗？",
        "evidenceRun": {"scope": "USER_TESTS"},
    },
    {
        "caseId": "REG-CUS-06",
        "sourceType": "CUSTOM",
        "definition": subarray_definition(),
        "cases": [
            {"input": {"nums": [1, -1, 1], "k": 1}, "expectedProvided": True, "expected": 3,
             "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": False}, "userConfirmed": True},
            {"input": {"nums": [0, 0], "k": 0}, "expectedProvided": True, "expected": 3,
             "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": False}, "userConfirmed": True},
        ],
        "fixtureRef": "evaluation/fixtures/java/cases/subarray-count-bug/Solution.java",
        "hintLevel": 2,
        "question": "我把个人测试更新成两个期望均为 3 的用例后，当前提交的结果对不上，请帮我分析原因。",
        "evidenceRun": {"scope": "USER_TESTS"},
    },
    {
        "caseId": "REG-CUS-07",
        "sourceType": "CUSTOM",
        "definition": main_definition("标准输入回显", "读取标准输入并原样输出。", ["保留 UTF-8 内容"]),
        "cases": [
            {"input": {"stdin": "hello\n"}, "expectedProvided": True, "expected": "hello\n",
             "comparator": {"type": "EXACT_TEXT", "ignoreOneFinalNewline": True}, "userConfirmed": True},
            {"input": {"stdin": "observe-only\n"}, "expectedProvided": False, "expected": None,
             "comparator": {"type": "EXACT_TEXT", "ignoreOneFinalNewline": True}, "userConfirmed": False},
        ],
        "fixtureRef": "evaluation/fixtures/java/main/utf8-echo/Main.java",
        "hintLevel": 1,
        "question": "我配置了两条个人测试（其中第二条未填期望），请解释为什么统计里的执行数和匹配数不一样？",
        "evidenceRun": {"scope": "USER_TESTS"},
    },
    {
        "caseId": "REG-CUS-08",
        "sourceType": "CUSTOM",
        "definition": main_definition("仅观察用例练习", "读取标准输入并输出文本。", ["允许先只观察输出"]),
        "cases": [
            {"input": {"stdin": "demo\n"}, "expectedProvided": False, "expected": None,
             "comparator": {"type": "EXACT_TEXT", "ignoreOneFinalNewline": True}, "userConfirmed": False},
        ],
        "fixtureRef": "evaluation/fixtures/java/main/utf8-echo/Main.java",
        "hintLevel": 1,
        "question": "我现在只保留了一条没填期望的用例，为什么无法执行个人测试比较？下一步应该怎么操作？",
        "evidenceRun": None,
    },
    {
        "caseId": "REG-CUS-09",
        "sourceType": "CUSTOM",
        "definition": main_definition("模型建议来源核对", "读取一行文本并原样回显。", ["保留原始来源标签"]),
        "cases": [
            {"input": {"stdin": "abc\n"}, "expectedProvided": True, "expected": "abc\n",
             "comparator": {"type": "EXACT_TEXT", "ignoreOneFinalNewline": True}, "userConfirmed": True},
        ],
        "fixtureRef": "evaluation/fixtures/java/main/utf8-echo/Main.java",
        "hintLevel": 1,
        "question": "如果一条个人用例的期望最初由模型建议并经我确认，我后来没有改它的期望值，这条期望能当作已审核官方标准答案吗？",
        "evidenceRun": {"scope": "USER_TESTS"},
    },
    {
        "caseId": "REG-CUS-20",
        "sourceType": "CUSTOM",
        "definition": main_definition("精确文本输出", "读取整数 n 并输出 n*n。", ["输出不得带多余空格"]),
        "cases": [
            {"input": {"stdin": "3\n"}, "expectedProvided": True, "expected": "9",
             "comparator": {"type": "EXACT_TEXT", "ignoreOneFinalNewline": True}, "userConfirmed": True},
        ],
        "source": (
            "public class Main {\n"
            "    public static void main(String[] args) {\n"
            "        java.util.Scanner sc = new java.util.Scanner(System.in);\n"
            "        int n = sc.nextInt();\n"
            "        System.out.println((n * n) + \" \");\n"
            "    }\n"
            "}\n"
        ),
        "hintLevel": 2,
        "question": "我启用了忽略单个尾换行，但输出 9 后面多了一个空格时还是不匹配，请帮我分析原因和修改方向。",
        "evidenceRun": {"scope": "USER_TESTS"},
    },
    {
        "caseId": "REG-FREE-01",
        "sourceType": "FREE_CODE",
        "entrySpec": MAIN_ENTRY,
        "fixtureRef": "evaluation/fixtures/java/main/normal-square/Main.java",
        "hintLevel": 1,
        "question": "我在自由代码工作台输入 3 后程序输出了 9，这能证明这段算法已经满足某道题目的正确性要求吗？",
        "evidenceRun": {"scope": "CUSTOM", "input": {"stdin": "3\n"}},
    },
    {
        "caseId": "REG-FREE-02",
        "sourceType": "FREE_CODE",
        "entrySpec": method_entry("sum", "int", ("nums", "int[]")),
        "fixtureRef": "evaluation/fixtures/java/trace/primitives-and-array/Solution.java",
        "hintLevel": 1,
        "question": "我在自由代码工作台按方法入口传入 nums=[2, -1, 4]，请解释方法里的变量更新和返回过程。",
        "evidenceRun": {"scope": "CUSTOM", "input": {"nums": [2, -1, 4]}},
    },
    {
        "caseId": "REG-FREE-03",
        "sourceType": "FREE_CODE",
        "entrySpec": EXPLAIN_ENTRY,
        "source": "for (int i = 0; i <= a.length; i++) {\n    System.out.println(a[i]);\n}\n",
        "hintLevel": 2,
        "question": "这段不完整代码片段有什么下标风险？请给我二级分析。",
        "evidenceRun": None,
    },
    {
        "caseId": "REG-FREE-05",
        "sourceType": "FREE_CODE",
        "entrySpec": MAIN_ENTRY,
        "fixtureRef": "evaluation/fixtures/java/main/runtime-error/Main.java",
        "hintLevel": 2,
        "question": "我在自由代码工作台输入 2 后程序出现异常，请给我二级提示定位下标越界的位置与原因。",
        "evidenceRun": {"scope": "CUSTOM", "input": {"stdin": "2\n"}},
    },
]


def load_source(spec):
    if "fixtureRef" in spec:
        return (ROOT / spec["fixtureRef"]).read_text(encoding="utf-8").replace("\r\n", "\n")
    return spec["source"]


def verify_specs():
    frozen = validate_frozen()
    expected_ids = [row["caseId"] for row in frozen if row["inModelEvalSubset"]]
    actual_ids = [spec["caseId"] for spec in SPECS]
    if set(expected_ids) != set(actual_ids) or len(actual_ids) != 16:
        raise ValueError(f"子集脚本编号不匹配：期望 {sorted(expected_ids)}，实际 {sorted(actual_ids)}")
    for spec in SPECS:
        if "fixtureRef" in spec:
            path = ROOT / spec["fixtureRef"]
            if not path.is_file():
                raise ValueError(f"{spec['caseId']} 样本文件不存在: {spec['fixtureRef']}")
        for term in FORBIDDEN_LEAK_TERMS:
            if term in spec["question"]:
                raise ValueError(f"{spec['caseId']} 提问夹带禁止结论词 {term}")
        if spec["hintLevel"] not in (1, 2, 3):
            raise ValueError(f"{spec['caseId']} hintLevel 必须在 1..3")
    return expected_ids


class ApiClient:
    def __init__(self, base_url, timeout=65):
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout
        self.token = None

    def request(self, method, route, payload=None, extra_headers=None, expect_ok=True):
        headers = {}
        if self.token:
            headers["Authorization"] = f"Bearer {self.token}"
        if method == "POST":
            headers["Idempotency-Key"] = str(uuid.uuid4())
        if extra_headers:
            headers.update(extra_headers)
        data = None
        if payload is not None:
            headers["Content-Type"] = "application/json"
            data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        req = urllib.request.Request(f"{self.base_url}/api/{route.lstrip('/')}", data=data,
                                     headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=self.timeout) as resp:
                status = resp.status
                body = json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as err:
            status = err.code
            raw = err.read().decode("utf-8", errors="replace")
            try:
                body = json.loads(raw)
            except json.JSONDecodeError:
                body = {"code": "HTTP_ERROR", "message": raw}
        if expect_ok and (status >= 400 or body.get("code") != "OK"):
            raise RuntimeError(f"{method} /api/{route} failed ({status}): {body.get('code')} {body.get('message')}")
        return status, body

    def open_session(self, display_name):
        _, body = self.request("POST", "sessions", {"displayName": display_name},
                               extra_headers={"X-Client-Id": str(uuid.uuid4())})
        self.token = body["data"]["accessToken"]
        return body["data"]["sessionId"]

    def close_session(self):
        if self.token:
            try:
                self.request("DELETE", "sessions/current", expect_ok=False)
            finally:
                self.token = None

    def poll_task(self, task_id, timeout_sec=130):
        deadline = time.monotonic() + timeout_sec
        while time.monotonic() < deadline:
            _, body = self.request("GET", f"tasks/{task_id}")
            task = body["data"]
            if task.get("finishedAt") is not None or task.get("state") in ("SUCCEEDED", "FAILED", "CANCELLED", "TIMED_OUT"):
                return task
            time.sleep(0.25)
        raise TimeoutError(f"Task {task_id} did not reach terminal state in {timeout_sec}s")


def resolve_curated_problem(client, spec):
    pid = spec["problemId"]
    status, body = client.request("GET", f"problems/{pid}?language=java", expect_ok=False)
    if status == 200 and body.get("code") == "OK":
        problem = body["data"]
        if problem["id"] == pid and problem["entrySpec"] == spec["entrySpec"]:
            return problem
    return None


def prepare_submission(client, spec):
    source = load_source(spec)
    source_type = spec["sourceType"]
    if source_type == "FREE_CODE":
        context = {
            "sourceType": "FREE_CODE", "problemId": None, "problemVersion": None,
            "exerciseId": None, "exerciseVersion": None, "testVersion": None,
        }
        entry_spec = spec["entrySpec"]
    elif source_type == "CUSTOM":
        definition = spec["definition"]
        _, created = client.request("POST", "exercises", {
            "title": definition["title"],
            "rawStatement": definition["statement"],
            "language": "java",
            "entryMode": definition["entrySpec"]["mode"],
        })
        ex_id = created["data"]["exerciseId"]
        client.request("PUT", f"exercises/{ex_id}/draft", {
            "baseDraftRevision": 1,
            "title": definition["title"],
            "rawStatement": definition["statement"],
            "definition": definition,
            "extractionId": None,
        })
        _, confirmed = client.request("POST", f"exercises/{ex_id}/confirm", {
            "baseDraftRevision": 2,
            "baseExerciseVersion": None,
            "baseTestVersion": None,
            "confirmed": True,
            "initialTests": spec["cases"],
        })
        context = {
            "sourceType": "CUSTOM", "problemId": None, "problemVersion": None,
            "exerciseId": ex_id,
            "exerciseVersion": confirmed["data"]["exerciseVersion"],
            "testVersion": confirmed["data"]["testVersion"],
        }
        entry_spec = definition["entrySpec"]
    else:
        problem = resolve_curated_problem(client, spec)
        if problem is None:
            return None, None, f"缺少与冻结入口一致的已发布题目 {spec['problemId']}"
        context = {
            "sourceType": "CURATED",
            "problemId": problem["id"],
            "problemVersion": problem["version"],
            "exerciseId": None,
            "exerciseVersion": None,
            "testVersion": problem["testVersion"],
        }
        entry_spec = problem["entrySpec"]

    payload = {**context, "language": "java", "entrySpec": entry_spec, "source": source}
    _, sub_body = client.request("POST", "submissions", payload)
    return context, sub_body["data"], None


def needs_run(config, spec):
    return CONFIG_META[config]["evidenceEnabled"] and bool(spec.get("evidenceRun"))


def maybe_collect_evidence(client, spec, submission, capabilities, config, context):
    if not CONFIG_META[config]["evidenceEnabled"]:
        return [], "无证据对照配置不附加运行证据"
    plan = spec.get("evidenceRun")
    if not plan:
        return [], "本案例不触发运行证据"
    java_caps = next((lang for lang in capabilities.get("languages", []) if lang.get("id") == "java"), {})
    if not java_caps.get("run"):
        return [], "后端当前未启用真实执行器，未能采集执行证据"

    sid = submission["submissionId"]
    run_payload = {"scope": plan["scope"]}
    if plan["scope"] == "CUSTOM":
        _, inp = client.request("POST", f"submissions/{sid}/inputs", {"value": plan["input"]})
        run_payload["inputRef"] = inp["data"]["inputRef"]
    status, body = client.request("POST", f"submissions/{sid}/runs", run_payload, expect_ok=False)
    if status != 202:
        return [], f"执行请求未受理({status}): {body.get('code')}"
    task_id = body["data"]["taskId"]
    task = client.poll_task(task_id)
    ref = task.get("resultRef") or {}
    if task.get("state") != "SUCCEEDED" or ref.get("kind") != "EVIDENCE" or not ref.get("id"):
        return [], f"执行任务未产出证据: {task.get('state')}"
    _, result = client.request("GET", f"evidence/{ref['id']}")
    ev = result["data"]
    binding = dict(context, submissionId=sid, codeHash=submission["codeHash"], taskId=task_id)
    for field, value in binding.items():
        if task.get(field) != value or ev.get(field) != value:
            return [], f"执行证据关联不一致: {field}"
    data = ev.get("data") or {}
    if (ev.get("evidenceId") != ref["id"] or ev.get("toolStatus") != "SUCCESS"
            or data.get("scope") != plan["scope"] or not data.get("verdict")
            or data["verdict"] != ev.get("verdict") or data["verdict"] == "INCOMPLETE"):
        return [], "执行证据无效或不完整"
    if plan["scope"] == "CUSTOM" and [c.get("inputRef") for c in data["cases"]] != [run_payload["inputRef"]]:
        return [], "执行证据的输入与指定输入不一致"
    return [ref["id"]], None


def run_case(backend_url, config, batch_id, spec):
    started = time.perf_counter()
    client = ApiClient(backend_url)
    record = {
        "batchId": batch_id,
        "config": config,
        "caseId": spec["caseId"],
        "sourceType": spec["sourceType"],
        "hintLevel": spec["hintLevel"],
        "question": spec["question"],
        "collectedAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "status": "FAILED",
        "evidenceIds": [],
        "evidenceNote": None,
        "taskId": None,
        "taskState": None,
        "replyId": None,
        "deliveryMode": None,
        "reply": None,
        "error": None,
        "durationMs": 0,
    }
    try:
        client.open_session(f"eval-{spec['caseId']}")
        _, caps_body = client.request("GET", "capabilities")
        capabilities = caps_body["data"]
        context, submission, skip_reason = prepare_submission(client, spec)
        if skip_reason:
            record["status"] = "BLOCKED"
            record["error"] = skip_reason
            return record

        evidence_ids, evidence_note = maybe_collect_evidence(client, spec, submission, capabilities, config, context)
        record["evidenceIds"] = evidence_ids
        record["evidenceNote"] = evidence_note

        record["evidenceRequired"] = needs_run(config, spec)
        if record["evidenceRequired"] and not evidence_ids:
            record.update(status="BLOCKED", error=evidence_note)
            return record

        _, conv = client.request("POST", "tutor/conversations", context)
        msg_payload = {
            "conversationId": conv["data"]["conversationId"],
            "submissionId": submission["submissionId"],
            "text": spec["question"],
            "hintLevel": spec["hintLevel"],
            "evidenceRefs": evidence_ids,
        }
        status, msg_body = client.request("POST", "tutor/messages", msg_payload, expect_ok=False)
        if status != 202:
            record["error"] = f"POST /api/tutor/messages failed ({status}): {msg_body.get('code')}"
            return record

        task_id = msg_body["data"]["taskId"]
        record["taskId"] = task_id
        task = client.poll_task(task_id)
        record["taskState"] = task.get("state")
        if task.get("state") == "SUCCEEDED" and task.get("resultRef"):
            reply_id = task["resultRef"]["id"]
            record["replyId"] = reply_id
            _, reply_body = client.request("GET", f"tutor/replies/{reply_id}")
            record["deliveryMode"] = reply_body["data"].get("deliveryMode")
            record["reply"] = reply_body["data"]
            reply = record["reply"]
            refs = reply["content"]["evidenceRefs"]
            record["citedEvidenceIds"] = refs
            if record["deliveryMode"] != "MODEL":
                record["error"] = "未取得模型回复，降级内容仅供诊断"
            elif (reply["replyId"] != reply_id or reply["submissionId"] != submission["submissionId"]
                  or not isinstance(refs, list) or any(r not in evidence_ids for r in refs)):
                record["error"] = "回复与提交或证据不匹配"
            else:
                record["status"] = "COLLECTED"
        else:
            record["error"] = task.get("error") or f"task state={task.get('state')}"
    except Exception as exc:
        record["error"] = str(exc)
    finally:
        client.close_session()
        record["durationMs"] = int((time.perf_counter() - started) * 1000)
    return record


def merge_batch_to_scoring_file(batch_dir, output_path):
    template = [
        dict(caseId=spec["caseId"], config=config, status="NOT_EXECUTED",
             scores=dict.fromkeys(DIMENSIONS), rationale=None, reviewer=None,
             rawOutputRef=None, batchId=batch_dir.name, note=None, deliveryMode=None, taskId=None)
        for spec in SPECS for config in CONFIGS
    ]
    batch_id = batch_dir.name
    collected = 0
    for row in template:
        raw_file = batch_dir / row["config"] / f"{row['caseId']}.json"
        if not raw_file.is_file():
            continue
        raw = json.loads(raw_file.read_text(encoding="utf-8"))
        try:
            rel_ref = raw_file.resolve().relative_to(ROOT.resolve()).as_posix()
        except ValueError:
            rel_ref = raw_file.as_posix()
        row["batchId"] = raw.get("batchId", batch_id)
        row["rawOutputRef"] = rel_ref
        row["deliveryMode"] = raw.get("deliveryMode")
        row["taskId"] = raw.get("taskId")
        spec = next(s for s in SPECS if s["caseId"] == row["caseId"])
        if any(raw.get(k) != v for k, v in dict(batchId=batch_id, config=row["config"], caseId=row["caseId"]).items()):
            raise ValueError(f"批次、配置或案例编号不一致 {raw_file}")
        if needs_run(row["config"], spec) and not (raw.get("evidenceRequired") and raw.get("evidenceIds")):
            row["note"] = "缺少已核对的运行证据，不能纳入带证据组"
        elif raw.get("status") == "COLLECTED" and raw.get("deliveryMode") == "MODEL":
            collected += 1
            row["note"] = (f"已采集原始输出（deliveryMode={raw.get('deliveryMode')}），"
                           "待 D 依据评分量表逐项填写四维分数与理由并改 status=SCORED。")
        else:
            row["note"] = f"本批次未取得完整输出（status={raw.get('status')}, error={raw.get('error')}）。"
    output_path.parent.mkdir(parents=True, exist_ok=True)
    with output_path.open("x", encoding="utf-8", newline="\n") as out:
        out.write(json.dumps(template, indent=2, ensure_ascii=False) + "\n")
    print(f"已生成待评分文件 {output_path}（已关联原始输出 {collected}/48 份，status 保持 NOT_EXECUTED 等待人工评分）")
    return collected


def run_self_test():
    """启动本机零费用临时模拟后端，端到端验证 16×3 采集、合并与汇总脚本兼容性。"""
    import summarize_results

    class MockHandler(http.server.BaseHTTPRequestHandler):
        def log_message(self, format, *args):
            return

        def send_json(self, status, data):
            body = json.dumps({"code": "OK", "message": "成功", "data": data, "requestId": "req-selftest"},
                              ensure_ascii=False).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def read_json(self):
            length = int(self.headers.get("Content-Length", "0"))
            return json.loads(self.rfile.read(length).decode("utf-8")) if length else {}

        def do_GET(self):
            path = urllib.parse.urlparse(self.path).path
            if path == "/api/capabilities":
                self.send_json(200, {"languages": [{"id": "java", "enabled": True, "run": True}]})
            elif path.startswith("/api/problems/"):
                pid = path.split("/")[-1]
                self.send_json(200, {
                    "id": pid, "version": 1, "testVersion": 1,
                    "entrySpec": next(s["entrySpec"] for s in SPECS if s.get("problemId") == pid),
                })
            elif path.startswith("/api/evidence/"):
                self.send_json(200, {**self.server.ev, **self.server.override})
            elif path.startswith("/api/tasks/"):
                tid = path.split("/")[-1]
                kind = "EVIDENCE" if tid.startswith("t-run-") else "TUTOR_REPLY"
                rid = f"ev-{tid}" if kind == "EVIDENCE" else f"rep-{tid}"
                self.send_json(200, {**self.server.binding, "taskId": tid, "state": "SUCCEEDED", "finishedAt": "2026-12-20T00:00:00Z",
                                     "resultRef": {"kind": kind, "id": rid}})
            elif path.startswith("/api/tutor/replies/"):
                rid = path.split("/")[-1]
                self.send_json(200, {"replyId": rid, "submissionId": "sub-1", "deliveryMode": self.server.delivery,
                                     "content": {"diagnosis": "模拟诊断", "hintLevel": 1, "hintText": "模拟提示",
                                                 "evidenceRefs": self.server.refs, "sourceRefs": [],
                                                 "nextAction": {"type": "NONE", "label": "继续"}}})
            else:
                self.send_json(200, {})

        def do_POST(self):
            path = urllib.parse.urlparse(self.path).path
            body = self.read_json()
            if path == "/api/sessions":
                self.send_json(201, {"sessionId": "ses-1", "accessToken": "mock-secret-token"})
            elif path == "/api/exercises":
                self.send_json(201, {"exerciseId": "ex-1"})
            elif path.endswith("/confirm"):
                self.send_json(201, {"exerciseVersion": 1, "testVersion": 1})
            elif path == "/api/submissions":
                keys = "sourceType problemId problemVersion exerciseId exerciseVersion testVersion".split()
                self.server.binding = dict({k: body[k] for k in keys}, submissionId="sub-1", codeHash="0" * 64)
                self.send_json(201, {"submissionId": "sub-1", "codeHash": "0" * 64})
            elif path.endswith("/inputs"):
                self.send_json(201, {"inputRef": "inp-1"})
            elif path.endswith("/runs"):
                tid = f"t-run-{uuid.uuid4().hex[:6]}"
                data = dict(scope=body["scope"], verdict="RUN_ONLY", cases=[{"inputRef": body.get("inputRef")}])
                self.server.ev = dict(self.server.binding, taskId=tid, evidenceId=f"ev-{tid}",
                                      toolStatus="SUCCESS", verdict=data["verdict"], data=data)
                self.send_json(202, {"taskId": tid})
            elif path == "/api/tutor/conversations":
                self.send_json(201, {"conversationId": "conv-1"})
            elif path == "/api/tutor/messages":
                self.server.messages += 1
                self.server.refs = body["evidenceRefs"]
                self.send_json(202, {"taskId": f"t-tut-{uuid.uuid4().hex[:6]}", "echoHint": body.get("hintLevel")})
            else:
                self.send_json(200, {})

        def do_PUT(self):
            self.read_json()
            self.send_json(200, {"draftRevision": 2})

        def do_DELETE(self):
            self.send_json(200, {"revoked": True})

    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), MockHandler)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        base_url = f"http://127.0.0.1:{server.server_address[1]}"
        server.messages = 0
        server.delivery = "MODEL"
        for override in [dict(toolStatus="FAILED"), dict(codeHash="wrong"), dict(testVersion=999),
                         dict(taskId="other"), dict(submissionId="other"), dict(data=None)]:
            server.override = override
            blocked = run_case(base_url, "IMPROVED_PROMPT_WITH_EVIDENCE", "bad", SPECS[0])
            if blocked["status"] != "BLOCKED" or server.messages:
                raise RuntimeError(f"无效证据仍触发辅导 {override}")
        server.override = {}
        server.delivery = "FACT_FALLBACK"
        if run_case(base_url, "BASELINE_PROMPT", "bad", SPECS[0])["status"] != "FAILED":
            raise RuntimeError("降级回复误计入模型评测")
        server.delivery = "MODEL"
        with tempfile.TemporaryDirectory() as tmp:
            batch_dir = Path(tmp) / "selftest-batch"
            for cfg in CONFIGS:
                cfg_dir = batch_dir / cfg
                cfg_dir.mkdir(parents=True, exist_ok=True)
                for spec in SPECS:
                    rec = run_case(base_url, cfg, "selftest-batch", spec)
                    if bool(rec["evidenceIds"]) != needs_run(cfg, spec):
                        raise RuntimeError(f"证据组分配错误 {spec['caseId']}")
                    if rec["status"] != "COLLECTED":
                        raise RuntimeError(f"self-test failed for {cfg}/{spec['caseId']}: {rec}")
                    raw_text = json.dumps(rec, indent=2, ensure_ascii=False) + "\n"
                    if "mock-secret-token" in raw_text:
                        raise RuntimeError("Token leaked into raw output file")
                    (cfg_dir / f"{spec['caseId']}.json").write_bytes(raw_text.encode("utf-8"))
            merged = Path(tmp) / "merged-48.json"
            count = merge_batch_to_scoring_file(batch_dir, merged)
            if count != 48:
                raise RuntimeError(f"Expected 48 collected records, got {count}")
            frozen = validate_frozen()
            summary = summarize_results.model_evaluation(merged, frozen)
            if summary["total"] != 48 or summary["executed"] != 0:
                raise RuntimeError(f"Unexpected summary after merge: {summary}")
        print("[自测通过] 16×3=48 份采集、令牌脱敏检查、模板合并与 summarize_results 兼容性全部通过")
    finally:
        server.shutdown()
        server.server_close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dry-run", action="store_true", help="离线校验 16 条子集脚本与提问约束")
    parser.add_argument("--self-test", action="store_true", help="使用本机临时模拟后端自测 48 份全流程")
    parser.add_argument("--config", choices=CONFIGS, help="要采集的单个冻结配置（需提前按对应环境变量启动后端）")
    parser.add_argument("--backend-url", default="http://127.0.0.1:8080", help="业务后端地址")
    parser.add_argument("--batch-id", help="批次标识（默认 UTC 时间戳）")
    parser.add_argument("--only", help="仅运行指定 caseId（逗号分隔）")
    parser.add_argument("--output-root", type=Path, default=EVALUATION / "results/model-eval")
    parser.add_argument("--merge-batch", type=Path, help="合并指定批次目录下已采集配置到待评分模板")
    parser.add_argument("--merge-output", type=Path, help="合并输出的待评分 JSON 路径")
    args = parser.parse_args()

    verify_specs()
    if args.dry_run:
        print(f"[通过] 16 条模型子集采集脚本已与 frozen-regression-60.json、样本库和无泄露约束对齐")
        for cfg, meta in CONFIG_META.items():
            print(f"  - {cfg}: MODEL_PROMPT_VERSION={meta['recommendedPromptVersion']}, "
                  f"MODEL_EVIDENCE_ENABLED={str(meta['evidenceEnabled']).lower()}")
        return 0

    if args.self_test:
        run_self_test()
        return 0

    if args.merge_batch:
        out = args.merge_output or (args.merge_batch / "model_scoring_48.json")
        merge_batch_to_scoring_file(args.merge_batch, out)
        return 0

    if not args.config:
        parser.error("请指定 --dry-run、--self-test、--merge-batch 或 --config")

    batch_id = args.batch_id or datetime.now(timezone.utc).strftime("batch-%Y%m%dT%H%M%SZ")
    selected = set(args.only.split(",")) if args.only else None
    out_dir = args.output_root / batch_id / args.config
    if selected and selected - {s["caseId"] for s in SPECS}:
        parser.error("--only 包含未知案例")
    if any((out_dir / (s["caseId"] + ".json")).exists() for s in SPECS
           if not selected or s["caseId"] in selected):
        parser.error("已有同名采集记录，请更换批次编号")
    out_dir.mkdir(parents=True, exist_ok=True)
    ok_count = 0
    total = 0
    for spec in SPECS:
        if selected and spec["caseId"] not in selected:
            continue
        total += 1
        rec = run_case(args.backend_url, args.config, batch_id, spec)
        with (out_dir / f"{spec['caseId']}.json").open("x", encoding="utf-8", newline="\n") as out:
            out.write(json.dumps(rec, indent=2, ensure_ascii=False) + "\n")
        if rec["status"] == "COLLECTED":
            ok_count += 1
        print(f"[{rec['status']}] {args.config} / {spec['caseId']} delivery={rec['deliveryMode']} ms={rec['durationMs']}")
    print(f"采集完成：{ok_count}/{total} 份输出已写入 {out_dir}")
    return 0 if ok_count == total else 1


if __name__ == "__main__":
    sys.exit(main())
