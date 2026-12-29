#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Prepare problem-bank/Pxxx content for the published_problem table.

This script DOES NOT connect to or modify the database. It:
  1. reads problem.json, cases.json, Solution.java and verification.md;
  2. validates and converts them to the four JSON columns expected by the backend;
  3. writes one payload.json per problem and a review-only SQL file.

Run from the repository root:
    python scripts/prepare_problem_import.py
    python scripts/prepare_problem_import.py --problem P004
    python scripts/prepare_problem_import.py --public-count 3
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from pathlib import Path
from typing import Any


ROOT = Path(__file__).resolve().parents[1]
BANK_DIR = ROOT / "problem-bank"
DEFAULT_OUTPUT_DIR = ROOT / "scripts" / "generated"

JAVA_INT_MIN = -2147483648
JAVA_INT_MAX = 2147483647
JAVA_LONG_MIN = -9223372036854775808
JAVA_LONG_MAX = 9223372036854775807
LONG_PATTERN = "^-?(0|[1-9][0-9]*)$"
LONG_SCHEMA = {"type": "string", "pattern": LONG_PATTERN}


class ImportPreparationError(Exception):
    """Raised when source problem content cannot be converted safely."""


def read_json(path: Path) -> Any:
    try:
        return json.loads(path.read_text(encoding="utf-8-sig"))
    except FileNotFoundError as exc:
        raise ImportPreparationError(f"缺少文件：{path.relative_to(ROOT)}") from exc
    except json.JSONDecodeError as exc:
        raise ImportPreparationError(
            f"JSON 格式错误：{path.relative_to(ROOT)}，"
            f"第 {exc.lineno} 行第 {exc.colno} 列：{exc.msg}"
        ) from exc


def read_text(path: Path) -> str:
    try:
        return path.read_text(encoding="utf-8-sig").strip()
    except FileNotFoundError as exc:
        raise ImportPreparationError(f"缺少文件：{path.relative_to(ROOT)}") from exc


def require(condition: bool, message: str) -> None:
    if not condition:
        raise ImportPreparationError(message)


def java_type_to_schema(java_type: str) -> dict[str, Any]:
    """Convert the Java types supported by the current exercise backend."""
    if java_type == "int":
        return {
            "type": "integer",
            "minimum": JAVA_INT_MIN,
            "maximum": JAVA_INT_MAX,
        }
    if java_type == "int[]":
        return {
            "type": "array",
            "items": {
                "type": "integer",
                "minimum": JAVA_INT_MIN,
                "maximum": JAVA_INT_MAX,
            },
        }
    if java_type == "long":
        return dict(LONG_SCHEMA)
    if java_type == "long[]":
        return {"type": "array", "items": dict(LONG_SCHEMA)}
    if java_type == "boolean":
        return {"type": "boolean"}
    if java_type == "String":
        return {"type": "string"}
    if java_type == "String[]":
        return {"type": "array", "items": {"type": "string"}}
    raise ImportPreparationError(
        f"暂不支持 Java 类型：{java_type}。请先确认后端支持的类型，再扩展脚本。"
    )


def normalize_cases(raw: Any) -> list[dict[str, Any]]:
    """
    Accept either a bare array or an object containing `cases`.
    The source files currently do not need to include visibility/comparator;
    these are added according to the documented import contract.
    """
    if isinstance(raw, list):
        cases = raw
    elif isinstance(raw, dict) and isinstance(raw.get("cases"), list):
        cases = raw["cases"]
    else:
        raise ImportPreparationError(
            "cases.json 顶层必须是数组，或包含 cases 数组的对象。"
        )

    normalized: list[dict[str, Any]] = []
    for index, case in enumerate(cases, start=1):
        require(isinstance(case, dict), f"第 {index} 个测试用例不是 JSON 对象。")

        case_id = case.get("caseId", case.get("id", f"T{index:02d}"))
        require(isinstance(case_id, str) and case_id.strip(),
                f"第 {index} 个测试用例缺少有效的 caseId/id。")

        require("input" in case, f"测试用例 {case_id} 缺少 input。")
        require("expected" in case, f"测试用例 {case_id} 缺少 expected。")

        normalized.append({
            "caseId": case_id,
            "visibility": case.get("visibility"),  # assigned later if absent
            "input": case["input"],
            "expected": case["expected"],
            "comparator": case.get("comparator"),
        })
    require(bool(normalized), "cases.json 中没有测试用例。")
    return normalized


