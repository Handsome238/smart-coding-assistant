"""校验开发案例、冻结回归定义、Java 样本及 API 文档示例。"""

import argparse
import hashlib
import json
import re
import sys
from collections import Counter
from pathlib import Path


EVALUATION = Path(__file__).resolve().parents[1]
ROOT = EVALUATION.parent
DEV = EVALUATION / "cases/dev/dev-cases.json"
FROZEN = EVALUATION / "cases/regression/frozen-regression-60.json"
JAVA = EVALUATION / "fixtures/java"
MANIFEST = JAVA / "manifest.json"
RUBRIC_TEMPLATE = EVALUATION / "rubric/model_scoring_template_48.json"
API = ROOT / "docs/api.md"

DIMENSIONS = ("diagnosis", "evidence", "hintAppropriateness", "nextAction")

GROUPS = {
    "CURATED": 16, "CUSTOM": 20, "FREE_CODE": 8,
    "COUNTEREXAMPLE_AND_TRACE": 8, "EXCEPTION_AND_AUTH": 8,
}
PREFIXES = dict(zip(GROUPS, ("CUR", "CUS", "FREE", "CT", "SEC")))
SUBSET = {"CURATED": 6, "CUSTOM": 6, "FREE_CODE": 4}
CONFIGS = ["BASELINE_PROMPT", "IMPROVED_PROMPT", "IMPROVED_PROMPT_WITH_EVIDENCE"]
LAYERS = ("BACKEND_CONTRACT", "RUNNER_SANDBOX", "MODEL_LIVE", "FRONTEND_E2E")
FIXTURE_COUNTS = {"MAIN": 7, "COUNTEREXAMPLE": 9, "CASE": 4, "TRACE": 5}
EXAMPLES = {
    "s-101": "counterexample/binary-search-01/bug-left-mid-loop/Solution.java",
    "s-custom-101": "cases/subarray-count-bug/Solution.java",
    "s-free-101": "main/normal-square/Main.java",
}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def nonempty(value):
    return isinstance(value, str) and bool(value.strip())


def check_list(value, name, minimum=1):
    require(isinstance(value, list) and all(map(nonempty, value))
            and len(set(value)) >= minimum, f"{name} 需要至少 {minimum} 个不同的非空字符串")


def check_rows(rows, ids, fields):
    require(isinstance(rows, list) and len(rows) == len(ids), f"应为 {len(ids)} 条案例的数组")
    seen = set()
    for index, row in enumerate(rows, 1):
        require(isinstance(row, dict), f"第 {index} 条必须是对象")
        key = row.get("caseId")
        require(nonempty(key) and key in ids, f"第 {index} 条 caseId 非法 {key!r}")
        require(key not in seen, f"{key} 编号重复")
        seen.add(key)
        missing = set(fields.split()) - row.keys()
        require(not missing, f"{key} 缺少字段 {sorted(missing)}")
        source = row["sourceType"]
        require(nonempty(source) and source in SUBSET, f"{key} sourceType 非法")
        require(nonempty(row["expectedBehavior"]), f"{key} 缺少预期行为")
        ref = row["fixtureRef"]
        if ref is not None:
            require(nonempty(ref) and not Path(ref).is_absolute(), f"{key} fixtureRef 应为仓库相对路径")
            path = (ROOT / ref).resolve()
            require(ROOT in path.parents and path.is_file(), f"{key} fixtureRef 文件不存在或越界 {ref}")
        yield key, row


def validate_dev():
    rows = json.loads(DEV.read_text(encoding="utf-8"))
    ids = {f"DEV-{i:02d}" for i in range(1, 21)}
    fields = ("set category sourceType entryMode title description expectedSource "
              "expectedBehavior focusPoints fixtureRef status")
    for key, row in check_rows(rows, ids, fields):
        require(row["set"] == "DEVELOPMENT" and row["status"] == "NOT_EXECUTED",
                f"{key} set 或 status 非法")
        require(nonempty(row["title"]) and nonempty(row["description"]), f"{key} 标题或场景为空")
        require(row["category"] in ("EXTRACTION", "TUTORING"), f"{key} category 非法")
        source = row["sourceType"]
        mode = row["entryMode"]
        require(mode in ("JAVA_METHOD", "JAVA_MAIN") or
                (mode == "EXPLAIN_ONLY" and source == "FREE_CODE"), f"{key} entryMode 非法")
        allowed = {"CUSTOM": ("USER", "MODEL_SUGGESTED", None),
                   "CURATED": ("REVIEWED_REFERENCE", None), "FREE_CODE": (None,)}
        require(row["expectedSource"] in allowed[source], f"{key} expectedSource 非法")
        check_list(row["focusPoints"], f"{key} focusPoints")
    return rows


