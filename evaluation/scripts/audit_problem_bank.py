"""全量巡检 problem-bank/ 题目目录、API 第 2 章契约与 JDK 21 真实编译运行结果。"""

import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
from collections import Counter
from pathlib import Path

EVALUATION = Path(__file__).resolve().parents[1]
ROOT = EVALUATION.parent
PROBLEM_BANK = ROOT / "problem-bank"

ALLOWED_TYPES = {"int", "long", "boolean", "String", "int[]", "long[]", "String[]"}
LONG_RE = re.compile(r"^-?(0|[1-9][0-9]*)$")
JAVA_IDENT_RE = re.compile(r"^[A-Za-z_$][A-Za-z0-9_$]*$")
INT_MIN, INT_MAX = -(2**31), 2**31 - 1
LONG_MIN, LONG_MAX = -(2**63), 2**63 - 1
GENERIC_CONSTRAINT = "输入满足题目描述中的合法范围。"

HARNESS_JAVA = """\
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

public class AuditHarness {
    public static void main(String[] args) throws Exception {
        String className = args[0];
        String methodName = args[1];
        String returnType = args[2];
        String[] paramTypes = args[3].isEmpty() ? new String[0] : args[3].split(",");
        String[] rawArgs = Files.readString(Path.of(args[4]), StandardCharsets.UTF_8).split("\\u001F", -1);

        Class<?>[] classes = new Class<?>[paramTypes.length];
        Object[] values = new Object[paramTypes.length];
        for (int i = 0; i < paramTypes.length; i++) {
            classes[i] = toClass(paramTypes[i]);
            values[i] = decode(paramTypes[i], rawArgs[i]);
        }
        Class<?> target = Class.forName(className);
        Method method = target.getMethod(methodName, classes);
        Object result = method.invoke(null, values);
        System.out.print(encode(returnType, result));
    }

    private static Class<?> toClass(String type) {
        return switch (type) {
            case "int" -> int.class;
            case "long" -> long.class;
            case "double" -> double.class;
            case "boolean" -> boolean.class;
            case "String" -> String.class;
            case "int[]" -> int[].class;
            case "long[]" -> long[].class;
            case "String[]" -> String[].class;
            default -> throw new IllegalArgumentException("Unsupported type: " + type);
        };
    }

    private static Object decode(String type, String raw) {
        return switch (type) {
            case "int" -> Integer.parseInt(raw);
            case "long" -> Long.parseLong(raw);
            case "double" -> Double.parseDouble(raw);
            case "boolean" -> Boolean.parseBoolean(raw);
            case "String" -> raw;
            case "int[]" -> {
                if (raw.isEmpty()) yield new int[0];
                String[] parts = raw.split("\\u001E", -1);
                int[] arr = new int[parts.length];
                for (int i = 0; i < parts.length; i++) arr[i] = Integer.parseInt(parts[i]);
                yield arr;
            }
            case "long[]" -> {
                if (raw.isEmpty()) yield new long[0];
                String[] parts = raw.split("\\u001E", -1);
                long[] arr = new long[parts.length];
                for (int i = 0; i < parts.length; i++) arr[i] = Long.parseLong(parts[i]);
                yield arr;
            }
            case "String[]" -> raw.isEmpty() ? new String[0] : raw.split("\\u001E", -1);
            default -> throw new IllegalArgumentException("Unsupported type: " + type);
        };
    }

    private static String encode(String type, Object result) {
        if (result == null) return "NULL";
        return switch (type) {
            case "int[]" -> Arrays.toString((int[]) result);
            case "long[]" -> Arrays.toString((long[]) result);
            case "String[]" -> Arrays.toString((String[]) result);
            default -> String.valueOf(result);
        };
    }
}
"""


def find_jdk_bin(java_home):
    if java_home:
        candidate = Path(java_home) / "bin"
        if (candidate / "javac.exe").is_file() or (candidate / "javac").is_file():
            return candidate
    env_home = os.environ.get("JAVA_HOME")
    if env_home:
        candidate = Path(env_home) / "bin"
        if (candidate / "javac.exe").is_file() or (candidate / "javac").is_file():
            return candidate
    local_hint = ROOT / ".local/java-home.txt"
    if local_hint.is_file():
        hint_path = Path(local_hint.read_text(encoding="utf-8").strip()) / "bin"
        if (hint_path / "javac.exe").is_file() or (hint_path / "javac").is_file():
            return hint_path
    javac = shutil.which("javac")
    return Path(javac).parent if javac else None