def describe_value(value: Any) -> str:
    try:
        rendered = json.dumps(value, ensure_ascii=False)
    except (TypeError, ValueError):
        rendered = repr(value)
    if len(rendered) > 80:
        rendered = rendered[:77] + "..."
    return f"{type(value).__name__} 值 {rendered}"


def check_value_type(value: Any, java_type: str, location: str) -> None:
    """Strictly validate a JSON value against a supported Java type without converting it."""
    if java_type.endswith("[]"):
        base_type = java_type[: -len("[]")]
        if not isinstance(value, list):
            raise ImportPreparationError(
                f"{location}: 期望 {java_type}（JSON 数组），实际为 {describe_value(value)}。"
            )
        for index, item in enumerate(value):
            check_value_type(item, base_type, f"{location}[{index}]")
        return

    if java_type == "int":
        if isinstance(value, bool) or not isinstance(value, int):
            raise ImportPreparationError(
                f"{location}: 期望 int（JSON 整数），实际为 {describe_value(value)}。"
            )
        if not JAVA_INT_MIN <= value <= JAVA_INT_MAX:
            raise ImportPreparationError(
                f"{location}: 期望 int 在范围 {JAVA_INT_MIN}..{JAVA_INT_MAX} 内，"
                f"实际为 {describe_value(value)}。"
            )
        return

    if java_type == "long":
        if not isinstance(value, str):
            raise ImportPreparationError(
                f"{location}: 期望 long（十进制字符串，匹配 {LONG_PATTERN}），"
                f"实际为 {describe_value(value)}。"
            )
        if not re.fullmatch(LONG_PATTERN, value):
            raise ImportPreparationError(
                f"{location}: 期望 long 为匹配 {LONG_PATTERN} 的十进制字符串，"
                f"实际为 {describe_value(value)}。"
            )
        parsed = int(value)
        if not JAVA_LONG_MIN <= parsed <= JAVA_LONG_MAX:
            raise ImportPreparationError(
                f"{location}: 期望 long 在范围 {JAVA_LONG_MIN}..{JAVA_LONG_MAX} 内，"
                f"实际为 {describe_value(value)}。"
            )
        return

    if java_type == "boolean":
        if not isinstance(value, bool):
            raise ImportPreparationError(
                f"{location}: 期望 boolean（JSON 布尔值），实际为 {describe_value(value)}。"
            )
        return

    if java_type == "String":
        if not isinstance(value, str):
            raise ImportPreparationError(
                f"{location}: 期望 String（JSON 字符串），实际为 {describe_value(value)}。"
            )
        return

    raise ImportPreparationError(f"{location}: 不支持的 Java 类型：{java_type}。")


def validate_case_types(entry: dict[str, Any], cases: list[dict[str, Any]], problem_id: str) -> None:
    """Validate every case input/expected value against entrySpec without silent coercion."""
    params = get_parameters(entry)
    param_types = {param["name"]: param["type"] for param in params}
    return_type = entry.get("returnType")
    require(isinstance(return_type, str) and return_type,
            f"{problem_id} 的 entrySpec.returnType 缺失。")

    for case in cases:
        case_id = case["caseId"]
        input_location = f"{problem_id}/{case_id}.input"
        case_input = case["input"]
        if not isinstance(case_input, dict):
            raise ImportPreparationError(
                f"{input_location}: 期望参数对象，实际为 {describe_value(case_input)}。"
            )

        missing = [name for name in param_types if name not in case_input]
        if missing:
            raise ImportPreparationError(
                f"{input_location}: 缺少参数 {', '.join(missing)}，"
                f"期望参数为 {', '.join(param_types)}。"
            )
        extra = [name for name in case_input if name not in param_types]
        if extra:
            raise ImportPreparationError(
                f"{input_location}: 存在多余参数 {', '.join(extra)}，"
                f"期望参数为 {', '.join(param_types)}。"
            )

        for name, java_type in param_types.items():
            check_value_type(case_input[name], java_type, f"{input_location}.{name}")
        check_value_type(case["expected"], return_type, f"{problem_id}/{case_id}.expected")


def get_parameters(entry: dict[str, Any]) -> list[dict[str, Any]]:
    params = entry.get("parameters")
    require(isinstance(params, list) and params,
            "entrySpec.parameters 必须是非空数组。")
    for param in params:
        require(isinstance(param, dict), "entrySpec.parameters 中存在非对象项。")
        require(isinstance(param.get("name"), str) and param["name"],
                "入口参数缺少 name。")
        require(isinstance(param.get("type"), str) and param["type"],
                f"入口参数 {param.get('name')} 缺少 type。")
    return params


