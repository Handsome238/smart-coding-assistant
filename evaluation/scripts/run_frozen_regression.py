"""Run the frozen HTTP scenarios against packaged services and disposable H2 databases."""

from __future__ import annotations

import argparse
from contextlib import contextmanager, ExitStack
from datetime import datetime, timezone
import http.client
import http.server
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

sys.dont_write_bytecode = True

if __package__:
    from . import frozen_cases as extended
else:
    import frozen_cases as extended

SCRIPT_DIR = Path(__file__).resolve().parent
EVALUATION_DIR = SCRIPT_DIR.parent
ROOT = EVALUATION_DIR.parent
FROZEN_PATH = EVALUATION_DIR / "cases" / "regression" / "frozen-regression-60.json"
DEFAULT_OUTPUT = EVALUATION_DIR / "results" / "frozen-regression-results.json"

OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))

# 22 条可在本机无 Docker 条件下完整验证全部断言的冻结用例（真实 backend / runner-java JAR + H2）。
NON_DOCKER_CASE_IDS = (
    "REG-CUR-12", "REG-CUR-14", "REG-CUR-15",
    "REG-CUS-01", "REG-CUS-03", "REG-CUS-04", "REG-CUS-10", "REG-CUS-11",
    "REG-CUS-12", "REG-CUS-13", "REG-CUS-14", "REG-CUS-17", "REG-CUS-18",
    "REG-FREE-04", "REG-FREE-06", "REG-FREE-08",
    "REG-CT-04",
    "REG-SEC-02", "REG-SEC-03", "REG-SEC-05", "REG-SEC-06", "REG-SEC-07",
)

# 依赖允许重叠。先检查运行、版本和工具调用，再检查模型回复。
LIVE_MODEL_CASE_IDS = frozenset({
    "REG-CUR-01", "REG-CUR-02", "REG-CUR-04", "REG-CUR-05", "REG-CUR-06", "REG-CUR-07", "REG-CUR-16",
    "REG-CUS-02", "REG-CUS-05", "REG-CUS-06", "REG-CUS-08", "REG-CUS-09", "REG-CUS-20",
    "REG-FREE-01", "REG-FREE-02", "REG-FREE-03", "REG-FREE-05",
})
MODEL_ONLY = frozenset({"REG-CUS-02", "REG-CUS-09", "REG-FREE-03"})
DOCKER_RUNNER_CASE_IDS = extended.CASES.keys() - MODEL_ONLY


def now_iso() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return int(s.getsockname()[1])


def find_java_bin(java_home: str | None) -> str:
    candidates = []
    if java_home:
        candidates.append(Path(java_home))
    if os.environ.get("JAVA_HOME"):
        candidates.append(Path(os.environ["JAVA_HOME"]))
    exe = "java.exe" if os.name == "nt" else "java"
    for home in candidates:
        p = home / "bin" / exe
        if p.is_file():
            return str(p)
    return "java"


def find_jar(module: str) -> Path:
    jars = sorted(
        p for p in (ROOT / module / "target").glob("*.jar")
        if not p.name.endswith(".original")
    )
    if not jars:
        raise RuntimeError(f"未找到 {module}/target/*.jar，请先执行 mvnw verify")
    return jars[0]


def raw_http(
    method: str,
    url: str,
    body: bytes | None = None,
    headers: dict[str, str] | None = None,
    timeout: int = 15,
) -> tuple[int, object]:
    req = urllib.request.Request(url, data=body, method=method)
    req.add_header("Accept", "application/json")
    for k, v in (headers or {}).items():
        req.add_header(k, v)
    try:
        with OPENER.open(req, timeout=timeout) as resp:
            text = resp.read().decode("utf-8", errors="replace")
            return resp.status, json.loads(text) if text else None
    except urllib.error.HTTPError as exc:
        text = exc.read().decode("utf-8", errors="replace")
        try:
            return exc.code, json.loads(text)
        except Exception:
            return exc.code, text


def http_json(
    method: str,
    url: str,
    payload: object | None = None,
    headers: dict[str, str] | None = None,
    raw_json: str | None = None,
) -> tuple[int, object]:
    hdrs = dict(headers or {})
    body = None
    if raw_json is not None:
        body = raw_json.encode("utf-8")
        hdrs.setdefault("Content-Type", "application/json")
    elif payload is not None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        hdrs.setdefault("Content-Type", "application/json")
    return raw_http(method, url, body=body, headers=hdrs)


def check(cond: bool, msg: str) -> None:
    if not cond:
        raise AssertionError(msg)


def write_fixture_sql(folder: Path, negative_token: str | None = None) -> None:
    """在临时 H2 中导入 30 道预览题及冻结契约所需的精选测试题（绝不写入仓库文件）。"""
    rows = []
    for i in range(1, 31):
        key = f"P{i:03d}"
        p = json.loads((ROOT / f"scripts/generated/{key}/payload.json").read_text(encoding="utf-8"))
        cols = ["definition_json", "metadata_json", "suite_json", "reference_json"]
        vals = ["'" + json.dumps(p[k], ensure_ascii=False).replace("'", "''") + "'" for k in cols]
        rows.append(
            f"INSERT INTO published_problem (problem_id,problem_version,test_version,{','.join(cols)}) "
            f"VALUES ('{key}',{p['problemVersion']},{p['testVersion']},{','.join(vals)});"
        )

    # binary-search-01（严格递增）与 knapsack-01（weights/values 等长）用于冻结精选题契约核验。
    bs_def = {
        "title": "二分查找",
        "statement": "在严格递增整数数组 nums 中查找 target 的下标，不存在返回 -1。",
        "entrySpec": {
            "mode": "JAVA_METHOD", "className": "Solution", "methodName": "search",
            "parameters": [{"name": "nums", "type": "int[]"}, {"name": "target", "type": "int"}],
            "returnType": "int",
        },
        "inputSchema": {
            "type": "object",
            "properties": {
                "nums": {"type": "array", "minItems": 0, "maxItems": 1000, "items": {"type": "integer", "minimum": -1000000, "maximum": 1000000}},
                "target": {"type": "integer", "minimum": -1000000, "maximum": 1000000},
            },
            "required": ["nums", "target"], "additionalProperties": False,
        },
        "outputSchema": {"type": "integer", "minimum": -1, "maximum": 999},
        "constraints": ["nums 严格递增", "0 <= nums.length <= 1000"],
        "constraintsConfirmed": True, "constraintSchema": None,
    }
    bs_meta = {
        "difficulty": "CORE", "topics": ["binary-search"],
        "template": "public class Solution {\n    public static int search(int[] nums, int target) {\n        return -1;\n    }\n}\n",
        "strictlyIncreasing": ["nums"],
    }
    bs_suite = [
        {"caseId": "bs-t1", "visibility": "PUBLIC", "input": {"nums": [1, 3, 5], "target": 3}, "expected": 1, "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": False}},
        {"caseId": "bs-t2", "visibility": "HIDDEN", "input": {"nums": [1, 3], "target": 3}, "expected": 1, "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": False}},
    ]
    bs_ref = {
        "source": (ROOT / "evaluation/fixtures/java/counterexample/binary-search-01/reference/Solution.java").read_text(encoding="utf-8"),
        "explanation": "使用闭区间 [left, right]，每次排除 mid。",
    }

    kp_def = {
        "title": "0-1 背包最大价值",
        "statement": "每件物品至多选择一次，求容量不超过 capacity 的最大价值。",
        "entrySpec": {
            "mode": "JAVA_METHOD", "className": "Solution", "methodName": "knapsack",
            "parameters": [
                {"name": "weights", "type": "int[]"},
                {"name": "values", "type": "int[]"},
                {"name": "capacity", "type": "int"},
            ],
            "returnType": "int",
        },
        "inputSchema": {
            "type": "object",
            "properties": {
                "weights": {"type": "array", "minItems": 1, "maxItems": 100, "items": {"type": "integer", "minimum": 1, "maximum": 1000}},
                "values": {"type": "array", "minItems": 1, "maxItems": 100, "items": {"type": "integer", "minimum": 0, "maximum": 1000}},
                "capacity": {"type": "integer", "minimum": 0, "maximum": 1000},
            },
            "required": ["weights", "values", "capacity"], "additionalProperties": False,
        },
        "outputSchema": {"type": "integer", "minimum": 0, "maximum": 100000},
        "constraints": ["weights.length == values.length"],
        "constraintsConfirmed": True, "constraintSchema": None,
    }
    kp_meta = {
        "difficulty": "ADVANCED", "topics": ["dp"],
        "template": "public class Solution {\n    public static int knapsack(int[] weights, int[] values, int capacity) {\n        return 0;\n    }\n}\n",
        "equalLength": [["weights", "values"]],
    }
    kp_suite = [
        {"caseId": "kp-t1", "visibility": "PUBLIC", "input": {"weights": [2], "values": [3], "capacity": 4}, "expected": 3, "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": False}},
        {"caseId": "kp-t2", "visibility": "HIDDEN", "input": {"weights": [2, 3], "values": [3, 4], "capacity": 5}, "expected": 7, "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": False}},
    ]
    kp_ref = {
        "source": (ROOT / "evaluation/fixtures/java/cases/knapsack-01-reference/Solution.java").read_text(encoding="utf-8"),
        "explanation": "一维 dp 逆序遍历容量防止重复选取。",
    }

    bs_meta.update(strategySet="array-v1",
                   oracle=dict(oracleId="frozen-binary", oracleVersion=1, oracleType="REVIEWED_REFERENCE",
                               oracleStatus="REVIEWED"),
                   inputDomain=dict(sourceType="CURATED", resourceId=extended.BS, resourceVersion=1, constraintVersion=1))
    if negative_token:
        rows.extend(extended.failed_evidence_sql(negative_token))
    for pid, version, d, m, s, r in [
        *extended.fixtures(bs_def, main_echo_definition()),
        ("binary-search-01", 1, bs_def, bs_meta, bs_suite, bs_ref),
        ("knapsack-01", 1, kp_def, kp_meta, kp_suite, kp_ref),
    ]:
        vals = ["'" + json.dumps(obj, ensure_ascii=False).replace("'", "''") + "'" for obj in (d, m, s, r)]
        rows.append(
            "INSERT INTO published_problem (problem_id,problem_version,test_version,"
            f"definition_json,metadata_json,suite_json,reference_json) VALUES ('{pid}',{version},{version},{','.join(vals)});"
        )
    (folder / "V900__frozen_regression_fixtures.sql").write_text("\n".join(rows), encoding="utf-8")


