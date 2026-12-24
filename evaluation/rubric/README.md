# 16 条冻结子集评分文件包

## 文件清单

- `rubric_16_frozen.md`：四维评分量表、0—4 分锚点、扣分/封顶规则和评审流程。
- `frozen_subset_16_reference.md`：16 条冻结案例的评分关注点。
- `model_scoring_template_48.json`：16 条案例 × 3 种配置，共 48 条待评分记录。
- `README.md`：本说明。

## 放置位置

本评分包由 D 提供，已归位于 `evaluation/rubric/`，与根目录的 [evaluation/README.md](../README.md) 保持清晰分层：

- `evaluation/rubric/rubric_16_frozen.md`
- `evaluation/rubric/frozen_subset_16_reference.md`
- `evaluation/rubric/model_scoring_template_48.json`

## 固定范围

案例编号：
- CURATED：`REG-CUR-01`、`REG-CUR-02`、`REG-CUR-04`、`REG-CUR-05`、`REG-CUR-06`、`REG-CUR-07`
- CUSTOM：`REG-CUS-05`、`REG-CUS-06`、`REG-CUS-07`、`REG-CUS-08`、`REG-CUS-09`、`REG-CUS-20`
- FREE_CODE：`REG-FREE-01`、`REG-FREE-02`、`REG-FREE-03`、`REG-FREE-05`

配置：
- `BASELINE_PROMPT`
- `IMPROVED_PROMPT`
- `IMPROVED_PROMPT_WITH_EVIDENCE`

总计 16 × 3 = 48 份评分。

## 评分方法

四个维度均为 0—4 分：
- `diagnosis`
- `evidence`
- `hintAppropriateness`
- `nextAction`

单份总分满分 16。每项必须写评分理由，并能指向原始模型输出或对应证据。评分脚本要求完成记录的 `status` 为 `SCORED`。

## 当前状态说明

模板内 48 条记录均为 `NOT_EXECUTED`，各项分数为空。这是诚实的待执行状态，不是零分，也不是已完成评分。

要完成真实评分，必须先按同一批次运行三种配置，保存 48 份原始模型输出及必要证据，再逐项填写分数与理由。不得根据 Prompt 文本、预期效果或主观猜测补造分数。

## 与项目现有统计脚本的关系

项目 `evaluation/README.md` 定义教学评分字段为 `diagnosis`、`evidence`、`hintAppropriateness`、`nextAction`，并要求按三种配置统计 48 份记录；未定义及格线，`passRate` 保持 `null`。本包沿用该字段命名和状态约定。

## 归位与使用检查

1. 确认三个评分资产和本说明都在 `evaluation/rubric/` 目录，且 `python evaluation/scripts/validate_evaluation.py` 校验通过。
2. 不要把模板中的 `NOT_EXECUTED` 批量改成 `SCORED`。
3. 严禁将模拟评分混入这 48 条正式记录；如需演练评分流程，须另存到明确标注 `SIMULATED` 的独立文件（已由原 `evaluation/simulation/` 合并归口，避免双份相同模板并存）。
4. 真实评分完成后，可将填写好的批次评分文件传入 `python evaluation/scripts/summarize_results.py --model-results <评分文件.json>` 汇总均分。