def build_schemas(entry: dict[str, Any]) -> tuple[dict[str, Any], dict[str, Any]]:
    params = get_parameters(entry)
    properties: dict[str, Any] = {}
    required: list[str] = []

    for param in params:
        name = param["name"]
        require(name not in properties, f"入口参数名称重复：{name}")
        properties[name] = java_type_to_schema(param["type"])
        required.append(name)

    input_schema = {
        "type": "object",
        "properties": properties,
        "required": required,
        "additionalProperties": False,
    }
    output_schema = java_type_to_schema(entry.get("returnType", ""))
    return input_schema, output_schema


def apply_bounds(schema, bounds, location):
    require(isinstance(bounds, dict), f"{location} 范围必须为对象")
    if not bounds:
        return
    kind = schema["type"]
    lo, hi = {"integer": ("minimum", "maximum"), "string": ("minLength", "maxLength"),
              "array": ("minItems", "maxItems")}.get(kind, (None, None))
    require(lo and "pattern" not in schema and set(bounds) <= ({lo, hi, "items"} if kind == "array" else {lo, hi}),
            f"{location} 范围关键字不合法")
    for k in (lo, hi):
        if k in bounds:
            require(type(bounds[k]) is int and (JAVA_INT_MIN if kind == "integer" else 0) <= bounds[k] <= JAVA_INT_MAX,
                    f"{location}.{k} 越界")
            schema[k] = bounds[k]
    require(schema.get(lo, 0) <= schema.get(hi, JAVA_INT_MAX), f"{location} 上下界颠倒")
    if "items" in bounds:
        apply_bounds(schema["items"], bounds["items"], location + ".items")


def check_bounds(value, schema, location):
    if isinstance(value, list):
        for n, item in enumerate(value):
            check_bounds(item, schema["items"], f"{location}[{n}]")
        size, low, high = len(value), "minItems", "maxItems"
    elif isinstance(value, str):
        size, low, high = len(value), "minLength", "maxLength"
    else:
        size, low, high = value, "minimum", "maximum"
    require(schema.get(low, size) <= size <= schema.get(high, size), f"{location} 超出题目范围")


def build_java_template(entry: dict[str, Any]) -> str:
    params = get_parameters(entry)
    return_type = entry.get("returnType")
    method_name = entry.get("methodName")
    require(isinstance(return_type, str) and return_type,
            "entrySpec.returnType 缺失。")
    require(isinstance(method_name, str) and re.fullmatch(r"[A-Za-z_$][\w$]*", method_name),
            "entrySpec.methodName 不合法。")

    parameter_text = ", ".join(
        f"{param['type']} {param['name']}" for param in params
    )
    return (
        "public class Solution {\n"
        f"    public static {return_type} {method_name}({parameter_text}) {{\n"
        "        // TODO: 在此实现算法\n"
        "        throw new UnsupportedOperationException(\"Not implemented\");\n"
        "    }\n"
        "}\n"
    )


def validate_reference_signature(source: str, entry: dict[str, Any], problem_id: str) -> None:
    require("class Solution" in source,
            f"{problem_id}/Solution.java 中没有找到 class Solution。")
    method_name = entry.get("methodName")
    require(isinstance(method_name, str) and method_name,
            f"{problem_id} 的 entrySpec.methodName 缺失。")
    # A lightweight presence check only; it is not a Java compiler.
    signature_pattern = re.compile(
        r"\b" + re.escape(method_name) + r"\s*\("
    )
    require(bool(signature_pattern.search(source)),
            f"{problem_id}/Solution.java 中没有找到方法 {method_name}。")


def sql_string(value: str) -> str:
    """Escape a value as a portable SQL single-quoted string literal."""
    return "'" + value.replace("'", "''") + "'"


def compact_json(value: Any) -> str:
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"))


def review_digest(folder: Path) -> str:
    sources = {name: read_text(folder / name) for name in
               ("problem.json", "Solution.java", "cases.json", "verification.md")}
    return hashlib.sha256(json.dumps(sources, sort_keys=True).encode()).hexdigest()