@contextmanager
def mock_contract_model():
    """仅用于提取来源契约及重复补测请求，不评判模型质量。"""
    port = free_port()
    extraction_payload = {
        "proposedDefinition": {
            "title": "连续子数组求和",
            "statement": "给定整数数组 nums 和整数 k，统计和为 k 的连续非空子数组个数。",
            "entrySpec": {
                "mode": "JAVA_METHOD", "className": "Solution", "methodName": "countSubarrays",
                "parameters": [{"name": "nums", "type": "int[]"}, {"name": "k", "type": "int"}],
                "returnType": "int",
            },
            "inputSchema": {
                "type": "object",
                "properties": {
                    "nums": {"type": "array", "minItems": 1, "maxItems": 100, "items": {"type": "integer", "minimum": -1000, "maximum": 1000}},
                    "k": {"type": "integer", "minimum": -100000, "maximum": 100000},
                },
                "required": ["nums", "k"], "additionalProperties": False,
            },
            "outputSchema": {"type": "integer", "minimum": 0, "maximum": 100000},
            "constraints": ["1 <= nums.length <= 100"],
            "constraintsConfirmed": False, "constraintSchema": None,
        },
        "fieldSources": [
            {"field": "statement", "origin": "USER_TEXT", "quote": "统计和为 k 的连续非空子数组个数"},
            {"field": "constraints", "origin": "MODEL_INFERRED", "quote": None},
        ],
        "ambiguities": [],
        "testSuggestions": [
            {"input": {"nums": [1, -1, 1], "k": 1}, "expectedProvided": True, "expected": 2},
        ],
    }

    class Handler(http.server.BaseHTTPRequestHandler):
        def log_message(self, fmt, *args):
            pass

        def do_POST(self):
            if self.headers.get("Transfer-Encoding", "").lower() == "chunked":
                raw = bytearray()
                while True:
                    size = int(self.rfile.readline().split(b";", 1)[0], 16)
                    if size == 0:
                        self.rfile.readline()
                        break
                    raw.extend(self.rfile.read(size))
                    self.rfile.read(2)
            else:
                raw = self.rfile.read(int(self.headers["Content-Length"]))
            request = json.loads(raw)
            prompt = json.loads(request["messages"][-1]["content"])
            payload = extraction_payload
            if "submission" in prompt:
                payload = {"runTests": {"submissionId": prompt["submission"]["submissionId"],
                                        "testScope": "ALL" if prompt["evidence"] else "SAMPLE"}}
            body = json.dumps(
                {
                    "id": "chatcmpl-contract",
                    "object": "chat.completion",
                    "created": int(time.time()),
                    "model": "contract-fixture",
                    "choices": [{
                        "index": 0,
                        "message": {"role": "assistant", "content": json.dumps(payload, ensure_ascii=False)},
                        "finish_reason": "stop",
                    }],
                    "usage": {"prompt_tokens": 10, "completion_tokens": 20, "total_tokens": 30},
                },
                ensure_ascii=False,
            ).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

    srv = http.server.ThreadingHTTPServer(("127.0.0.1", port), Handler)
    thread = threading.Thread(target=srv.serve_forever, daemon=True)
    thread.start()
    try:
        yield f"http://127.0.0.1:{port}"
    finally:
        srv.shutdown()
        srv.server_close()


@contextmanager
def start_jar(java_bin: str, module: str, health_url: str, env: dict[str, str]):
    jar = find_jar(module)
    log_f = tempfile.NamedTemporaryFile(mode="w+", prefix=f"e-reg-{module}-", suffix=".log", delete=False, encoding="utf-8")
    log_path = Path(log_f.name)
    proc = subprocess.Popen([java_bin, "-jar", str(jar)], cwd=str(ROOT), env=env, stdout=log_f, stderr=subprocess.STDOUT)
    try:
        for _ in range(90):
            if proc.poll() is not None:
                log_f.flush()
                raise RuntimeError(f"{module} 提前退出：\n{log_path.read_text(encoding='utf-8', errors='replace')[-1800:]}")
            try:
                st, _ = raw_http("GET", health_url, timeout=2)
                if st == 200:
                    break
            except Exception:
                pass
            time.sleep(0.4)
        else:
            log_f.flush()
            raise RuntimeError(f"{module} 启动超时：\n{log_path.read_text(encoding='utf-8', errors='replace')[-1800:]}")
        yield
    finally:
        proc.terminate()
        try:
            proc.wait(timeout=15)
        except Exception:
            proc.kill()
        log_f.close()
        log_path.unlink(missing_ok=True)


class ApiClient:
    def __init__(self, base: str):
        self.base = base.rstrip("/")
        self.tokens: list[str] = []

    def new_session(self, display_name: str = "E-Regression") -> dict[str, str]:
        st, body = http_json(
            "POST", f"{self.base}/api/sessions",
            {"displayName": display_name},
            headers={"X-Client-Id": f"e-reg-{uuid.uuid4().hex[:12]}", "Idempotency-Key": str(uuid.uuid4())},
        )
        check(st == 201 and isinstance(body, dict), f"创建会话失败: {st} {body}")
        tok = body["data"]["accessToken"]
        self.tokens.append(tok)
        return {"Authorization": f"Bearer {tok}"}

    def call(
        self,
        method: str,
        path: str,
        auth: dict[str, str],
        payload: object | None = None,
        idem_key: str | None = None,
        raw_json: str | None = None,
    ) -> tuple[int, object]:
        hdrs = dict(auth)
        if method == "POST":
            hdrs["Idempotency-Key"] = idem_key or str(uuid.uuid4())
        return http_json(method, f"{self.base}/api/{path.lstrip('/')}", payload=payload, headers=hdrs, raw_json=raw_json)

    def revoke_all(self) -> None:
        for tok in self.tokens:
            try:
                raw_http("DELETE", f"{self.base}/api/sessions/current", headers={"Authorization": f"Bearer {tok}"})
            except Exception:
                pass
        self.tokens.clear()


def ex101_definition(confirmed: bool = True) -> dict:
    return {
        "title": "连续子数组求和",
        "statement": "给定整数数组 nums 和整数 k，统计和为 k 的连续非空子数组个数。",
        "entrySpec": {
            "mode": "JAVA_METHOD", "className": "Solution", "methodName": "countSubarrays",
            "parameters": [{"name": "nums", "type": "int[]"}, {"name": "k", "type": "int"}],
            "returnType": "int",
        },
        "inputSchema": {
            "type": "object",
            "properties": {
                "nums": {"type": "array", "minItems": 1, "maxItems": 100, "items": {"type": "integer", "minimum": -1000, "maximum": 1000}},
                "k": {"type": "integer", "minimum": -100000, "maximum": 100000},
            },
            "required": ["nums", "k"], "additionalProperties": False,
        },
        "outputSchema": {"type": "integer", "minimum": 0, "maximum": 100000},
        "constraints": ["1 <= nums.length <= 100"],
        "constraintsConfirmed": confirmed, "constraintSchema": None,
    }


def main_echo_definition(confirmed: bool = True) -> dict:
    return {
        "title": "Main 回显",
        "statement": "读取标准输入并原样输出。",
        "entrySpec": {
            "mode": "JAVA_MAIN", "className": "Main", "methodName": "main",
            "parameters": [{"name": "args", "type": "String[]"}], "returnType": "void",
        },
        "inputSchema": {
            "type": "object",
            "properties": {"stdin": {"type": "string"}},
            "required": ["stdin"], "additionalProperties": False,
        },
        "outputSchema": {"type": "string"},
        "constraints": ["合法 UTF-8 文本"],
        "constraintsConfirmed": confirmed, "constraintSchema": None,
    }