def check_value_contract(type_name, value, location, issues):
    if type_name == "int":
        if type(value) is not int or not (INT_MIN <= value <= INT_MAX):
            issues.append(f"{location}: 应为 Java int，实际为 {type(value).__name__}({value!r})")
    elif type_name == "long":
        if type(value) is int:
            issues.append(f"{location}: Java long 在 JSON 中必须用十进制字符串，当前为数字 {value}")
        elif not isinstance(value, str) or not LONG_RE.match(value) or not (LONG_MIN <= int(value) <= LONG_MAX):
            issues.append(f"{location}: Java long 十进制字符串非法 {value!r}")
    elif type_name == "boolean":
        if type(value) is not bool:
            issues.append(f"{location}: 应为 boolean，实际为 {type(value).__name__}")
    elif type_name == "String":
        if not isinstance(value, str):
            issues.append(f"{location}: 应为 String，实际为 {type(value).__name__}")
    elif type_name in ("int[]", "long[]", "String[]"):
        if not isinstance(value, list):
            issues.append(f"{location}: 应为数组 {type_name}，实际为 {type(value).__name__}")
            return
        elem_type = type_name[:-2]
        for idx, elem in enumerate(value):
            check_value_contract(elem_type, elem, f"{location}[{idx}]", issues)


def encode_arg(type_name, value):
    if type_name in ("int", "long", "double"):
        return str(value)
    if type_name == "boolean":
        return "true" if value else "false"
    if type_name == "String":
        return value
    if type_name in ("int[]", "long[]", "String[]"):
        return "\x1e".join(str(x) for x in value)
    raise ValueError(f"Unsupported arg type: {type_name}")


def compare_actual(return_type, actual_str, expected):
    if return_type == "int":
        return int(actual_str) == int(expected)
    if return_type == "long":
        return int(actual_str) == int(expected)
    if return_type == "double":
        return abs(float(actual_str) - float(expected)) <= 1e-9
    if return_type == "boolean":
        return (actual_str == "true") is bool(expected)
    if return_type == "String":
        return actual_str == expected
    if return_type == "int[]":
        expected_str = "[" + ", ".join(str(int(x)) for x in expected) + "]"
        return actual_str == expected_str
    if return_type == "long[]":
        expected_str = "[" + ", ".join(str(int(x)) for x in expected) + "]"
        return actual_str == expected_str
    if return_type == "String[]":
        expected_str = "[" + ", ".join(str(x) for x in expected) + "]"
        return actual_str == expected_str
    return False


def compile_and_run_problem(problem_dir, problem, cases_doc, jdk_bin):
    javac = str(jdk_bin / ("javac.exe" if os.name == "nt" else "javac"))
    java = str(jdk_bin / ("java.exe" if os.name == "nt" else "java"))
    spec = problem["entrySpec"]
    solution_file = problem_dir / problem.get("referenceFile", "Solution.java")
    result = {"compiled": False, "compileError": None, "casesTotal": 0, "casesPassed": 0, "caseFailures": []}

    with tempfile.TemporaryDirectory() as td:
        tmp = Path(td)
        harness_src = tmp / "AuditHarness.java"
        harness_src.write_text(HARNESS_JAVA, encoding="utf-8")
        proc = subprocess.run(
            [javac, "-encoding", "UTF-8", "-g", "-proc:none", "-d", str(tmp),
             str(solution_file), str(harness_src)],
            capture_output=True, text=True, encoding="utf-8", errors="replace",
        )
        if proc.returncode != 0:
            result["compileError"] = (proc.stderr or proc.stdout).strip()
            return result
        result["compiled"] = True

        params = spec.get("parameters", [])
        param_types = ",".join(p["type"] for p in params)
        cases = cases_doc.get("cases", [])
        result["casesTotal"] = len(cases)
        args_file = tmp / "args.txt"
        for row in cases:
            cid = row.get("caseId", "unknown")
            try:
                encoded = "\x1f".join(encode_arg(p["type"], row["input"][p["name"]]) for p in params)
                args_file.write_text(encoded, encoding="utf-8")
                run = subprocess.run(
                    [java, "-cp", str(tmp), "AuditHarness",
                     spec["className"], spec["methodName"], spec["returnType"], param_types, str(args_file)],
                    capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=10,
                )
                if run.returncode != 0:
                    result["caseFailures"].append(f"{cid}: 运行异常 {(run.stderr or run.stdout).strip()}")
                    continue
                if compare_actual(spec["returnType"], run.stdout, row["expected"]):
                    result["casesPassed"] += 1
                else:
                    result["caseFailures"].append(
                        f"{cid}: 期望 {row['expected']!r}，实际输出 {run.stdout!r}"
                    )
            except Exception as exc:
                result["caseFailures"].append(f"{cid}: 无法执行 {exc}")
    return result


