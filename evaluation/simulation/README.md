# 48 条冻结案例评分记录（未执行模板）

## 文件定位

`model-scoring-48-not-executed.json` 是 16 条冻结模型评分子集 × 3 种 Prompt 配置形成的 48 条记录模板。字段结构沿用此前提供的评分记录样例，不填造模型输出或评分。

## 覆盖范围

- 案例：6 条 CURATED、6 条 CUSTOM、4 条 FREE_CODE，共 16 条。
- 配置：`BASELINE_PROMPT`、`IMPROVED_PROMPT`、`IMPROVED_PROMPT_WITH_EVIDENCE`。
- 评分维度：`diagnosis`、`evidence`、`hintAppropriateness`、`nextAction`。
- 每个维度 0—4 分，总分 0—16 分。

## 当前状态

48 条记录全部为 `NOT_EXECUTED`；四个评分字段、`rationale`、`rawOutputRef`、`reviewer`、`batchId` 均为 `null`。

这表示尚未取得对应配置的真实模型输出并完成人工评分，不表示模型得分为 0，也不表示评测已经完成。不得将空值改成推测分数。取得真实输出后，应保存原始输出，并根据评分量表逐项填写分数与理由。

## 重要边界

- 本包只提供未执行评分记录，不包含真实模型调用结果。
- 不包含模拟评分；如需演示评分流程，应另存到明确标注 `SIMULATED` 的独立文件，不能混入这 48 条正式记录。
- 本文件为评分数据模板，不替代仓库中冻结回归案例的完整断言、版本和评分规则。
- 尚未对接仓库统计脚本或执行项目级 schema 校验；合并前应与仓库当前 `evaluation` 文件及统计脚本核对。