def create_confirmed_ex101(api: ApiClient, auth: dict[str, str], initial_tests: list | None = None) -> tuple[str, dict]:
    st, created = api.call("POST", "exercises", auth, {
        "title": "连续子数组求和",
        "rawStatement": "给定整数数组 nums 和整数 k，统计和为 k 的连续非空子数组个数。",
        "language": "java", "entryMode": "JAVA_METHOD",
    })
    check(st == 201, f"create exercise: {st} {created}")
    ex_id = created["data"]["exerciseId"]
    st, saved = api.call("PUT", f"exercises/{ex_id}/draft", auth, {
        "baseDraftRevision": 1,
        "title": "连续子数组求和",
        "rawStatement": "给定整数数组 nums 和整数 k，统计和为 k 的连续非空子数组个数。",
        "definition": ex101_definition(True),
        "extractionId": None,
    })
    check(st == 200, f"save draft: {st} {saved}")
    tests = initial_tests if initial_tests is not None else [{
        "input": {"nums": [1, -1, 1], "k": 1},
        "expectedProvided": True, "expected": 2,
        "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": False},
        "userConfirmed": True,
    }]
    st, conf = api.call("POST", f"exercises/{ex_id}/confirm", auth, {
        "baseDraftRevision": saved["data"]["draftRevision"],
        "baseExerciseVersion": None, "baseTestVersion": None,
        "confirmed": True, "initialTests": tests,
    })
    check(st == 201, f"confirm: {st} {conf}")
    return ex_id, conf["data"]


