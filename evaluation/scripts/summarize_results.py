"""汇总 Surefire 与独立评测记录，只输出计数和统计值。"""

import argparse
import json
import math
import sys
import xml.etree.ElementTree as ET
from collections import Counter, defaultdict
from pathlib import Path
from statistics import mean

# 复用校验规则，避免在 scripts 下生成字节码文件。
sys.dont_write_bytecode = True
from validate_evaluation import CONFIGS, EVALUATION, GROUPS, ROOT, nonempty, require, validate_frozen


DIMENSIONS = ("diagnosis", "evidence", "hintAppropriateness", "nextAction")
STRATEGIES = ("FIXED_BOUNDARY", "RANDOM", "CONSTRAINED_SHRINK")
TRACE_KINDS = ("SOURCE_LINE", "VARIABLE", "ARRAY", "STACK_FRAME", "RETURN",
               "EXCEPTION", "TRUNCATION", "UNSUPPORTED")


def rate(part, total):
    return round(part / total, 6) if total else None


def progress(total, executed):
    return {"total": total, "executed": executed,
            "notExecuted": total - executed if total is not None else None, "passRate": None}


def engineering():
    def summary(counts):
        executed = counts["passed"] + counts["failed"] + counts["errors"]
        return {"reports": counts["reports"], "total": executed + counts["skipped"],
                "executed": executed, "passed": counts["passed"], "failed": counts["failed"],
                "errors": counts["errors"], "skipped": counts["skipped"],
                "passRate": rate(counts["passed"], executed)}

    modules = {}
    total = Counter()
    for module in ("backend", "runner-java"):
        counts = Counter()
        folder = ROOT / module / "target/surefire-reports"
        for path in sorted(folder.glob("TEST-*.xml")):
            counts["reports"] += 1
            for case in ET.parse(path).iter("testcase"):
                if case.find("skipped") is not None:
                    counts["skipped"] += 1
                elif case.find("error") is not None:
                    counts["errors"] += 1
                elif case.find("failure") is not None:
                    counts["failed"] += 1
                else:
                    counts["passed"] += 1
        modules[module] = summary(counts)
        total.update(counts)
    return {"modules": modules, "total": summary(total)}


def records(path, statuses):
    """只取首轮已完成记录。专项清单的数量取自实际提供的文件。"""
    if path is None:
        return [], None
    data = json.loads(path.read_text(encoding="utf-8"))
    require(isinstance(data, list), f"{path.name} 顶层应为记录数组")
    rows = []
    total = 0
    for index, row in enumerate(data, 1):
        where = f"{path.name} 第 {index} 条"
        require(isinstance(row, dict), f"{where} 应为对象")
        require(isinstance(row.get("deferred", False), bool), f"{where} deferred 应为布尔值")
        status = row.get("status")
        if row.get("deferred") or status == "DEFERRED":
            continue
        total += 1
        if status in ("NOT_EXECUTED", "SKIPPED", "BLOCKED"):
            continue
        require(status in statuses, f"{where} status 非法或缺失")
        rows.append((where, row))
    return rows, total


def regression(path, cases):
    groups = {c["caseId"]: c["group"] for c in cases}
    results = {}
    rows, _ = records(path, ("PASSED", "FAILED"))
    for where, row in rows:
        key = row.get("caseId")
        require(nonempty(key) and key in groups, f"{where} 不属于冻结集")
        require(key not in results, f"{where} 重复记录 {key}")
        results[key] = row["status"]

    def summary(total, group=None):
        selected = [s for k, s in results.items() if group is None or groups[k] == group]
        executed = len(selected)
        passed = selected.count("PASSED")
        return {**progress(total, executed), "passed": passed, "failed": executed - passed,
                "passRate": rate(passed, executed)}

    return {**summary(len(groups)), "byGroup": {g: summary(n, g) for g, n in GROUPS.items()},
            "failedCaseIds": sorted(k for k, s in results.items() if s == "FAILED")}


