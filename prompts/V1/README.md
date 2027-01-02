# Prompt V1 第一轮改进版

## 文件
- `question_extraction_v1.md`：增加字段出处、待确认问题、Schema 白名单和模型建议标记。
- `tutoring_v1.md`：增加证据版本关联、期望来源核对、授权和预算约束。
- [第 1 轮迭代记录](../iteration-records/ITER-01_V0-to-V1.md)：第一轮修改理由及 20 个开发案例记录表。

## 上传位置
建议放在仓库 `prompts/V1/`，与 `prompts/V0/` 并列，保留 V0 不覆盖。

## 重要状态说明
本目录保存 V1 设计稿；后端实际加载的运行版提示词位于 `prompts/extraction/v1.md` 与 `prompts/tutor/v1.md`。20 个开发案例的 V0/V1 实测结果（批次 `dev-20261229`，`deepseek-flash`）与逐条评分已记录于 [ITER-01_V0-to-V1.md](../iteration-records/ITER-01_V0-to-V1.md) 和 [prompt-comparison-score-sheet.md](../scoring/prompt-comparison-score-sheet.md)。

## 对照实验控制
执行 V0 与 V1 对照时，尽可能固定模型版本、系统上下文、接口权限、工具可用性、温度（若接口提供）和预算。每个案例使用相同输入，完整保存两版输出。冻结验收集不得用于反复调参。