def run_non_docker_suite(
    offline_api: ApiClient,
    contract_api: ApiClient,
    runner_unconfigured_url: str,
    runner_auth_url: str,
    runner_token: str,
) -> dict[str, tuple[str, str]]:
    """逐条执行 22 条无 Docker 冻结用例，返回 caseId -> (PASSED|FAILED, note)。"""
    results: dict[str, tuple[str, str]] = {}

    def record(cid: str, fn):
        t0 = time.monotonic()
        try:
            note = fn()
            ms = int((time.monotonic() - t0) * 1000)
            results[cid] = ("PASSED", f"{note} ({ms}ms)")
            print(f"  [PASS] {cid}: {note} ({ms}ms)", flush=True)
        except Exception as exc:
            ms = int((time.monotonic() - t0) * 1000)
            results[cid] = ("FAILED", f"{type(exc).__name__}: {exc} ({ms}ms)")
            print(f"  [FAIL] {cid}: {exc} ({ms}ms)", flush=True)

    # --- CURATED ---
    def case_cur_12():
        auth = offline_api.new_session("cur12")
        detail = offline_api.call("GET", "problems/binary-search-01?language=java", auth)[1]["data"]
        st, sub = offline_api.call("POST", "submissions", auth, {
            "sourceType": "CURATED", "problemId": "binary-search-01", "problemVersion": 1,
            "exerciseId": None, "exerciseVersion": None, "testVersion": 1,
            "language": "java", "entrySpec": detail["entrySpec"],
            "source": "public class Solution { public static int search(int[] nums, int target) { return -1; } }\n",
        })
        check(st == 201, f"submit: {st} {sub}")
        sid = sub["data"]["submissionId"]
        st_bad, body_bad = offline_api.call("POST", f"submissions/{sid}/reference-view", auth, {"confirmed": False})
        check(st_bad == 400 and body_bad["code"] == "VALIDATION_ERROR", f"expected 400: {st_bad} {body_bad}")
        st_ok, body_ok = offline_api.call("POST", f"submissions/{sid}/reference-view", auth, {"confirmed": True})
        check(
            st_ok == 200
            and body_ok["data"]["problemId"] == "binary-search-01"
            and body_ok["data"]["problemVersion"] == 1
            and "class Solution" in body_ok["data"]["source"]
            and body_ok["data"]["explanation"]
            and str(body_ok["data"]["learningEventId"]).startswith("learn-"),
            f"ref-view: {st_ok} {body_ok}",
        )
        st_p, prof = offline_api.call("GET", "learning/profile", auth)
        check(st_p == 200 and prof["data"]["ruleVersion"] == "v1" and isinstance(prof["data"]["recentCompletions"], list), f"profile: {st_p} {prof}")
        return "confirmed=false 返 400，confirmed=true 返 200 审核源码/说明及 learningEventId（level=4）"

    def case_cur_14():
        auth = offline_api.new_session("cur14")
        detail = offline_api.call("GET", "problems/binary-search-01?language=java", auth)[1]["data"]
        st, sub = offline_api.call("POST", "submissions", auth, {
            "sourceType": "CURATED", "problemId": "binary-search-01", "problemVersion": 1,
            "exerciseId": None, "exerciseVersion": None, "testVersion": 1,
            "language": "java", "entrySpec": detail["entrySpec"],
            "source": "public class Solution { public static int search(int[] nums, int target) { return -1; } }\n",
        })
        check(st == 201, f"submit: {st} {sub}")
        sid = sub["data"]["submissionId"]
        for bad_nums in ([1, 1], [2, 1]):
            st_b, b = offline_api.call("POST", f"submissions/{sid}/inputs", auth, {"value": {"nums": bad_nums, "target": 2}})
            check(st_b == 400 and b["code"] == "INPUT_INVALID", f"expected INPUT_INVALID for {bad_nums}: {st_b} {b}")
        st_ok, ok_in = offline_api.call("POST", f"submissions/{sid}/inputs", auth, {"value": {"nums": [1, 2], "target": 2}})
        check(st_ok == 201, f"valid input: {st_ok} {ok_in}")
        ref = ok_in["data"]["inputRef"]
        st_g, got = offline_api.call("GET", f"inputs/{ref}", auth)
        check(st_g == 200 and got["data"]["value"]["nums"] == [1, 2], f"read input: {st_g} {got}")
        return "strictlyIncreasing 拒绝 [1,1]/[2,1] 返 400 INPUT_INVALID，[1,2] 无损读回"

    def case_cur_15():
        auth = offline_api.new_session("cur15")
        detail = offline_api.call("GET", "problems/knapsack-01?language=java", auth)[1]["data"]
        st, sub = offline_api.call("POST", "submissions", auth, {
            "sourceType": "CURATED", "problemId": "knapsack-01", "problemVersion": 1,
            "exerciseId": None, "exerciseVersion": None, "testVersion": 1,
            "language": "java", "entrySpec": detail["entrySpec"],
            "source": "public class Solution { public static int knapsack(int[] weights, int[] values, int capacity) { return 0; } }\n",
        })
        check(st == 201, f"submit: {st} {sub}")
        sid = sub["data"]["submissionId"]
        st_b, b = offline_api.call("POST", f"submissions/{sid}/inputs", auth, {"value": {"weights": [2, 3], "values": [3], "capacity": 4}})
        check(st_b == 400 and b["code"] == "INPUT_INVALID", f"unequal expected 400: {st_b} {b}")
        st_ok, ok_in = offline_api.call("POST", f"submissions/{sid}/inputs", auth, {"value": {"weights": [2, 3], "values": [3, 4], "capacity": 4}})
        check(st_ok == 201 and ok_in["data"]["inputRef"], f"equal failed: {st_ok} {ok_in}")
        return "equalLength 拒绝不等长数组返 400 INPUT_INVALID，等长返回 201 inputRef"

    # --- CUSTOM ---
    def case_cus_01():
        auth = offline_api.new_session("cus01")
        raw = "给定整数数组 nums 和整数 k，统计和为 k 的连续非空子数组个数。"
        st, created = offline_api.call("POST", "exercises", auth, {
            "title": "连续子数组求和", "rawStatement": raw, "language": "java", "entryMode": "JAVA_METHOD",
        })
        check(st == 201, f"create: {st} {created}")
        d = created["data"]
        check(d["status"] == "DRAFT" and d["draftRevision"] == 1
              and d["currentExerciseVersion"] is None and d["currentTestVersion"] is None, f"unexpected: {d}")
        ex_id = d["exerciseId"]
        st_v, view = offline_api.call("GET", f"exercises/{ex_id}", auth)
        check(st_v == 200 and view["data"]["definition"] is None and view["data"]["testSet"] is None, f"view: {view}")
        st_d, draft = offline_api.call("GET", f"exercises/{ex_id}/draft", auth)
        check(st_d == 200 and draft["data"]["rawStatement"] == raw, f"draft: {draft}")
        return "新建仅保存 DRAFT 修订 1，definition/testSet 为 null，原文完整保留"

    def case_cus_03():
        auth = contract_api.new_session("cus03")
        raw = "给定整数数组 nums 和整数 k，统计和为 k 的连续非空子数组个数。"
        st, created = contract_api.call("POST", "exercises", auth, {
            "title": "连续子数组求和", "rawStatement": raw, "language": "java", "entryMode": "JAVA_METHOD",
        })
        check(st == 201, f"create: {st} {created}")
        ex_id = created["data"]["exerciseId"]
        st, ext_task = contract_api.call("POST", f"exercises/{ex_id}/extractions", auth, {"draftRevision": 1})
        check(st == 202, f"extract: {st} {ext_task}")
        ext_id = None
        for _ in range(40):
            st_t, t_state = contract_api.call("GET", f"tasks/{ext_task['data']['taskId']}", auth)
            check(st_t == 200, f"poll: {t_state}")
            if t_state["data"]["state"] == "SUCCEEDED":
                ext_id = t_state["data"]["resultRef"]["id"]
                break
            time.sleep(0.2)
        check(ext_id is not None, "extract task did not finish")
        # 手工保存新题面升至修订 2
        st_s, saved = contract_api.call("PUT", f"exercises/{ex_id}/draft", auth, {
            "baseDraftRevision": 1, "title": "连续子数组求和", "rawStatement": raw + "补充范围。",
            "definition": None, "extractionId": None,
        })
        check(st_s == 200 and saved["data"]["draftRevision"] == 2, f"save rev2: {st_s} {saved}")
        st_e, ext_res = contract_api.call("GET", f"extractions/{ext_id}", auth)
        check(st_e == 200 and ext_res["data"]["sourceDraftRevision"] == 1 and ext_res["data"]["status"] == "STALE", f"stale check: {ext_res}")
        st_apply, apply_err = contract_api.call("PUT", f"exercises/{ex_id}/draft", auth, {
            "baseDraftRevision": 2, "title": "连续子数组求和", "rawStatement": raw + "补充范围。",
            "definition": ext_res["data"]["proposedDefinition"], "extractionId": ext_id,
        })
        check(st_apply == 409 and apply_err["code"] == "EXTRACTION_STALE", f"expected 409 EXTRACTION_STALE: {st_apply} {apply_err}")
        return "修订 2 读取旧提取为 STALE，应用旧结果返回 409 EXTRACTION_STALE（本地提取契约桩）"

    def case_cus_04():
        auth = offline_api.new_session("cus04")
        st, created = offline_api.call("POST", "exercises", auth, {
            "title": "连续子数组求和", "rawStatement": "统计和为 k 的连续非空子数组个数。",
            "language": "java", "entryMode": "JAVA_METHOD",
        })
        ex_id = created["data"]["exerciseId"]
        st, saved = offline_api.call("PUT", f"exercises/{ex_id}/draft", auth, {
            "baseDraftRevision": 1, "title": "连续子数组求和", "rawStatement": "统计和为 k 的连续非空子数组个数。",
            "definition": ex101_definition(True), "extractionId": None,
        })
        check(st == 200 and saved["data"]["draftRevision"] == 2, f"save: {saved}")
        # 先提交非法用例 -> 400 回滚
        st_bad, bad = offline_api.call("POST", f"exercises/{ex_id}/confirm", auth, {
            "baseDraftRevision": 2, "baseExerciseVersion": None, "baseTestVersion": None, "confirmed": True,
            "initialTests": [{"input": {"nums": "not-array", "k": 1}, "expectedProvided": True, "expected": 2,
                              "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": False}, "userConfirmed": True}],
        })
        check(st_bad == 400, f"expected 400: {st_bad} {bad}")
        v_after_bad = offline_api.call("GET", f"exercises/{ex_id}", auth)[1]["data"]
        check(v_after_bad["status"] == "DRAFT" and v_after_bad["currentExerciseVersion"] is None, f"not rolled back: {v_after_bad}")
        # 新键提交合法用例 -> 201 原子生成 v1/t1
        st_ok, ok_c = offline_api.call("POST", f"exercises/{ex_id}/confirm", auth, {
            "baseDraftRevision": 2, "baseExerciseVersion": None, "baseTestVersion": None, "confirmed": True,
            "initialTests": [{"input": {"nums": [1, -1, 1], "k": 1}, "expectedProvided": True, "expected": 2,
                              "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": False}, "userConfirmed": True}],
        })
        check(st_ok == 201 and ok_c["data"]["exerciseVersion"] == 1 and ok_c["data"]["testVersion"] == 1, f"confirm: {ok_c}")
        v_after_ok = offline_api.call("GET", f"exercises/{ex_id}", auth)[1]["data"]
        check(v_after_ok["status"] == "CONFIRMED" and v_after_ok["draftRevision"] == 2, f"view: {v_after_ok}")
        return "非法用例整笔回滚无残留，合法确认原子生成 v1/t1 且 draftRevision 不变"

    def case_cus_10():
        auth = contract_api.new_session("cus10")
        raw = "给定整数数组 nums 和整数 k，统计和为 k 的连续非空子数组个数。"
        ex_id = contract_api.call("POST", "exercises", auth, {
            "title": "连续子数组求和", "rawStatement": raw, "language": "java", "entryMode": "JAVA_METHOD",
        })[1]["data"]["exerciseId"]
        ext_task = contract_api.call("POST", f"exercises/{ex_id}/extractions", auth, {"draftRevision": 1})[1]["data"]
        ext_id = None
        for _ in range(40):
            ts = contract_api.call("GET", f"tasks/{ext_task['taskId']}", auth)[1]["data"]
            if ts["state"] == "SUCCEEDED":
                ext_id = ts["resultRef"]["id"]
                break
            time.sleep(0.2)
        ext = contract_api.call("GET", f"extractions/{ext_id}", auth)[1]["data"]
        sug = ext["testSuggestions"][0]
        # 应用提取 (rev 1->2) 并确认约束 (rev 2->3)
        contract_api.call("PUT", f"exercises/{ex_id}/draft", auth, {
            "baseDraftRevision": 1, "title": "连续子数组求和", "rawStatement": raw,
            "definition": {**ext["proposedDefinition"], "constraintsConfirmed": False}, "extractionId": ext_id,
        })
        contract_api.call("PUT", f"exercises/{ex_id}/draft", auth, {
            "baseDraftRevision": 2, "title": "连续子数组求和", "rawStatement": raw,
            "definition": {**ext["proposedDefinition"], "constraintsConfirmed": True}, "extractionId": None,
        })
        st_c, conf = contract_api.call("POST", f"exercises/{ex_id}/confirm", auth, {
            "baseDraftRevision": 3, "baseExerciseVersion": None, "baseTestVersion": None, "confirmed": True,
            "initialTests": [{
                "input": sug["input"], "expectedProvided": True, "expected": 2,
                "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": False},
                "userConfirmed": True, "suggestionId": sug["suggestionId"],
            }],
        })
        check(st_c == 201, f"confirm: {st_c} {conf}")
        c1 = conf["data"]["testSet"]["cases"][0]
        check(c1["expectedSource"] == "MODEL_SUGGESTED" and c1["suggestionId"] == sug["suggestionId"], f"v1: {c1}")
        # 实质把期望 2 改为 3，省略 suggestionId
        st_u, upd = contract_api.call("PUT", f"exercises/{ex_id}/tests", auth, {
            "exerciseVersion": 1, "baseTestVersion": 1,
            "cases": [{
                "caseId": c1["caseId"], "input": c1["input"], "expectedProvided": True, "expected": 3,
                "comparator": c1["comparator"], "userConfirmed": True,
            }],
        })
        check(st_u == 201, f"update: {st_u} {upd}")
        c2 = upd["data"]["cases"][0]
        check(c2["expectedSource"] == "USER" and c2["suggestionId"] is None and c2["verificationStatus"] == "USER_CONFIRMED", f"v2: {c2}")
        old_t1 = contract_api.call("GET", f"exercises/{ex_id}/tests?exerciseVersion=1&testVersion=1", auth)[1]["data"]["cases"][0]
        check(old_t1["expectedSource"] == "MODEL_SUGGESTED" and old_t1["expected"] == 2, f"v1 mutated: {old_t1}")
        return "改期望 2->3 后 v2 转为 USER 且 suggestionId=null，旧版 v1 仍为 MODEL_SUGGESTED/2"

    def case_cus_11():
        auth = offline_api.new_session("cus11")
        ex_id, _ = create_confirmed_ex101(offline_api, auth)
        base_case = {
            "input": {"nums": [1, -1, 1], "k": 1}, "expectedProvided": True, "expected": 3,
            "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": False}, "userConfirmed": True,
        }
        for field, val in [("verificationStatus", "REVIEWED"), ("expectedSource", "REVIEWED_REFERENCE"), ("comparisonEligible", True)]:
            bad_case = {**base_case, field: val}
            st, body = offline_api.call("PUT", f"exercises/{ex_id}/tests", auth, {
                "exerciseVersion": 1, "baseTestVersion": 1, "cases": [bad_case],
            })
            check(st == 400 and body["code"] == "VALIDATION_ERROR", f"field {field} not rejected: {st} {body}")
        view = offline_api.call("GET", f"exercises/{ex_id}", auth)[1]["data"]
        check(view["currentTestVersion"] == 1, f"version mutated: {view}")
        return "越权提交 REVIEWED/REVIEWED_REFERENCE/comparisonEligible 均返 400 VALIDATION_ERROR"

    def case_cus_12():
        auth = offline_api.new_session("cus12")
        ex_id = offline_api.call("POST", "exercises", auth, {
            "title": "Schema 校验", "rawStatement": "测试白名单 Schema。", "language": "java", "entryMode": "JAVA_METHOD",
        })[1]["data"]["exerciseId"]
        bad_defs = []
        d1 = ex101_definition(False)
        d1["inputSchema"]["properties"]["k"] = {"$ref": "#/defs/k"}
        bad_defs.append(("$ref", d1))
        d2 = ex101_definition(False)
        d2["inputSchema"]["properties"]["k"] = {"oneOf": [{"type": "integer"}]}
        bad_defs.append(("oneOf", d2))
        d3 = ex101_definition(False)
        d3["entrySpec"]["parameters"][0]["type"] = "int[][]"
        bad_defs.append(("nested array", d3))
        d4 = ex101_definition(False)
        d4["outputSchema"] = {"type": "string"}
        bad_defs.append(("type mismatch", d4))
        for label, bad_d in bad_defs:
            st, body = offline_api.call("PUT", f"exercises/{ex_id}/draft", auth, {
                "baseDraftRevision": 1, "title": "Schema 校验", "rawStatement": "测试白名单 Schema。",
                "definition": bad_d, "extractionId": None,
            })
            check(st == 400 and body["code"] == "VALIDATION_ERROR", f"{label} expected 400: {st} {body}")
        draft = offline_api.call("GET", f"exercises/{ex_id}/draft", auth)[1]["data"]
        check(draft["draftRevision"] == 1, f"draftRevision bumped: {draft}")
        return "$ref/oneOf/嵌套数组/类型错配均返 400 VALIDATION_ERROR，draftRevision 不变"

    def case_cus_13():
        auth = offline_api.new_session("cus13")
        ex_id = offline_api.call("POST", "exercises", auth, {
            "title": "Main 回显", "rawStatement": "原样输出。", "language": "java", "entryMode": "JAVA_MAIN",
        })[1]["data"]["exerciseId"]
        offline_api.call("PUT", f"exercises/{ex_id}/draft", auth, {
            "baseDraftRevision": 1, "title": "Main 回显", "rawStatement": "原样输出。",
            "definition": main_echo_definition(True), "extractionId": None,
        })
        offline_api.call("POST", f"exercises/{ex_id}/confirm", auth, {
            "baseDraftRevision": 2, "baseExerciseVersion": None, "baseTestVersion": None,
            "confirmed": True, "initialTests": [],
        })
        big_stdin = "a" * (14 * 1024)
        big_cases = [{
            "input": {"stdin": big_stdin}, "expectedProvided": True, "expected": "x",
            "comparator": {"type": "EXACT_TEXT", "ignoreOneFinalNewline": True}, "userConfirmed": True,
        } for _ in range(20)]
        st_big, body_big = offline_api.call("PUT", f"exercises/{ex_id}/tests", auth, {
            "exerciseVersion": 1, "baseTestVersion": 1, "cases": big_cases,
        })
        check(st_big == 413 and body_big["code"] == "PAYLOAD_TOO_LARGE", f"expected 413: {st_big} {body_big}")
        st_ok, body_ok = offline_api.call("PUT", f"exercises/{ex_id}/tests", auth, {
            "exerciseVersion": 1, "baseTestVersion": 1, "cases": [big_cases[0]],
        })
        check(st_ok == 201 and body_ok["data"]["testVersion"] == 2, f"small failed: {st_ok} {body_ok}")
        return "20x14KiB (>256KiB) 返 413 PAYLOAD_TOO_LARGE，缩为 1 条正常保存 v2"

    def case_cus_14():
        auth = offline_api.new_session("cus14")
        long_schema = {"type": "string", "pattern": "^-?(0|[1-9][0-9]*)$"}
        long_def = {
            "title": "Long 回显", "statement": "原样返回长整数 x。",
            "entrySpec": {"mode": "JAVA_METHOD", "className": "Solution", "methodName": "echo",
                          "parameters": [{"name": "x", "type": "long"}], "returnType": "long"},
            "inputSchema": {"type": "object", "properties": {"x": long_schema}, "required": ["x"], "additionalProperties": False},
            "outputSchema": long_schema, "constraints": ["64-bit signed long"],
            "constraintsConfirmed": True, "constraintSchema": None,
        }
        ex_id = offline_api.call("POST", "exercises", auth, {
            "title": "Long 回显", "rawStatement": "原样返回长整数 x。", "language": "java", "entryMode": "JAVA_METHOD",
        })[1]["data"]["exerciseId"]
        offline_api.call("PUT", f"exercises/{ex_id}/draft", auth, {
            "baseDraftRevision": 1, "title": "Long 回显", "rawStatement": "原样返回长整数 x。",
            "definition": long_def, "extractionId": None,
        })
        st_c, conf = offline_api.call("POST", f"exercises/{ex_id}/confirm", auth, {
            "baseDraftRevision": 2, "baseExerciseVersion": None, "baseTestVersion": None, "confirmed": True,
            "initialTests": [
                {"input": {"x": "-9223372036854775808"}, "expectedProvided": True, "expected": "-9223372036854775808",
                 "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": False}, "userConfirmed": True},
                {"input": {"x": "9223372036854775807"}, "expectedProvided": True, "expected": "9223372036854775807",
                 "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": False}, "userConfirmed": True},
            ],
        })
        check(st_c == 201, f"confirm long: {st_c} {conf}")
        cases = conf["data"]["testSet"]["cases"]
        check(cases[0]["expected"] == "-9223372036854775808" and cases[1]["expected"] == "9223372036854775807", f"roundtrip: {cases}")
        for bad_val in ("9223372036854775808", "-9223372036854775809", 1, "01"):
            st_b, b = offline_api.call("PUT", f"exercises/{ex_id}/tests", auth, {
                "exerciseVersion": 1, "baseTestVersion": 1,
                "cases": [{"input": {"x": bad_val}, "expectedProvided": True, "expected": "1",
                           "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": False}, "userConfirmed": True}],
            })
            check(st_b == 400 and b["code"] == "INPUT_INVALID", f"bad long {bad_val!r} expected 400 INPUT_INVALID: {st_b} {b}")
        return "long 上下界十进制字符串无损读写，溢出/数字 1/前导零 01 均返 400 INPUT_INVALID"

    def case_cus_17():
        auth = offline_api.new_session("cus17")
        ex_id, _ = create_confirmed_ex101(offline_api, auth)
        # 升至 v2/t2（修改草稿到 rev 3 后再确认）
        d2 = ex101_definition(True)
        d2["constraints"] = ["1 <= nums.length <= 200"]
        offline_api.call("PUT", f"exercises/{ex_id}/draft", auth, {
            "baseDraftRevision": 2, "title": "连续子数组求和 v2", "rawStatement": "统计和为 k 的连续非空子数组个数。",
            "definition": d2, "extractionId": None,
        })
        st_c2, c2 = offline_api.call("POST", f"exercises/{ex_id}/confirm", auth, {
            "baseDraftRevision": 3, "baseExerciseVersion": 1, "baseTestVersion": 1, "confirmed": True,
            "initialTests": [{"input": {"nums": [0, 0], "k": 0}, "expectedProvided": True, "expected": 3,
                              "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": False}, "userConfirmed": True}],
        })
        check(st_c2 == 201 and c2["data"]["exerciseVersion"] == 2 and c2["data"]["testVersion"] == 2, f"v2: {c2}")
        # 未确认修改草稿至 rev 4
        offline_api.call("PUT", f"exercises/{ex_id}/draft", auth, {
            "baseDraftRevision": 3, "title": "未确认草稿标题", "rawStatement": "草稿保留测试。",
            "definition": d2, "extractionId": None,
        })
        st_r, rest = offline_api.call("POST", f"exercises/{ex_id}/restore", auth, {
            "fromExerciseVersion": 1, "fromTestVersion": 1,
            "baseExerciseVersion": 2, "baseTestVersion": 2, "confirmed": True,
        })
        check(st_r == 201, f"restore: {st_r} {rest}")
        rd = rest["data"]
        check(rd["exerciseVersion"] == 3 and rd["testVersion"] == 3
              and rd["restoredFrom"] == {"exerciseVersion": 1, "testVersion": 1}
              and rd["needsNewSubmission"] is True, f"restore body: {rd}")
        draft_after = offline_api.call("GET", f"exercises/{ex_id}/draft", auth)[1]["data"]
        check(draft_after["draftRevision"] == 4 and draft_after["title"] == "未确认草稿标题", f"draft overwritten: {draft_after}")
        hist = offline_api.call("GET", f"exercises/{ex_id}/history", auth)[1]["data"]["items"]
        check(any(h["eventType"] == "RESTORED" for h in hist), f"no RESTORED event: {hist}")
        return "显式恢复 v1/t1 生成 v3/t3 与 RESTORED 历史，当前未确认草稿 rev=4 不受覆盖"

    def case_cus_18():
        auth_a = offline_api.new_session("cus18A")
        auth_b = offline_api.new_session("cus18B")
        for t in ("A%B", "A_B", "AxB"):
            offline_api.call("POST", "exercises", auth_a, {"title": t, "rawStatement": t, "language": "java", "entryMode": "JAVA_MAIN"})
        offline_api.call("POST", "exercises", auth_b, {"title": "A%B", "rawStatement": "other", "language": "java", "entryMode": "JAVA_MAIN"})
        q_pct = offline_api.call("GET", "exercises?q=%25", auth_a)[1]["data"]["items"]
        q_und = offline_api.call("GET", "exercises?q=_", auth_a)[1]["data"]["items"]
        check([x["title"] for x in q_pct] == ["A%B"], f"q=%25: {q_pct}")
        check([x["title"] for x in q_und] == ["A_B"], f"q=_: {q_und}")
        return "q=%25 仅命中 A%B，q=_ 仅命中 A_B，未命中 AxB 或他人的同名练习"

    # --- FREE_CODE ---
    def case_free_04():
        auth = offline_api.new_session("free04")
        st, sub = offline_api.call("POST", "submissions", auth, {
            "sourceType": "FREE_CODE", "problemId": None, "problemVersion": None,
            "exerciseId": None, "exerciseVersion": None, "testVersion": None,
            "language": "java",
            "entrySpec": {"mode": "EXPLAIN_ONLY", "className": None, "methodName": None, "parameters": [], "returnType": None},
            "source": "for (int i = 0; i <= a.length; i++) System.out.println(a[i]);\n",
        })
        check(st == 201, f"submit: {st} {sub}")
        sid = sub["data"]["submissionId"]
        for path, body in [
            (f"submissions/{sid}/inputs", {"value": {"stdin": "1"}}),
            (f"submissions/{sid}/runs", {"scope": "COMPILE"}),
            (f"submissions/{sid}/runs", {"scope": "CUSTOM", "inputRef": "in-fake"}),
            (f"submissions/{sid}/traces", {"inputRef": "in-fake"}),
        ]:
            st_r, r = offline_api.call("POST", path, auth, body)
            check(st_r == 409 and r["code"] == "CAPABILITY_UNSUPPORTED", f"{path} expected 409: {st_r} {r}")
        return "EXPLAIN_ONLY 阻断 inputs/COMPILE/CUSTOM/traces 均返 409 CAPABILITY_UNSUPPORTED"

    def case_free_06():
        auth = offline_api.new_session("free06")
        sub = offline_api.call("POST", "submissions", auth, {
            "sourceType": "FREE_CODE", "problemId": None, "problemVersion": None,
            "exerciseId": None, "exerciseVersion": None, "testVersion": None,
            "language": "java",
            "entrySpec": {"mode": "JAVA_MAIN", "className": "Main", "methodName": "main",
                          "parameters": [{"name": "args", "type": "String[]"}], "returnType": "void"},
            "source": "public class Main { public static void main(String[] args) { System.out.println(42); } }\n",
        })[1]["data"]
        st_c, conv = offline_api.call("POST", "tutor/conversations", auth, {
            "sourceType": "FREE_CODE", "problemId": None, "problemVersion": None,
            "exerciseId": None, "exerciseVersion": None, "testVersion": None,
        })
        check(st_c == 201, f"conv: {st_c} {conv}")
        cid = conv["data"]["conversationId"]
        st_m, task = offline_api.call("POST", "tutor/messages", auth, {
            "conversationId": cid, "submissionId": sub["submissionId"],
            "text": "请解释这段代码的功能。", "hintLevel": 1, "evidenceRefs": [],
        })
        check(st_m == 202, f"msg: {st_m} {task}")
        reply_id = None
        for _ in range(30):
            ts = offline_api.call("GET", f"tasks/{task['data']['taskId']}", auth)[1]["data"]
            if ts["state"] == "SUCCEEDED":
                reply_id = ts["resultRef"]["id"]
                break
            time.sleep(0.2)
        check(reply_id is not None, "tutor fallback task did not finish")
        rep = offline_api.call("GET", f"tutor/replies/{reply_id}", auth)[1]["data"]
        check(rep["deliveryMode"] == "FACT_FALLBACK" and rep["content"]["evidenceRefs"] == [], f"reply: {rep}")
        msgs = offline_api.call("GET", f"tutor/conversations/{cid}/messages", auth)[1]["data"]["items"]
        check(len(msgs) >= 2, f"messages: {msgs}")
        return "离线自由代码辅导降级 FACT_FALLBACK、evidenceRefs=[]，问答历史可读"

    def case_free_08():
        auth = offline_api.new_session("free08")
        sub = offline_api.call("POST", "submissions", auth, {
            "sourceType": "FREE_CODE", "problemId": None, "problemVersion": None,
            "exerciseId": None, "exerciseVersion": None, "testVersion": None,
            "language": "java",
            "entrySpec": {"mode": "JAVA_METHOD", "className": "Solution", "methodName": "sum",
                          "parameters": [{"name": "nums", "type": "int[]"}], "returnType": "int"},
            "source": "public class Solution { public static int sum(int[] nums) { return 0; } }\n",
        })[1]["data"]
        sid = sub["submissionId"]
        st1, r1 = offline_api.call("POST", f"submissions/{sid}/counterexamples", auth, {})
        check(st1 == 409 and r1["code"] == "CAPABILITY_UNSUPPORTED", f"ce: {st1} {r1}")
        st2, r2 = offline_api.call("POST", f"submissions/{sid}/reference-view", auth, {"confirmed": True})
        check(st2 == 409 and r2["code"] == "REFERENCE_UNAVAILABLE", f"ref: {st2} {r2}")
        return "自由代码反例返 409 CAPABILITY_UNSUPPORTED，参考解返 409 REFERENCE_UNAVAILABLE"

    # --- COUNTEREXAMPLE_AND_TRACE ---
    def case_ct_04():
        auth = offline_api.new_session("ct04")
        ex_id, conf = create_confirmed_ex101(offline_api, auth)
        check(conf["capabilities"]["counterexample"]["enabled"] is False, f"cap: {conf['capabilities']}")
        sub = offline_api.call("POST", "submissions", auth, {
            "sourceType": "CUSTOM", "problemId": None, "problemVersion": None,
            "exerciseId": ex_id, "exerciseVersion": 1, "testVersion": 1,
            "language": "java", "entrySpec": ex101_definition(True)["entrySpec"],
            "source": "public class Solution { public static int countSubarrays(int[] nums, int k) { return 0; } }\n",
        })[1]["data"]
        st, body = offline_api.call("POST", f"submissions/{sub['submissionId']}/counterexamples", auth, {})
        check(st == 409 and body["code"] == "ORACLE_UNAVAILABLE", f"expected ORACLE_UNAVAILABLE: {st} {body}")
        return "个人练习反例能力关闭且请求返 409 ORACLE_UNAVAILABLE"

    # --- EXCEPTION_AND_AUTH ---
    def case_sec_02():
        auth = offline_api.new_session("sec02")
        ex_id = offline_api.call("POST", "exercises", auth, {
            "title": "幂等测试", "rawStatement": "连续子数组求和。", "language": "java", "entryMode": "JAVA_METHOD",
        })[1]["data"]["exerciseId"]
        offline_api.call("PUT", f"exercises/{ex_id}/draft", auth, {
            "baseDraftRevision": 1, "title": "幂等测试", "rawStatement": "连续子数组求和。",
            "definition": ex101_definition(True), "extractionId": None,
        })
        key = str(uuid.uuid4())
        raw1 = json.dumps({
            "baseDraftRevision": 2, "baseExerciseVersion": None, "baseTestVersion": None, "confirmed": True,
            "initialTests": [{"input": {"nums": [1, -1, 1], "k": 1}, "expectedProvided": True, "expected": 2,
                              "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": False}, "userConfirmed": True}],
        }, ensure_ascii=False)
        raw2 = json.dumps({
            "confirmed": True, "baseTestVersion": None, "baseExerciseVersion": None, "baseDraftRevision": 2,
            "initialTests": [{"userConfirmed": True, "expected": 2, "expectedProvided": True,
                              "comparator": {"ignoreOneFinalNewline": False, "type": "EXACT_JSON"},
                              "input": {"k": 1, "nums": [1, -1, 1]}}],
        }, ensure_ascii=False)
        raw3 = raw1.replace('"expected": 2', '"expected": 3')
        st1, b1 = offline_api.call("POST", f"exercises/{ex_id}/confirm", auth, idem_key=key, raw_json=raw1)
        st2, b2 = offline_api.call("POST", f"exercises/{ex_id}/confirm", auth, idem_key=key, raw_json=raw2)
        st3, b3 = offline_api.call("POST", f"exercises/{ex_id}/confirm", auth, idem_key=key, raw_json=raw3)
        check(st1 == 201 and st2 == 201 and b1["data"]["exerciseVersion"] == b2["data"]["exerciseVersion"] == 1, f"replay: {st1}/{st2}")
        check(st3 == 409 and b3["code"] == "IDEMPOTENCY_CONFLICT", f"conflict: {st3} {b3}")
        return "同键改字段顺序重放同一 201 v1，同键改期望值返 409 IDEMPOTENCY_CONFLICT"

    def case_sec_03():
        auth_a = offline_api.new_session("sec03A")
        auth_b = offline_api.new_session("sec03B")
        ex_id, _ = create_confirmed_ex101(offline_api, auth_a)
        sub = offline_api.call("POST", "submissions", auth_a, {
            "sourceType": "CUSTOM", "problemId": None, "problemVersion": None,
            "exerciseId": ex_id, "exerciseVersion": 1, "testVersion": 1,
            "language": "java", "entrySpec": ex101_definition(True)["entrySpec"],
            "source": "public class Solution { public static int countSubarrays(int[] nums, int k) { return 0; } }\n",
        })[1]["data"]
        conv = offline_api.call("POST", "tutor/conversations", auth_a, {
            "sourceType": "CUSTOM", "problemId": None, "problemVersion": None,
            "exerciseId": ex_id, "exerciseVersion": 1, "testVersion": 1,
        })[1]["data"]
        for path in (f"exercises/{ex_id}", f"submissions/{sub['submissionId']}", f"tutor/conversations/{conv['conversationId']}/messages"):
            st_b, bb = offline_api.call("GET", path, auth_b)
            check(st_b == 404 and bb["code"] == "RESOURCE_NOT_FOUND", f"cross-tenant {path}: {st_b} {bb}")
            st_a, _ = offline_api.call("GET", path, auth_a)
            check(st_a == 200, f"owner lost access {path}: {st_a}")
        return "跨匿名档案读取练习/提交/会话均统一返 404 RESOURCE_NOT_FOUND，原档案正常可读"

    def case_sec_05():
        auth = offline_api.new_session("sec05")
        ex_id, _ = create_confirmed_ex101(offline_api, auth)
        ctx_q = f"sourceType=CUSTOM&exerciseId={ex_id}&exerciseVersion=1&testVersion=1"
        lk0 = offline_api.call("GET", f"drafts/lookup?{ctx_q}&language=java", auth)[1]["data"]
        check(lk0["exists"] is False and lk0["revision"] == 0, f"lk0: {lk0}")
        dkey = lk0["draftKey"]
        st_s, saved = offline_api.call("PUT", f"drafts/{dkey}", auth, {
            "sourceType": "CUSTOM", "problemId": None, "problemVersion": None,
            "exerciseId": ex_id, "exerciseVersion": 1, "testVersion": 1,
            "language": "java", "entrySpec": ex101_definition(True)["entrySpec"],
            "source": "public class Solution { public static int countSubarrays(int[] nums, int k) { return 1; } }\n",
            "baseRevision": 0,
        })
        check(st_s == 200 and saved["data"]["revision"] == 1, f"save draft: {st_s} {saved}")
        lk1 = offline_api.call("GET", f"drafts/lookup?{ctx_q}&language=java", auth)[1]["data"]
        check(lk1["exists"] is True and lk1["draftKey"] == dkey and lk1["revision"] == 1, f"lk1: {lk1}")
        sub = offline_api.call("POST", "submissions", auth, {
            "sourceType": "CUSTOM", "problemId": None, "problemVersion": None,
            "exerciseId": ex_id, "exerciseVersion": 1, "testVersion": 1,
            "language": "java", "entrySpec": ex101_definition(True)["entrySpec"],
            "source": saved["data"]["source"],
        })[1]["data"]
        conv = offline_api.call("POST", "tutor/conversations", auth, {
            "sourceType": "CUSTOM", "problemId": None, "problemVersion": None,
            "exerciseId": ex_id, "exerciseVersion": 1, "testVersion": 1,
        })[1]["data"]
        tasks_p = offline_api.call("GET", f"tasks?submissionId={sub['submissionId']}", auth)[1]["data"]
        convs_p = offline_api.call("GET", f"tutor/conversations?{ctx_q}", auth)[1]["data"]
        check(isinstance(tasks_p["items"], list), f"tasks: {tasks_p}")
        check(any(c["conversationId"] == conv["conversationId"] for c in convs_p["items"]), f"convs: {convs_p}")
        return "三项刷新发现查询（drafts/lookup、tasks?submissionId、tutor/conversations）均准确找回"

    def case_sec_06():
        auth = offline_api.new_session("sec06")
        ex_id, _ = create_confirmed_ex101(offline_api, auth)

        def race(fn1, fn2):
            bar = threading.Barrier(2)
            out = [None, None]
            def run(idx, fn):
                bar.wait()
                out[idx] = fn()
            t1 = threading.Thread(target=run, args=(0, fn1))
            t2 = threading.Thread(target=run, args=(1, fn2))
            t1.start(); t2.start(); t1.join(); t2.join()
            statuses = sorted(x[0] for x in out)
            codes = [x[1]["code"] for x in out if x[0] == 409]
            check(statuses[0] in (200, 201) and statuses[1] == 409 and codes == ["VERSION_CONFLICT"], f"race failed: {out}")

        # 1) 并发保存题意草稿（rev 2 -> 3）
        race(
            lambda: offline_api.call("PUT", f"exercises/{ex_id}/draft", auth, {
                "baseDraftRevision": 2, "title": "并发A", "rawStatement": "A", "definition": ex101_definition(True), "extractionId": None}),
            lambda: offline_api.call("PUT", f"exercises/{ex_id}/draft", auth, {
                "baseDraftRevision": 2, "title": "并发B", "rawStatement": "B", "definition": ex101_definition(True), "extractionId": None}),
        )
        # 2) 并发保存代码草稿（rev 0 -> 1）
        ctx_q = f"sourceType=CUSTOM&exerciseId={ex_id}&exerciseVersion=1&testVersion=1"
        dkey = offline_api.call("GET", f"drafts/lookup?{ctx_q}&language=java", auth)[1]["data"]["draftKey"]
        race(
            lambda: offline_api.call("PUT", f"drafts/{dkey}", auth, {
                "sourceType": "CUSTOM", "problemId": None, "problemVersion": None, "exerciseId": ex_id, "exerciseVersion": 1, "testVersion": 1,
                "language": "java", "entrySpec": ex101_definition(True)["entrySpec"], "source": "// A\n", "baseRevision": 0}),
            lambda: offline_api.call("PUT", f"drafts/{dkey}", auth, {
                "sourceType": "CUSTOM", "problemId": None, "problemVersion": None, "exerciseId": ex_id, "exerciseVersion": 1, "testVersion": 1,
                "language": "java", "entrySpec": ex101_definition(True)["entrySpec"], "source": "// B\n", "baseRevision": 0}),
        )
        # 3) 并发保存测试集（t1 -> t2）
        race(
            lambda: offline_api.call("PUT", f"exercises/{ex_id}/tests", auth, {
                "exerciseVersion": 1, "baseTestVersion": 1, "cases": [{"input": {"nums": [1], "k": 1}, "expectedProvided": True, "expected": 1,
                    "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": False}, "userConfirmed": True}]}),
            lambda: offline_api.call("PUT", f"exercises/{ex_id}/tests", auth, {
                "exerciseVersion": 1, "baseTestVersion": 1, "cases": [{"input": {"nums": [2], "k": 2}, "expectedProvided": True, "expected": 1,
                    "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": False}, "userConfirmed": True}]}),
        )
        return "题意草稿、代码草稿、整套测试三类并发写均严格一胜一 409 VERSION_CONFLICT"

    def case_sec_07():
        # 1) 未配置凭证的 runner-java -> 503 RUNNER_UNAVAILABLE
        st_503, b_503 = http_json("POST", f"{runner_unconfigured_url}/internal/runner/jobs", {"jobId": "j-503"})
        check(st_503 == 503 and b_503["code"] == "RUNNER_UNAVAILABLE", f"expected 503: {st_503} {b_503}")
        # 2) 配置凭证但错误 Bearer -> 401 RUNNER_UNAUTHORIZED
        st_401, b_401 = http_json("POST", f"{runner_auth_url}/internal/runner/jobs", {"jobId": "j-401"},
                                  headers={"Authorization": "Bearer wrong-token"})
        check(st_401 == 401 and b_401["code"] == "RUNNER_UNAUTHORIZED", f"expected 401: {st_401} {b_401}")
        # 3) 合法凭证 + >4 MiB -> 413 PAYLOAD_TOO_LARGE
        huge = b'{"pad":"' + (b"x" * (4 * 1024 * 1024 + 128)) + b'"}'
        st_413, b_413 = raw_http("POST", f"{runner_auth_url}/internal/runner/jobs", body=huge,
                                 headers={"Authorization": f"Bearer {runner_token}", "Content-Type": "application/json"})
        check(st_413 == 413 and b_413["code"] == "PAYLOAD_TOO_LARGE", f"expected 413: {st_413} {b_413}")
        # 4) 业务端矩阵参数别名返回 400
        auth = offline_api.new_session("sec07")
        parsed = urllib.parse.urlparse(offline_api.base)
        conn = http.client.HTTPConnection(parsed.hostname, parsed.port, timeout=10)
        try:
            conn.request("GET", "/api/problems;v=1", headers={"Authorization": auth["Authorization"]})
            resp = conn.getresponse()
            _ = resp.read()
            check(resp.status == 400, f"matrix param expected 400, got {resp.status}")
        finally:
            conn.close()
        return "真实 runner-java 未配置返 503、错凭证返 401、超 4MiB 返 413，业务端矩阵参数返 400"

    mapping = [
        ("REG-CUR-12", case_cur_12),
        ("REG-CUR-14", case_cur_14),
        ("REG-CUR-15", case_cur_15),
        ("REG-CUS-01", case_cus_01),
        ("REG-CUS-03", case_cus_03),
        ("REG-CUS-04", case_cus_04),
        ("REG-CUS-10", case_cus_10),
        ("REG-CUS-11", case_cus_11),
        ("REG-CUS-12", case_cus_12),
        ("REG-CUS-13", case_cus_13),
        ("REG-CUS-14", case_cus_14),
        ("REG-CUS-17", case_cus_17),
        ("REG-CUS-18", case_cus_18),
        ("REG-FREE-04", case_free_04),
        ("REG-FREE-06", case_free_06),
        ("REG-FREE-08", case_free_08),
        ("REG-CT-04", case_ct_04),
        ("REG-SEC-02", case_sec_02),
        ("REG-SEC-03", case_sec_03),
        ("REG-SEC-05", case_sec_05),
        ("REG-SEC-06", case_sec_06),
        ("REG-SEC-07", case_sec_07),
    ]
    for cid, fn in mapping:
        record(cid, fn)
    return results