def model_evaluation(path, cases):
    subset = {c["caseId"] for c in cases if c["inModelEvalSubset"]}
    ratings = {config: {} for config in CONFIGS}
    rows, _ = records(path, ("SCORED",))
    for where, row in rows:
        key, config = row.get("caseId"), row.get("config")
        require(nonempty(key) and key in subset and config in CONFIGS, f"{where} 评分案例或配置非法")
        require(key not in ratings[config], f"{where} 重复评分 {key} / {config}")
        scores = row.get("scores")
        require(isinstance(scores, dict) and set(scores) == set(DIMENSIONS)
                and all(type(n) in (int, float) and math.isfinite(n) and n >= 0
                        for n in scores.values()), f"{where} 需要四项非负有限评分")
        ratings[config][key] = scores

    by_config = {}
    for config, group in ratings.items():
        means = {d: round(mean(s[d] for s in group.values()), 4) if group else None
                 for d in DIMENSIONS}
        by_config[config] = {**progress(len(subset), len(group)), "meanScores": means}
    return {**progress(len(subset) * len(CONFIGS), len(rows)),
            "fullyScoredCases": len(subset.intersection(*ratings.values())), "byConfig": by_config}


def counterexamples(path):
    rows, total = records(path, ("COMPLETED",))
    settings = {}
    seen = set()
    counts = {s: Counter() for s in STRATEGIES}
    for where, row in rows:
        def number(name):
            value = row.get(name)
            require(type(value) is int and value >= 0, f"{where} {name} 应为非负整数")
            return value

        program = (row.get("problemId"), row.get("programId"))
        strategy, seed = row.get("strategy"), row.get("seed")
        require(all(map(nonempty, program)) and strategy in STRATEGIES, f"{where} 题目、程序或策略无效")
        require((program, strategy) not in seen, f"{where} 同一程序与策略重复")
        seen.add((program, strategy))
        budget = number("budgetMs")
        require(nonempty(seed) and seed.isascii() and seed.isdigit() and int(seed) < 2**64
                and budget > 0, f"{where} seed 或 budgetMs 非法")
        require(settings.setdefault(program, (seed, budget)) == (seed, budget),
                f"{where} 各策略需固定相同种子和预算")
        stats = counts[strategy]
        stats["tested"] += 1
        stats["durationMs"] += number("durationMs")
        require(isinstance(row.get("found"), bool), f"{where} found 应为布尔值")
        if not row["found"]:
            continue
        stats["found"] += 1
        require(isinstance(row.get("validInput"), bool) and isinstance(row.get("sameFailure"), bool),
                f"{where} 需记录输入合法性与失败类别是否一致")
        stats["legal"] += row["validInput"]
        confirmed = number("confirmations") >= 2 and row["sameFailure"]
        stats["reproduced"] += confirmed
        if not (row["validInput"] and confirmed):
            continue
        stats["detected"] += 1
        if strategy == "CONSTRAINED_SHRINK":
            before, after = number("beforeSize"), number("afterSize")
            stats["beforeSize"] += before
            stats["afterSize"] += after
            stats["reduced"] += after < before

    results = {}
    for strategy, stats in counts.items():
        results[strategy] = {
            **{k: stats[k] for k in ("tested", "found", "legal", "reproduced", "detected")},
            "detectionRate": rate(stats["detected"], stats["tested"]),
            "durationMs": stats["durationMs"] if stats["tested"] else None,
        }
        if strategy == "CONSTRAINED_SHRINK" and stats["detected"]:
            results[strategy].update({k: stats[k] for k in ("beforeSize", "afterSize", "reduced")})
    return {**progress(total, len(rows)), "programs": len(settings), "byStrategy": results}


def trace_checks(path):
    rows, total = records(path, ("CHECKED",))
    seen = set()
    checks = defaultdict(list)
    for where, row in rows:
        key, kind, matched = row.get("checkId"), row.get("kind"), row.get("matched")
        require(nonempty(key) and key not in seen, f"{where} 缺少 checkId 或编号重复")
        require(kind in TRACE_KINDS and isinstance(matched, bool), f"{where} kind 或 matched 非法")
        seen.add(key)
        checks[kind].append(matched)

    def summary(values):
        return {"checked": len(values), "matched": sum(values),
                "accuracy": rate(sum(values), len(values))}

    return {**progress(total, len(rows)), **summary([v for group in checks.values() for v in group]),
            "byKind": {k: summary(checks[k]) for k in TRACE_KINDS if k in checks}}