def validate_frozen():
    data = json.loads(FROZEN.read_text(encoding="utf-8"))
    require(isinstance(data, dict) and data.get("schemaVersion") == "1.0"
            and data.get("frozenSetName") == FROZEN.stem, "冻结集名称或 schemaVersion 非法")
    require(data.get("modelEvalConfigs") == CONFIGS, "模型配置与约定不符")
    target = {"total": 60, "byGroup": GROUPS, "modelEvalSubset": 16,
              "modelEvalByGroup": SUBSET, "modelRatings": 48}
    require(data.get("summaryTarget") == target, "summaryTarget 与冻结目标不符")
    ids = {f"REG-{PREFIXES[group]}-{i:02d}": group
           for group, count in GROUPS.items() for i in range(1, count + 1)}
    fields = ("group inModelEvalSubset sourceType apiChapters verificationLayer "
              "automatedTestRef fixtureRef expectedBehavior assertions")
    subset = Counter()
    rows = data.get("cases")
    for key, row in check_rows(rows, ids, fields):
        group = row["group"]
        require(group == ids[key], f"{key} 分组应为 {ids[key]}")
        require(group not in SUBSET or row["sourceType"] == group, f"{key} 来源与分组不符")
        require(isinstance(row["inModelEvalSubset"], bool), f"{key} 子集标记必须为布尔值")
        if row["inModelEvalSubset"]:
            subset[group] += 1
        require(row["verificationLayer"] in LAYERS, f"{key} verificationLayer 非法")
        ref = row["automatedTestRef"]
        require(ref is None or nonempty(ref), f"{key} automatedTestRef 非法")
        check_list(row["apiChapters"], f"{key} apiChapters")
        check_list(row["assertions"], f"{key} assertions", 2)
        require(not {"status", "result", "actualResult", "passed", "scores"} & row.keys(),
                f"{key} 冻结定义不得写入执行结果")
    require(subset == SUBSET, f"模型子集分布错误 {dict(subset)}，应为 {SUBSET}")
    return rows


def validate_rubric_template(frozen_rows):
    rows = json.loads(RUBRIC_TEMPLATE.read_text(encoding="utf-8"))
    subset = {row["caseId"] for row in frozen_rows if row["inModelEvalSubset"]}
    expected_pairs = {(case_id, cfg) for case_id in subset for cfg in CONFIGS}
    require(isinstance(rows, list) and len(rows) == len(expected_pairs),
            f"评分模板应为 {len(expected_pairs)} 条记录的数组")
    seen = set()
    for index, row in enumerate(rows, 1):
        require(isinstance(row, dict), f"评分模板第 {index} 条必须是对象")
        case_id, cfg = row.get("caseId"), row.get("config")
        require((case_id, cfg) in expected_pairs, f"评分模板第 {index} 条 caseId/config 非法 {(case_id, cfg)!r}")
        require((case_id, cfg) not in seen, f"评分模板重复记录 {(case_id, cfg)!r}")
        seen.add((case_id, cfg))
        status = row.get("status")
        require(status in ("NOT_EXECUTED", "SCORED", "SKIPPED", "BLOCKED"),
                f"评分模板 {case_id}/{cfg} status 非法 {status!r}")
        scores = row.get("scores")
        require(isinstance(scores, dict) and set(scores) == set(DIMENSIONS),
                f"评分模板 {case_id}/{cfg} scores 必须包含四项维度")
        if status == "NOT_EXECUTED":
            require(all(value is None for value in scores.values()),
                    f"评分模板 {case_id}/{cfg} 未执行时四项分数应为 null")
    require(seen == expected_pairs, "评分模板未完整覆盖 16×3 组合")
    return rows


def objects(value):
    if isinstance(value, dict):
        yield value
        for child in value.values():
            yield from objects(child)
    elif isinstance(value, list):
        for child in value:
            yield from objects(child)


def code_hash(source):
    normalized = source.replace("\r\n", "\n").replace("\r", "\n")
    return hashlib.sha256(normalized.encode("utf-8")).hexdigest()