def prepare_one(
    problem_dir: Path,
    public_count: int,
    default_difficulty: str,
    confirm_constraints: bool,
    reviewed_search: bool = False,
    approvals: dict | None = None,
) -> tuple[dict[str, Any], list[str]]:
    problem_id = problem_dir.name
    warnings: list[str] = []

    problem = read_json(problem_dir / "problem.json")
    raw_cases = read_json(problem_dir / "cases.json")
    source = read_text(problem_dir / "Solution.java")
    verification = read_text(problem_dir / "verification.md")

    require(isinstance(problem, dict), f"{problem_id}/problem.json 顶层必须是对象。")
    require(problem.get("id") == problem_id,
            f"{problem_id}/problem.json 的 id 应为 {problem_id}，实际为 {problem.get('id')}。")

    problem_version = problem.get("problemVersion", 1)
    test_version = problem.get("testVersion", 1)
    require(isinstance(problem_version, int) and problem_version > 0,
            f"{problem_id} 的 problemVersion 必须是正整数。")
    require(isinstance(test_version, int) and test_version > 0,
            f"{problem_id} 的 testVersion 必须是正整数。")

    entry = problem.get("entrySpec")
    require(isinstance(entry, dict), f"{problem_id} 缺少 entrySpec。")
    require(entry.get("mode") == "JAVA_METHOD",
            f"{problem_id} 当前只处理 entrySpec.mode = JAVA_METHOD。")
    require(entry.get("className") == "Solution",
            f"{problem_id} 的 entrySpec.className 应为 Solution。")

    input_schema, output_schema = build_schemas(entry)
    bounds = problem.get("inputBounds", {})
    properties = input_schema["properties"]
    require(isinstance(bounds, dict) and set(bounds) <= set(properties), f"{problem_id} 输入范围引用未知字段")
    for name, limits in bounds.items():
        apply_bounds(properties[name], limits, name)
    constraints = problem.get("constraints", [])
    if isinstance(constraints, dict):
        # Convert key/value constraints into readable strings without inventing rules.
        constraints = [f"{key}: {value}" for key, value in constraints.items()]
    require(isinstance(constraints, list)
            and all(isinstance(item, str) and item.strip() for item in constraints),
            f"{problem_id} 的 constraints 必须是字符串数组（或键值对象）。")

    title = problem.get("title")
    statement = problem.get("statement")
    require(isinstance(title, str) and title.strip(), f"{problem_id} 缺少 title。")
    require(isinstance(statement, str) and statement.strip(), f"{problem_id} 缺少 statement。")

    definition = {
        "title": title,
        "statement": statement,
        "entrySpec": entry,
        "inputSchema": input_schema,
        "outputSchema": output_schema,
        "constraints": constraints,
        "constraintsConfirmed": bool(confirm_constraints),
        "constraintSchema": None,
    }

    raw_metadata = problem.get("metadata", {})
    require(isinstance(raw_metadata, dict), f"{problem_id} 的 metadata 必须是对象。")
    difficulty = problem.get("difficulty", raw_metadata.get("difficulty", default_difficulty))
    require(difficulty in {"BASIC", "CORE", "ADVANCED"},
            f"{problem_id} 的 difficulty 必须是 BASIC、CORE 或 ADVANCED。")
    topics = problem.get("topics", raw_metadata.get("topics", []))
    require(isinstance(topics, list)
            and all(isinstance(topic, str) for topic in topics),
            f"{problem_id} 的 topics 必须是字符串数组。")

    cases = normalize_cases(raw_cases)
    validate_case_types(entry, cases, problem_id)
    require(len({c["caseId"] for c in cases}) == len(cases) <= 30, f"{problem_id} 用例编号重复或数量过多")
    for case in cases:
        for name, value in case["input"].items():
            check_bounds(value, properties[name], f"{problem_id}/{case['caseId']}.{name}")
    # comparator 可能是字符串，也可能是对象，例如：
    # {"type": "EXACT_JSON", "ignoreOneFinalNewline": false}
    # 必须保留对象中的配置，不能只取 type，否则会丢失比较选项。
    global_comparator = problem.get("comparator")
    require(
        isinstance(global_comparator, (str, dict)) and bool(global_comparator),
        f"{problem_id}/problem.json 缺少有效的题目级 comparator。"
    )

    for index, case in enumerate(cases):
        if case["visibility"] is None:
            case["visibility"] = "PUBLIC" if index < public_count else "HIDDEN"

        require(
            case["visibility"] in {"PUBLIC", "HIDDEN"},
            f"{problem_id}/{case['caseId']} 的 visibility 必须是 PUBLIC 或 HIDDEN。"
        )

        # 优先使用测试用例自己的 comparator；没有时继承 problem.json。
        if case["comparator"] is None:
            case["comparator"] = global_comparator

        comparator = case["comparator"]
        require(
            (isinstance(comparator, str) and bool(comparator.strip()))
            or (isinstance(comparator, dict) and bool(comparator)),
            f"{problem_id}/{case['caseId']} 缺少有效 comparator。"
        )

    validate_reference_signature(source, entry, problem_id)

    template = problem.get("template", raw_metadata.get("template"))
    if not isinstance(template, str) or not template.strip():
        template = build_java_template(entry)
        warnings.append(f"{problem_id}: metadata.template 未提供，已根据 entrySpec 生成基础 Java 模板。")

    metadata = {
        "difficulty": difficulty,
        "topics": topics,
        "template": template,
    }
    # Preserve the supported optional metadata without inventing extra semantics.
    for rule in ("equalLength", "nonDecreasing", "strictlyIncreasing"):
        if rule not in raw_metadata:
            continue
        groups = raw_metadata[rule]
        require(isinstance(groups, list) and groups, f"{rule} 配置为空")
        for group in groups:
            names = group if rule == "equalLength" else [group]
            require(isinstance(names, list) and all(isinstance(n, str) and n in properties and
                    properties[n]["type"] == "array" and properties[n]["items"]["type"] == "integer" for n in names)
                    and len(set(names)) == len(names) and (rule != "equalLength" or len(names) >= 2),
                    f"{rule} 需要不同的整数数组参数")
            for case in cases:
                arrays = [case["input"][n] for n in names]
                if rule == "equalLength":
                    valid = len({len(a) for a in arrays}) == 1
                else:
                    valid = all(a < b if rule == "strictlyIncreasing" else a <= b
                                for a, b in zip(arrays[0], arrays[0][1:]))
                require(valid, f"{case['caseId']} 违反 {rule}")
        metadata[rule] = groups
    reviewed = problem.get("publicationStatus") == "REVIEWED"
    if approvals is not None:
        reviewer = approvals.get("reviewer")
        records = approvals.get("approved")
        require(confirm_constraints and public_count == 2 and isinstance(reviewer, str)
                and 0 < len(reviewer.strip()) <= 100 and isinstance(records, dict)
                and records.get(problem_id) == review_digest(problem_dir),
                f"{problem_id} 缺少审核记录或内容已变更，请按当前版本重新核对。")
        metadata["review"] = {"reviewer": reviewer.strip(), "digest": records[problem_id]}
        reviewed = True
    if confirm_constraints:
        require(reviewed, f"{problem_id} 尚未人工审核，不能生成确认版。")
    if reviewed_search and problem.get("counterexampleStrategy"):
        require(confirm_constraints and reviewed
                and problem_id in {"P001","P004"} and problem["counterexampleStrategy"] == "array-v1",
                f"{problem_id} 缺少人工审核、约束确认或匹配的反例策略")
        metadata.update(strategySet="array-v1",
            oracle=dict(oracleType="REVIEWED_REFERENCE", oracleStatus="REVIEWED",
                        oracleId="reference-"+problem_id, oracleVersion=problem_version),
            inputDomain=dict(sourceType="CURATED", resourceId=problem_id,
                             resourceVersion=problem_version, constraintVersion=problem_version))

    reference = {
        "source": source,
        "explanation": verification,
    }

    payload = {
        "problemId": problem_id,
        "problemVersion": problem_version,
        "testVersion": test_version,
        "definition_json": definition,
        "metadata_json": metadata,
        "suite_json": cases,
        "reference_json": reference,
    }

    if not confirm_constraints:
        warnings.append(
            f"{problem_id}: constraintsConfirmed=false；完成约束复核后，"
            "再使用 --confirm-constraints 重新生成正式候选数据。"
        )

    return payload, warnings