def validate_coverage() -> list[dict]:
    frozen = json.loads(FROZEN_PATH.read_text(encoding="utf-8"))
    cases = frozen["cases"]
    all_ids = [c["caseId"] for c in cases]
    covered = list(NON_DOCKER_CASE_IDS) + list(extended.CASES)
    if len(all_ids) != 60 or len(set(all_ids)) != 60:
        raise RuntimeError("冻结清单应含 60 个唯一编号")
    if not MODEL_ONLY <= LIVE_MODEL_CASE_IDS <= extended.CASES.keys():
        raise RuntimeError("模型依赖映射不完整")
    if len(set(extended.CASES.values())) != 38 or not all(map(callable, extended.CASES.values())):
        raise RuntimeError("新增场景必须各自绑定可执行函数")
    for case in cases:
        if case.get("fixtureRef") and not (ROOT / case["fixtureRef"]).is_file():
            raise RuntimeError(f"缺少样例 {case['fixtureRef']}")
    if len(covered) != len(set(covered)):
        raise RuntimeError("内部用例分类存在重复 caseId")
    if set(all_ids) != set(covered):
        missing = sorted(set(all_ids) - set(covered))
        extra = sorted(set(covered) - set(all_ids))
        raise RuntimeError(f"与 frozen-regression-60.json 不一致：missing={missing} extra={extra}")
    return cases