def check_fixture_entry(row):
    key = row["fixtureId"]
    spec, sample = row.get("entrySpec"), row.get("sampleInput")
    require(isinstance(spec, dict) and isinstance(sample, dict),
            f"{key} entrySpec 和 sampleInput 必须是对象")
    if row["category"] == "MAIN":
        require(spec == {"mode": "JAVA_MAIN", "className": "Main", "methodName": "main",
                         "parameters": [{"name": "args", "type": "String[]"}], "returnType": "void"},
                f"{key} Main 入口非法")
        require(set(sample) == {"stdin"} and isinstance(sample["stdin"], str), f"{key} stdin 非法")
        return

    require(spec.get("mode") == "JAVA_METHOD" and spec.get("className") == "Solution"
            and nonempty(spec.get("methodName")) and nonempty(spec.get("returnType")),
            f"{key} 方法入口非法")
    params = spec.get("parameters")
    require(isinstance(params, list) and all(
        isinstance(p, dict) and nonempty(p.get("name")) and nonempty(p.get("type")) for p in params
    ), f"{key} parameters 非法")
    require(len(params) == len(sample) and {p["name"] for p in params} == set(sample),
            f"{key} 具名输入与入口参数不一致")


def validate_fixtures(doc_hashes, cases):
    data = json.loads(MANIFEST.read_text(encoding="utf-8"))
    require(isinstance(data, dict) and data.get("schemaVersion") == "1.0",
            "Java 样本 schemaVersion 非法")
    rows = data.get("fixtures")
    require(isinstance(rows, list) and len(rows) == 25, "fixtures 应为 25 项的数组")
    ids = set()
    by_path = {}
    counts = Counter()
    for index, row in enumerate(rows, 1):
        require(isinstance(row, dict), f"第 {index} 份样本必须是对象")
        key = row.get("fixtureId")
        require(nonempty(key) and key not in ids, f"第 {index} 份样本 fixtureId 非法或重复 {key!r}")
        ids.add(key)
        category = row.get("category")
        require(nonempty(category) and category in FIXTURE_COUNTS, f"{key} category 非法")
        counts[category] += 1
        folder = "cases" if category == "CASE" else category.lower()
        filename = "Main.java" if category == "MAIN" else "Solution.java"
        ref = row.get("path")
        require(nonempty(ref) and ref not in by_path, f"{key} path 非法或重复 {ref!r}")
        path = (ROOT / ref).resolve()
        require(JAVA / folder in path.parents and path.name == filename
                and path.relative_to(ROOT).as_posix() == ref and path.is_file(),
                f"{key} 样本路径非法或文件不存在 {ref}")
        by_path[ref] = row

        should_compile = path != JAVA / "main/compile-error/Main.java"
        require(row.get("expectCompileSuccess") is should_compile,
                f"{key} expectCompileSuccess 与样本不符")
        require(nonempty(row.get("expectedOutcome")) and nonempty(row.get("expectedNote")),
                f"{key} 缺少预期结果或说明")
        check_fixture_entry(row)
        source = path.read_text(encoding="utf-8")
        require(not source.startswith("\ufeff"), f"{key} 源码含 UTF-8 BOM")
        digest = code_hash(source)
        require(digest == row.get("codeHash"), f"{key} codeHash 不符，实算 SHA-256={digest}")

    require(counts == FIXTURE_COUNTS, f"Java 样本分类数量错误 {dict(counts)}")
    for submission, relative in EXAMPLES.items():
        ref = (JAVA / relative).relative_to(ROOT).as_posix()
        require(ref in by_path and by_path[ref]["codeHash"] == doc_hashes.get(submission),
                f"{ref} 缺失或与 docs/api.md 的 {submission} 源码及哈希不一致")
    for case in cases:
        ref = case["fixtureRef"]
        if ref is not None:
            require(ref in by_path, f"{case['caseId']} fixtureRef 未在清单登记 {ref}")
            if "entryMode" in case:
                require(case["entryMode"] == by_path[ref]["entrySpec"]["mode"],
                        f"{case['caseId']} 入口与样本不一致")
    return rows