def select_problem_ids(problem: str | None) -> list[str]:
    """Return the requested problem, or the default P001-P030 batch."""
    if problem:
        return [problem]
    return [f"P{i:03d}" for i in range(1, 31)]


def main() -> int:
    parser = argparse.ArgumentParser(
        description="将 problem-bank/Pxxx 转换为 published_problem 导入预览数据（不连接数据库）。"
    )
    parser.add_argument("--problem", help="只处理指定题目，例如 P004；默认处理 P001-P030。")
    parser.add_argument("--output-dir", default=str(DEFAULT_OUTPUT_DIR),
                        help="输出目录，默认 scripts/generated。")
    parser.add_argument("--public-count", type=int, default=2,
                        help="对未指定 visibility 的用例，前 N 个设为 PUBLIC，其余设为 HIDDEN（默认 2）。")
    parser.add_argument("--difficulty", choices=["BASIC", "CORE", "ADVANCED"],
                        default="BASIC",
                        help="题目文件未填写 difficulty 时采用的临时默认值（默认 BASIC）。")
    parser.add_argument("--confirm-constraints", action="store_true",
                        help="确认题目约束已人工复核；否则 constraintsConfirmed=false。")
    parser.add_argument("--reviewed-search", action="store_true",
                        help="仅为已人工审核并确认约束的策略题开启反例搜索。")
    parser.add_argument("--review-file", type=Path, help="使用题库审核页导出的本批签认记录。")
    args = parser.parse_args()
    approvals = None
    if args.review_file:
        if not args.review_file.is_file() or not args.confirm_constraints:
            parser.error("审核记录需要已存在的文件及 --confirm-constraints")
        try:
            approvals = json.loads(args.review_file.read_text(encoding="utf-8-sig"))
        except (OSError, ValueError):
            parser.error("无法读取审核记录")
        if not isinstance(approvals, dict):
            parser.error("审核记录须为 JSON 对象")
    if args.problem and not re.fullmatch(r"P[0-9]{3}", args.problem):
        parser.error("--problem 格式为 P 加三位数字")

    if args.public_count < 0:
        parser.error("--public-count 不能小于 0")

    output_dir = Path(args.output_dir).resolve()
    selected = select_problem_ids(args.problem)

    prepared: list[dict[str, Any]] = []
    all_warnings: list[str] = []
    errors: list[str] = []

    for problem_id in selected:
        problem_dir = BANK_DIR / problem_id
        if not problem_dir.is_dir():
            errors.append(f"{problem_id}: 目录不存在：{problem_dir}")
            print(f"[ERROR] {errors[-1]}", file=sys.stderr)
            continue
        try:
            payload, warnings = prepare_one(
                problem_dir=problem_dir,
                public_count=args.public_count,
                default_difficulty=args.difficulty,
                confirm_constraints=args.confirm_constraints,
                reviewed_search=args.reviewed_search,
                approvals=approvals,
            )
            prepared.append(payload)
            all_warnings.extend(warnings)
            print(f"[OK] {problem_id}: 已完成转换，测试用例 {len(payload['suite_json'])} 个")
        except ImportPreparationError as exc:
            errors.append(f"{problem_id}: {exc}")
            print(f"[ERROR] {problem_id}: {exc}", file=sys.stderr)

    if errors:
        print("\n存在错误，未生成完整 SQL。请先修复以上问题。", file=sys.stderr)
        return 1

    output_dir.mkdir(parents=True, exist_ok=True)

    for payload in prepared:
        problem_output = output_dir / payload["problemId"]
        problem_output.mkdir(parents=True, exist_ok=True)
        (problem_output / "payload.json").write_text(
            json.dumps(payload, ensure_ascii=False, indent=2) + "\n",
            encoding="utf-8",
        )

    sql_lines = [
        ("-- 已确认约束的题库发布包，需在事务中导入。" if args.confirm_constraints
         else "-- REVIEW ONLY: 本文件由 prepare_problem_import.py 生成。"),
        "-- 执行前请确认题目内容、难度、PUBLIC/HIDDEN 划分、参考答案和约束均已审核。",
        "-- 使用普通 INSERT；若相同 (problem_id, problem_version) 已存在，数据库会报主键冲突。",
        "",
    ]
    for payload in prepared:
        values = [
            sql_string(payload["problemId"]),
            str(payload["problemVersion"]),
            str(payload["testVersion"]),
            sql_string(compact_json(payload["definition_json"])),
            sql_string(compact_json(payload["metadata_json"])),
            sql_string(compact_json(payload["suite_json"])),
            sql_string(compact_json(payload["reference_json"])),
        ]
        sql_lines.append(
            "INSERT INTO published_problem "
            "(problem_id, problem_version, test_version, definition_json, "
            "metadata_json, suite_json, reference_json)\nVALUES ("
            + ", ".join(values)
            + ");\n"
        )

    (output_dir / "import-problems.sql").write_text(
        "\n".join(sql_lines), encoding="utf-8"
    )

    print(f"\n完成：{len(prepared)} 道题。")
    print(f"输出目录：{output_dir}")
    print(f"SQL 预览：{output_dir / 'import-problems.sql'}")

    if all_warnings:
        print("\n提醒：")
        for warning in all_warnings:
            print(f"- {warning}")

    print("\n注意：本脚本只生成 payload 和 SQL，不会执行 SQL，也不会连接数据库。")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