def docker_ready():
    try:
        return subprocess.run(["docker", "image", "inspect", "smart-coding-jdk:21"],
                              stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=10).returncode == 0
    except (OSError, subprocess.TimeoutExpired):
        return False


def run_extended(offline, contract, live, proxy, token, docker):
    results = {}
    for cid, handler in extended.CASES.items():
        uses_docker = cid in DOCKER_RUNNER_CASE_IDS
        uses_live = cid in LIVE_MODEL_CASE_IDS
        if uses_docker and not docker:
            results[cid] = dict(status="BLOCKED", blockedReason="REQUIRES_DOCKER_RUNNER",
                                note="未启用 Docker 或引擎和本地 smart-coding-jdk:21 镜像尚未就绪。")
            continue
        if not live and cid in MODEL_ONLY and cid != "REG-CUS-09":
            results[cid] = dict(status="BLOCKED", blockedReason="REQUIRES_LIVE_MODEL", note="尚未启用在线模型。")
            continue
        api = offline
        if uses_live and live:
            api = live
        elif cid == "REG-CUS-09":
            api = contract
        proxy.probe = extended.Probe()
        mode = "DOCKER" if uses_docker else "HTTP"
        if api is live:
            mode += "_LIVE_MODEL"
        if cid == "REG-CUR-16" or api is contract:
            mode += "_CONTRACT"
        start = time.monotonic()
        print(f"  [RUN] {cid} {mode}", flush=True)
        try:
            params = (ex101_definition(), main_echo_definition(), token)
            scenario = extended.Scenario(api, proxy.probe, api is live, *params)
            if cid == "REG-CUR-16":
                scenario.contract = extended.Scenario(contract, proxy.probe, False, *params)
            handler(scenario)
            if uses_live and not live:
                raise extended.NeedsModel()
            results[cid] = dict(status="PASSED", note="场景断言通过")
        except extended.NeedsModel:
            results[cid] = dict(status="BLOCKED", blockedReason="REQUIRES_LIVE_MODEL",
                                note="已完成前置断言，仍需真实模型回复。", prerequisiteChecks="PASSED")
        except Exception as exc:
            results[cid] = dict(status="FAILED", note=f"{type(exc).__name__}: {exc}"[:500])
        finally:
            proxy.probe.release.set()
        results[cid].update(mode=mode, runnerJobs=len(proxy.probe.jobs),
                            durationMs=int((time.monotonic()-start)*1000))
        print(f"  [{results[cid]['status']}] {cid} {results[cid]['note']}", flush=True)
    return results