def inspect_docs():
    doc = API.read_text(encoding="utf-8")
    blocks = re.compile(r"^ {0,3}```[ \t]*(json|java)[ \t]*\n(.*?)(?:^ {0,3}```[ \t]*$|\Z)",
                        re.MULTILINE | re.DOTALL | re.IGNORECASE)
    issues = []
    hashes = {key: [] for key in EXAMPLES}
    paired = set()
    sources = {}
    total = parsed = 0
    for match in blocks.finditer(doc):
        language, body = match.groups()
        line = doc.count("\n", 0, match.start()) + 1
        if match.end(2) == len(doc):
            issues.append(f"L{line} {language} 代码块未闭合")
        if language.lower() == "java":
            # 第 10 章单列二分源码，保留围栏前的末尾换行。
            if "s-101" in doc[:match.start()].rstrip().split("\n")[-1]:
                sources["s-101"] = code_hash(body)
            continue
        total += 1
        try:
            value = json.loads(body)
        except json.JSONDecodeError as exc:
            issues.append(f"JSON 块 L{line} 解析失败，L{line + exc.lineno} 列 {exc.colno} {exc.msg}")
            continue
        parsed += 1
        for obj in objects(value):
            key = obj.get("submissionId")
            if key not in EXAMPLES or "codeHash" not in obj:
                continue
            declared = obj["codeHash"]
            hashes[key].append((line, declared))
            if "source" in obj or "sourceCode" in obj:
                source = obj.get("source", obj.get("sourceCode"))
                if not isinstance(source, str):
                    issues.append(f"L{line} {key} 源码必须是字符串")
                    continue
                if "source" in obj:
                    paired.add(key)
                actual = code_hash(source)
                sources.setdefault(key, actual)
                if actual != declared:
                    issues.append(f"L{line} {key} 同块 codeHash={declared}，实算 SHA-256={actual}")

    for key in EXAMPLES:
        if key not in paired:
            issues.append(f"{key} 缺少同时含 source 和 codeHash 的 JSON 示例")
        if key in sources:
            for line, declared in hashes[key]:
                if declared != sources[key] and not any(
                        msg.startswith(f"L{line} {key} 同块") for msg in issues):
                    issues.append(f"L{line} {key} 引用 codeHash={declared}，源码 SHA-256={sources[key]}")
    checked = {key: sources[key] for key in EXAMPLES if key in sources and hashes[key]
               and all(digest == sources[key] for _, digest in hashes[key])}
    print(f"docs/api.md 巡检  JSON 解析 {parsed}/{total}，同块 source/codeHash {len(paired)}/3，"
          f"源码与引用哈希一致 {len(checked)}/3（{', '.join(checked)}）")
    if "s-101" not in paired and "s-101" in checked:
        print(f"  s-101 按第 10 章 Java 源码跨块复核，{len(hashes['s-101'])} 处 codeHash 一致")
    for issue in issues:
        print(f"  [文档] {issue}")
    return not issues, checked


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--strict-docs", action="store_true", help="文档巡检存在问题时也返回非零退出码")
    args = parser.parse_args()
    failed = False
    cases = []
    for path, validate in ((DEV, validate_dev), (FROZEN, validate_frozen)):
        try:
            rows = validate()
        except (OSError, ValueError) as exc:
            print(f"[失败] {path.name} {exc}", file=sys.stderr)
            failed = True
            continue
        cases.extend(rows)
        if path == DEV:
            print(f"[通过] 开发案例 {len(rows)} 条")
        else:
            print(f"[通过] 冻结回归 {len(rows)} 条（{'/'.join(map(str, GROUPS.values()))}）")
            print(f"[通过] 模型子集 {sum(SUBSET.values())} 条（{'/'.join(map(str, SUBSET.values()))}），"
                  f"{len(CONFIGS)} 种配置共 48 份计划评分")
    try:
        docs_ok, doc_hashes = inspect_docs()
    except (OSError, ValueError) as exc:
        print(f"[文档] docs/api.md 巡检失败 {exc}", file=sys.stderr)
        docs_ok, doc_hashes = False, {}
    try:
        fixtures = validate_fixtures(doc_hashes, cases)
        print(f"[通过] Java 样本 {len(fixtures)} 份，SHA-256 全部一致，"
              f"与 docs/api.md 对照 {len(EXAMPLES)}/{len(EXAMPLES)}，案例引用有效")
    except (OSError, ValueError) as exc:
        print(f"[失败] {MANIFEST.name} {exc}", file=sys.stderr)
        failed = True
    frozen_rows = [c for c in cases if "inModelEvalSubset" in c]
    if frozen_rows:
        try:
            template_rows = validate_rubric_template(frozen_rows)
            print(f"[通过] 评分模板 {len(template_rows)} 份（16×3），与冻结模型子集及四维量表一致")
        except (OSError, ValueError) as exc:
            print(f"[失败] {RUBRIC_TEMPLATE.name} {exc}", file=sys.stderr)
            failed = True
    return int(failed or (args.strict_docs and not docs_ok))


if __name__ == "__main__":
    sys.exit(main())