def markdown(report):
    def percent(value):
        return f"{value:.2%}" if value is not None else "—"

    def table(headers, rows):
        lines.append("| " + " | ".join(headers) + " |")
        lines.append("|" + "---|" * len(headers))
        for row in rows:
            lines.append("| " + " | ".join("—" if v is None else str(v) for v in row) + " |")
        lines.append("")

    eng, reg, model = report["engineering"], report["regression"], report["modelEvaluation"]
    lines = ["# 评测汇总", "", "通过率只计已执行项。无分母或未提供的数据以“—”表示。", "",
             "## 1 工程单测与协议测试", ""]
    table(["模块", "报告", "已执行", "通过", "失败", "错误", "跳过", "通过率"],
          [(k, v["reports"], v["executed"], v["passed"], v["failed"], v["errors"], v["skipped"],
            percent(v["passRate"])) for k, v in {**eng["modules"], "合计": eng["total"]}.items()])
    lines.extend(["## 2 冻结功能回归", ""])
    table(["分组", "计划", "已执行", "未执行", "通过", "失败", "通过率"],
          [(k, v["total"], v["executed"], v["notExecuted"], v["passed"], v["failed"],
            percent(v["passRate"])) for k, v in {**reg["byGroup"], "合计": reg}.items()])
    if reg["failedCaseIds"]:
        lines.extend(["失败案例 " + "、".join(reg["failedCaseIds"]), ""])
    lines.extend(["## 3 教学评分", "",
                  f"已评分 {model['executed']}/{model['total']} 份，未评分 {model['notExecuted']} 份，"
                  f"三种配置均已评分的案例有 {model['fullyScoredCases']} 条。下表列出各维度均分。", ""])
    table(["配置", "已评分", "未评分", "诊断正确", "证据对应", "提示适量", "下一步可执行"],
          [(k, v["executed"], v["notExecuted"], *v["meanScores"].values())
           for k, v in model["byConfig"].items()])
    search, trace = report["specialized"]["counterexamples"], report["specialized"]["trace"]
    lines.extend(["## 4 反例搜索与真实回放专项", ""])
    table(["专项", "已执行", "未执行"],
          [(name, item["executed"], item["notExecuted"])
           for name, item in (("反例实验", search), ("回放核对点", trace))])
    if search["total"] is None or trace["total"] is None:
        lines.extend(["未提供清单的专项无法推算未执行数。", ""])
    if search["executed"]:
        table(["策略", "程序", "找到", "合法", "同类复现", "检出", "检出率", "总耗时 ms"],
              [(k, v["tested"], v["found"], v["legal"], v["reproduced"], v["detected"],
                percent(v["detectionRate"]), v["durationMs"]) for k, v in search["byStrategy"].items()])
        shrink = search["byStrategy"]["CONSTRAINED_SHRINK"]
        if shrink["detected"]:
            lines.extend([f"约束策略检出后有 {shrink['reduced']} 例缩小，"
                          f"总规模从 {shrink['beforeSize']} 变为 {shrink['afterSize']}。", ""])
    if trace["executed"]:
        table(["核对项", "已核对", "一致", "一致率"],
              [(k, v["checked"], v["matched"], percent(v["accuracy"]))
               for k, v in {**trace["byKind"], "合计": trace}.items()])
    return "\n".join(lines)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output-dir", type=Path, default=EVALUATION / "results")
    parser.add_argument("--regression-results", type=Path)
    parser.add_argument("--model-results", type=Path)
    parser.add_argument("--counterexample-results", type=Path)
    parser.add_argument("--trace-results", type=Path)
    args = parser.parse_args()
    try:
        cases = validate_frozen()
        report = {
            "engineering": engineering(),
            "regression": regression(args.regression_results, cases),
            "modelEvaluation": model_evaluation(args.model_results, cases),
            "specialized": {
                "counterexamples": counterexamples(args.counterexample_results),
                "trace": trace_checks(args.trace_results),
            },
        }
        data = json.dumps(report, indent=2, ensure_ascii=False, allow_nan=False) + "\n"
        document = markdown(report)
        args.output_dir.mkdir(parents=True, exist_ok=True)
        for name, content in (("summary.json", data), ("summary.md", document)):
            (args.output_dir / name).write_bytes(content.encode("utf-8"))
    except (OSError, ValueError, OverflowError, ET.ParseError) as exc:
        parser.error(str(exc))
    print(f"已生成 {args.output_dir / 'summary.json'} 和 summary.md")


if __name__ == "__main__":
    main()