def execute(java, docker, model):
    runner_token = secrets.token_hex(24)
    negative_token = secrets.token_urlsafe(32)
    env = {k: v for k, v in os.environ.items() if not k.startswith(("MODEL_", "APP_MODEL_", "RUNNER_"))}
    with ExitStack() as stack:
        folder = Path(stack.enter_context(tempfile.TemporaryDirectory(prefix="e-frozen-reg-")))
        write_fixture_sql(folder, negative_token)

        def launch(module, config):
            port = free_port()
            base = f"http://127.0.0.1:{port}"
            key = "BACKEND_PORT" if module == "backend" else "RUNNER_PORT"
            stack.enter_context(start_jar(java, module, base + "/actuator/health",
                                          {**env, **config, key: str(port)}))
            return base, port

        unconf, _ = launch("runner-java", dict(RUNNER_BIND_ADDRESS="127.0.0.1", RUNNER_SERVICE_TOKEN=""))
        runner, port = launch("runner-java", dict(RUNNER_BIND_ADDRESS="127.0.0.1", RUNNER_SERVICE_TOKEN=runner_token,
                                                  RUNNER_ENABLED=str(docker).lower(), RUNNER_TRACE_ENABLED=str(docker).lower()))
        proxy = stack.enter_context(extended.observe_runner(port))
        mock_url = stack.enter_context(mock_contract_model())

        def backend(name, settings):
            config = dict(SERVER_ADDRESS="127.0.0.1", SPRING_PROFILES_ACTIVE="dev",
                          SPRING_DATASOURCE_URL=f"jdbc:h2:mem:{name};MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                          SPRING_FLYWAY_LOCATIONS="classpath:db/migration,filesystem:" + folder.as_posix(),
                          RUNNER_ENABLED=str(docker).lower(), RUNNER_TRACE_ENABLED=str(docker).lower(),
                          RUNNER_SERVICE_TOKEN=runner_token, RUNNER_BASE_URL=f"http://127.0.0.1:{proxy.server_port}",
                          MODEL_ENABLED=str(bool(settings)).lower(), MODEL_PROMPT_VERSION="v3",
                          MODEL_EVIDENCE_ENABLED="true")
            config.update(settings)
            base, _ = launch("backend", config)
            api = ApiClient(base)
            stack.callback(api.revoke_all)
            return api

        offline = backend("frozen_off", {})
        contract = backend("frozen_contract", dict(MODEL_NAME="contract-fixture", MODEL_API_KEY="local-contract-only",
                                                   MODEL_BASE_URL=mock_url, MODEL_PROMPT_VERSION="v0"))
        original = run_non_docker_suite(offline, contract, unconf, runner, runner_token)
        if set(original) != set(NON_DOCKER_CASE_IDS):
            raise RuntimeError("基础场景执行映射不完整")
        results = {cid: dict(status=status, mode="LOCAL_REAL_JARS_NO_DOCKER", note=note)
                   for cid, (status, note) in original.items()}
        live = backend("frozen_live", model) if model else None
        results.update(run_extended(offline, contract, live, proxy, negative_token, docker))
        return results