def audit_all(compile_and_run=False, java_home=None):
    jdk_bin = find_jdk_bin(java_home) if compile_and_run else None
    if compile_and_run and jdk_bin is None:
        raise RuntimeError("未找到 JDK javac，请设置 JAVA_HOME 或传 --java-home")

    dirs = sorted(p for p in PROBLEM_BANK.iterdir() if p.is_dir() and re.match(r"^P\d+", p.name))
    records = []
    titles = Counter()
    for pdir in dirs:
        contract_issues = []
        warnings = []
        pfile = pdir / "problem.json"
        cfile = pdir / "cases.json"
        sfile = pdir / "Solution.java"
        vfile = pdir / "verification.md"

        for required in (pfile, cfile, sfile, vfile):
            if not required.is_file():
                contract_issues.append(f"缺少必需文件 {required.name}")

        if not (pfile.is_file() and cfile.is_file()):
            records.append({"dir": pdir.name, "id": None, "contractIssues": contract_issues, "warnings": warnings})
            continue

        problem = json.loads(pfile.read_text(encoding="utf-8"))
        cases_doc = json.loads(cfile.read_text(encoding="utf-8"))
        pid = problem.get("id")
        if pdir.name != pid:
            contract_issues.append(f"目录名 {pdir.name} 与题号 {pid} 不一致")
        titles[problem.get("title", "")] += 1

        spec = problem.get("entrySpec", {})
        if spec.get("mode") != "JAVA_METHOD" or spec.get("className") != "Solution":
            contract_issues.append(f"entrySpec 非约定 JAVA_METHOD/Solution: {spec}")
        if not JAVA_IDENT_RE.match(str(spec.get("methodName", ""))):
            contract_issues.append(f"methodName 非法: {spec.get('methodName')!r}")
        if spec.get("returnType") not in ALLOWED_TYPES:
            contract_issues.append(f"returnType 不在首轮白名单内: {spec.get('returnType')!r}")
        params = spec.get("parameters", [])
        param_names = []
        for param in params:
            pname, ptype = param.get("name"), param.get("type")
            param_names.append(pname)
            if ptype not in ALLOWED_TYPES:
                contract_issues.append(f"参数 {pname} 类型不在首轮白名单内: {ptype!r}")

        if sfile.is_file():
            src = sfile.read_text(encoding="utf-8")
            if "public class Solution" not in src:
                warnings.append("Solution.java 未使用 public class Solution")

        if GENERIC_CONSTRAINT in problem.get("constraints", []):
            warnings.append("constraints 含泛化占位描述，缺少精确上下界")
        if problem.get("publicationStatus") != "PUBLISHED":
            warnings.append(f"publicationStatus={problem.get('publicationStatus')}")

        cases = cases_doc.get("cases", [])
        if cases_doc.get("problemId") != pid:
            contract_issues.append(f"cases.json problemId={cases_doc.get('problemId')} 与 {pid} 不一致")
        if not cases:
            contract_issues.append("cases.json 为空")
        seen_ids = set()
        for row in cases:
            cid = row.get("caseId")
            if not cid or cid in seen_ids:
                contract_issues.append(f"caseId 缺失或重复: {cid!r}")
            seen_ids.add(cid)
            inp = row.get("input", {})
            if not isinstance(inp, dict) or set(inp.keys()) != set(param_names):
                contract_issues.append(f"{cid}: input 字段与参数名不一致")
            else:
                for param in params:
                    if param["type"] in ALLOWED_TYPES:
                        check_value_contract(param["type"], inp[param["name"]], f"{cid}.input.{param['name']}", contract_issues)
            if spec.get("returnType") in ALLOWED_TYPES:
                check_value_contract(spec["returnType"], row.get("expected"), f"{cid}.expected", contract_issues)

        exec_result = None
        if compile_and_run and sfile.is_file():
            exec_result = compile_and_run_problem(pdir, problem, cases_doc, jdk_bin)

        records.append({
            "dir": pdir.name,
            "id": pid,
            "title": problem.get("title"),
            "signature": f"{spec.get('returnType')} {spec.get('methodName')}({', '.join(p['type'] + ' ' + p['name'] for p in params)})",
            "casesCount": len(cases),
            "publicationStatus": problem.get("publicationStatus"),
            "counterexampleEnabled": problem.get("counterexampleEnabled"),
            "contractIssues": contract_issues,
            "warnings": warnings,
            "execution": exec_result,
        })

    summary = {
        "totalProblems": len(records),
        "totalCases": sum(r.get("casesCount", 0) for r in records),
        "contractCleanCount": sum(1 for r in records if not r["contractIssues"]),
        "contractIssueProblems": [r["id"] or r["dir"] for r in records if r["contractIssues"]],
        "compiledCount": sum(1 for r in records if r.get("execution") and r["execution"]["compiled"]) if compile_and_run else None,
        "allCasesPassedCount": sum(
            1 for r in records
            if r.get("execution") and r["execution"]["compiled"] and not r["execution"]["caseFailures"]
        ) if compile_and_run else None,
        "totalCasesExecutedPassed": sum(
            r["execution"]["casesPassed"] for r in records if r.get("execution")
        ) if compile_and_run else None,
        "genericConstraintCount": sum(
            1 for r in records if any("泛化占位" in w for w in r["warnings"])
        ),
        "counterexampleEnabledCount": sum(1 for r in records if r.get("counterexampleEnabled")),
    }
    return {"summary": summary, "problems": records}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--compile-and-run", action="store_true", help="调用 JDK 21 真实编译并执行全部题目固定用例")
    parser.add_argument("--java-home", help="显式指定 JDK 21 安装目录")
    parser.add_argument("--report-json", type=Path, help="可选：将详细巡检结果写入 JSON 文件")
    parser.add_argument("--strict", action="store_true", help="存在契约违规或运行失败时返回非零退出码")
    args = parser.parse_args()

    report = audit_all(compile_and_run=args.compile_and_run, java_home=args.java_home)
    s = report["summary"]
    print(f"题库巡检完成：共 {s['totalProblems']} 题 / {s['totalCases']} 条固定用例")
    print(f"  API 契约完全合规：{s['contractCleanCount']}/{s['totalProblems']} 题"
          + (f"（待修复：{', '.join(s['contractIssueProblems'])}）" if s["contractIssueProblems"] else ""))
    if args.compile_and_run:
        print(f"  JDK 21 真实编译通过：{s['compiledCount']}/{s['totalProblems']} 题")
        print(f"  全部用例运行通过：{s['allCasesPassedCount']}/{s['totalProblems']} 题"
              f"（{s['totalCasesExecutedPassed']}/{s['totalCases']} 条用例一致）")
    print(f"  含泛化占位约束：{s['genericConstraintCount']} 题 | 已开启反例：{s['counterexampleEnabledCount']} 题")

    exec_failures = 0
    for item in report["problems"]:
        ex = item.get("execution")
        bad_exec = ex is not None and (not ex["compiled"] or bool(ex["caseFailures"]))
        if bad_exec:
            exec_failures += 1
        if item["contractIssues"] or bad_exec:
            print(f"  - {item['id']} ({item['dir']} | {item['signature']}):")
            for msg in item["contractIssues"]:
                print(f"      [契约] {msg}")
            if ex and not ex["compiled"]:
                print(f"      [编译失败] {ex['compileError']}")
            if ex and ex["caseFailures"]:
                for fail in ex["caseFailures"]:
                    print(f"      [用例失败] {fail}")

    if args.report_json:
        args.report_json.parent.mkdir(parents=True, exist_ok=True)
        args.report_json.write_bytes((json.dumps(report, indent=2, ensure_ascii=False) + "\n").encode("utf-8"))
        print(f"已写出详细报告：{args.report_json}")

    has_problem = bool(s["contractIssueProblems"]) or exec_failures > 0
    return 1 if (args.strict and has_problem) else 0


if __name__ == "__main__":
    sys.exit(main())