def main() -> int:
    parser = argparse.ArgumentParser(description="执行 60 条冻结功能回归")
    action = parser.add_mutually_exclusive_group()
    action.add_argument("--dry-run", action="store_true", help="只核对清单、处理函数及样例")
    action.add_argument("--run", action="store_true", help="启动打包服务执行回归")
    action.add_argument("--write-fixtures", type=Path, metavar="NEW_DIR",
                        help="导出冻结题目的本地 H2 迁移脚本，不启动服务")
    runner = parser.add_mutually_exclusive_group()
    runner.add_argument("--docker", action="store_true", help="要求 Docker 及本地执行镜像就绪")
    runner.add_argument("--no-docker", action="store_true", help="跳过容器执行，默认自动检测")
    parser.add_argument("--live-model", action="store_true", help="显式允许调用在线模型，可能产生费用")
    parser.add_argument("--java-home", help="JDK 21 安装目录")
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    parser.add_argument("--batch-id")
    args = parser.parse_args()
    cases = validate_coverage()
    if args.write_fixtures:
        if args.write_fixtures.exists():
            parser.error("--write-fixtures 需要一个尚不存在的目录")
        args.write_fixtures.mkdir(parents=True, exist_ok=False)
        write_fixture_sql(args.write_fixtures)
        print(f"已导出冻结数据，请仅在独立临时 H2 库使用 {args.write_fixtures.resolve()}")
        return 0
    if not args.run:
        print(f"已核对 {len(cases)} 条冻结场景，其中 {len(extended.CASES)} 条新增。"
              f"{len(DOCKER_RUNNER_CASE_IDS)} 条需要 Docker，{len(LIVE_MODEL_CASE_IDS)} 条需要模型，"
              f"两者重叠 {len(DOCKER_RUNNER_CASE_IDS & LIVE_MODEL_CASE_IDS)} 条。")
        return 0
    model = {}
    if args.live_model:
        for key in ("MODEL_NAME", "MODEL_BASE_URL", "MODEL_API_KEY"):
            val = os.environ.get(key, "").strip()
            if not val:
                parser.error(f"--live-model 需要设置 {key}")
            model[key] = val
    docker = not args.no_docker and docker_ready()
    if args.docker and not docker:
        parser.error("Docker 引擎或 smart-coding-jdk:21 镜像不可用，请检查 docker image inspect smart-coding-jdk:21")
    batch = args.batch_id or datetime.now(timezone.utc).strftime("frozen-%Y%m%d-%H%M%S")
    print(f"启动临时服务，Docker={docker}，在线模型={bool(model)}", flush=True)
    results = execute(find_java_bin(args.java_home), docker, model)
    records = [dict(caseId=c["caseId"], group=c["group"], batchId=batch, executedAt=now_iso(),
                    **results[c["caseId"]]) for c in cases]
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(records, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    passed, failed, blocked = (sum(r["status"] == tag for r in records) for tag in ("PASSED", "FAILED", "BLOCKED"))
    partial = sum("prerequisiteChecks" in r for r in records)
    print(f"{batch} 通过 {passed}，失败 {failed}，阻塞 {blocked}（其中 {partial} 条已完成前置检查）")
    print(f"已写入 {args.output}")
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
