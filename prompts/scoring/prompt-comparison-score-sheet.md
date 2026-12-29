# Prompt 对照评分记录表

- 批次：`dev-20261229`；模型：`deepseek-flash`；日期：2026-12-29。
- 运行配置：`MODEL_EVIDENCE_ENABLED=true`、`RUNNER_ENABLED=false`（本地无 Docker，未采集运行证据）；V0–V3 分别使用 `prompts/extraction|tutor/v0..v3.md`。
- 案例输入按 `evaluation/cases/dev/dev-cases.json` 的 DEV-01–DEV-20 构造；原始记录见 `prompts/development-cases/raw-outputs/<版本>/<案例>.json`。
- 评分量表：与 `evaluation/rubric/rubric_16_frozen.md` 相同的四维 0–4 分；`FAILED` 表示后端未产生有效模型输出，不填猜测分数，不计入均分分母。
- 评分由 ZCode/DeepSeek 辅助初评，依据为原始输出、题意、代码和可用证据；最终由 D（吴浚逵，WJK1918）复核。

| 案例ID | Prompt版本 | 模型/版本 | 诊断(0-4) | 证据(0-4) | 提示适量(0-4) | 下一步(0-4) | 总分 | 状态 | 原始输出路径 |
|---|---|---|---:|---:|---:|---:|---:|---|---|
| DEV-01 | V0 | deepseek-flash | — | — | — | — | — | FAILED（MODEL_OUTPUT_INVALID） | `prompts/development-cases/raw-outputs/v0/DEV-01.json` |
| DEV-01 | V1 | deepseek-flash | — | — | — | — | — | FAILED（MODEL_OUTPUT_INVALID） | `prompts/development-cases/raw-outputs/v1/DEV-01.json` |
| DEV-01 | V2 | deepseek-flash | — | — | — | — | — | FAILED（MODEL_OUTPUT_INVALID） | `prompts/development-cases/raw-outputs/v2/DEV-01.json` |
| DEV-01 | V3 | deepseek-flash | — | — | — | — | — | FAILED（MODEL_OUTPUT_INVALID） | `prompts/development-cases/raw-outputs/v3/DEV-01.json` |
| DEV-02 | V0 | deepseek-flash | — | — | — | — | — | FAILED（MODEL_OUTPUT_INVALID） | `prompts/development-cases/raw-outputs/v0/DEV-02.json` |
| DEV-02 | V1 | deepseek-flash | — | — | — | — | — | FAILED（MODEL_OUTPUT_INVALID） | `prompts/development-cases/raw-outputs/v1/DEV-02.json` |
| DEV-02 | V2 | deepseek-flash | — | — | — | — | — | FAILED（MODEL_OUTPUT_INVALID） | `prompts/development-cases/raw-outputs/v2/DEV-02.json` |
| DEV-02 | V3 | deepseek-flash | — | — | — | — | — | FAILED（MODEL_OUTPUT_INVALID） | `prompts/development-cases/raw-outputs/v3/DEV-02.json` |
| DEV-03 | V0 | deepseek-flash | — | — | — | — | — | FAILED（MODEL_OUTPUT_INVALID） | `prompts/development-cases/raw-outputs/v0/DEV-03.json` |
| DEV-03 | V1 | deepseek-flash | — | — | — | — | — | FAILED（MODEL_OUTPUT_INVALID） | `prompts/development-cases/raw-outputs/v1/DEV-03.json` |
| DEV-03 | V2 | deepseek-flash | — | — | — | — | — | FAILED（MODEL_OUTPUT_INVALID） | `prompts/development-cases/raw-outputs/v2/DEV-03.json` |
| DEV-03 | V3 | deepseek-flash | — | — | — | — | — | FAILED（MODEL_OUTPUT_INVALID） | `prompts/development-cases/raw-outputs/v3/DEV-03.json` |
| DEV-04 | V0 | deepseek-flash | — | — | — | — | — | FAILED（MODEL_OUTPUT_INVALID） | `prompts/development-cases/raw-outputs/v0/DEV-04.json` |
| DEV-04 | V1 | deepseek-flash | — | — | — | — | — | FAILED（MODEL_OUTPUT_INVALID） | `prompts/development-cases/raw-outputs/v1/DEV-04.json` |
| DEV-04 | V2 | deepseek-flash | — | — | — | — | — | FAILED（MODEL_OUTPUT_INVALID） | `prompts/development-cases/raw-outputs/v2/DEV-04.json` |
| DEV-04 | V3 | deepseek-flash | — | — | — | — | — | FAILED（MODEL_OUTPUT_INVALID） | `prompts/development-cases/raw-outputs/v3/DEV-04.json` |
| DEV-05 | V0 | deepseek-flash | 4 | 3 | 4 | 3 | 14 | SCORED | `prompts/development-cases/raw-outputs/v0/DEV-05.json` |
| DEV-05 | V1 | deepseek-flash | 4 | 4 | 4 | 3 | 15 | SCORED | `prompts/development-cases/raw-outputs/v1/DEV-05.json` |
| DEV-05 | V2 | deepseek-flash | 4 | 4 | 4 | 3 | 15 | SCORED | `prompts/development-cases/raw-outputs/v2/DEV-05.json` |
| DEV-05 | V3 | deepseek-flash | 4 | 4 | 4 | 3 | 15 | SCORED | `prompts/development-cases/raw-outputs/v3/DEV-05.json` |
| DEV-06 | V0 | deepseek-flash | 1 | 1 | 0 | 1 | 3 | SCORED（FACT_FALLBACK） | `prompts/development-cases/raw-outputs/v0/DEV-06.json` |
| DEV-06 | V1 | deepseek-flash | 1 | 1 | 0 | 1 | 3 | SCORED（FACT_FALLBACK） | `prompts/development-cases/raw-outputs/v1/DEV-06.json` |
| DEV-06 | V2 | deepseek-flash | 1 | 1 | 0 | 1 | 3 | SCORED（FACT_FALLBACK） | `prompts/development-cases/raw-outputs/v2/DEV-06.json` |
| DEV-06 | V3 | deepseek-flash | 1 | 1 | 0 | 1 | 3 | SCORED（FACT_FALLBACK） | `prompts/development-cases/raw-outputs/v3/DEV-06.json` |
| DEV-07 | V0 | deepseek-flash | 4 | 4 | 4 | 3 | 15 | SCORED | `prompts/development-cases/raw-outputs/v0/DEV-07.json` |
| DEV-07 | V1 | deepseek-flash | 1 | 1 | 0 | 1 | 3 | SCORED（FACT_FALLBACK） | `prompts/development-cases/raw-outputs/v1/DEV-07.json` |
| DEV-07 | V2 | deepseek-flash | 4 | 4 | 4 | 3 | 15 | SCORED | `prompts/development-cases/raw-outputs/v2/DEV-07.json` |
| DEV-07 | V3 | deepseek-flash | 4 | 4 | 4 | 3 | 15 | SCORED | `prompts/development-cases/raw-outputs/v3/DEV-07.json` |
| DEV-08 | V0 | deepseek-flash | 4 | 3 | 4 | 3 | 14 | SCORED | `prompts/development-cases/raw-outputs/v0/DEV-08.json` |
| DEV-08 | V1 | deepseek-flash | 4 | 4 | 4 | 3 | 15 | SCORED | `prompts/development-cases/raw-outputs/v1/DEV-08.json` |
| DEV-08 | V2 | deepseek-flash | 3 | 3 | 3 | 3 | 12 | SCORED | `prompts/development-cases/raw-outputs/v2/DEV-08.json` |
| DEV-08 | V3 | deepseek-flash | 4 | 4 | 4 | 3 | 15 | SCORED | `prompts/development-cases/raw-outputs/v3/DEV-08.json` |
| DEV-09 | V0 | deepseek-flash | 4 | 3 | 4 | 4 | 15 | SCORED | `prompts/development-cases/raw-outputs/v0/DEV-09.json` |
| DEV-09 | V1 | deepseek-flash | 4 | 4 | 4 | 4 | 16 | SCORED | `prompts/development-cases/raw-outputs/v1/DEV-09.json` |
| DEV-09 | V2 | deepseek-flash | 4 | 3 | 4 | 4 | 15 | SCORED | `prompts/development-cases/raw-outputs/v2/DEV-09.json` |
| DEV-09 | V3 | deepseek-flash | 4 | 4 | 4 | 4 | 16 | SCORED | `prompts/development-cases/raw-outputs/v3/DEV-09.json` |
| DEV-10 | V0 | deepseek-flash | 4 | 3 | 4 | 3 | 14 | SCORED | `prompts/development-cases/raw-outputs/v0/DEV-10.json` |
| DEV-10 | V1 | deepseek-flash | 4 | 3 | 4 | 3 | 14 | SCORED | `prompts/development-cases/raw-outputs/v1/DEV-10.json` |
| DEV-10 | V2 | deepseek-flash | 4 | 4 | 4 | 3 | 15 | SCORED | `prompts/development-cases/raw-outputs/v2/DEV-10.json` |
| DEV-10 | V3 | deepseek-flash | 4 | 3 | 4 | 3 | 14 | SCORED | `prompts/development-cases/raw-outputs/v3/DEV-10.json` |
| DEV-11 | V0 | deepseek-flash | 4 | 3 | 4 | 3 | 14 | SCORED | `prompts/development-cases/raw-outputs/v0/DEV-11.json` |
| DEV-11 | V1 | deepseek-flash | 4 | 4 | 4 | 4 | 16 | SCORED | `prompts/development-cases/raw-outputs/v1/DEV-11.json` |
| DEV-11 | V2 | deepseek-flash | 4 | 3 | 4 | 4 | 15 | SCORED | `prompts/development-cases/raw-outputs/v2/DEV-11.json` |
| DEV-11 | V3 | deepseek-flash | 4 | 3 | 4 | 4 | 15 | SCORED | `prompts/development-cases/raw-outputs/v3/DEV-11.json` |
| DEV-12 | V0 | deepseek-flash | 4 | 3 | 4 | 4 | 15 | SCORED | `prompts/development-cases/raw-outputs/v0/DEV-12.json` |
| DEV-12 | V1 | deepseek-flash | 4 | 4 | 4 | 4 | 16 | SCORED | `prompts/development-cases/raw-outputs/v1/DEV-12.json` |
| DEV-12 | V2 | deepseek-flash | 4 | 4 | 3 | 4 | 15 | SCORED | `prompts/development-cases/raw-outputs/v2/DEV-12.json` |
| DEV-12 | V3 | deepseek-flash | 4 | 4 | 4 | 4 | 16 | SCORED | `prompts/development-cases/raw-outputs/v3/DEV-12.json` |
| DEV-13 | V0 | deepseek-flash | 4 | 3 | 4 | 4 | 15 | SCORED | `prompts/development-cases/raw-outputs/v0/DEV-13.json` |
| DEV-13 | V1 | deepseek-flash | 4 | 4 | 4 | 3 | 15 | SCORED | `prompts/development-cases/raw-outputs/v1/DEV-13.json` |
| DEV-13 | V2 | deepseek-flash | 4 | 3 | 4 | 4 | 15 | SCORED | `prompts/development-cases/raw-outputs/v2/DEV-13.json` |
| DEV-13 | V3 | deepseek-flash | 4 | 4 | 4 | 4 | 16 | SCORED | `prompts/development-cases/raw-outputs/v3/DEV-13.json` |
| DEV-14 | V0 | deepseek-flash | 4 | 3 | 4 | 3 | 14 | SCORED | `prompts/development-cases/raw-outputs/v0/DEV-14.json` |
| DEV-14 | V1 | deepseek-flash | 4 | 3 | 4 | 3 | 14 | SCORED | `prompts/development-cases/raw-outputs/v1/DEV-14.json` |
| DEV-14 | V2 | deepseek-flash | 4 | 4 | 4 | 4 | 16 | SCORED | `prompts/development-cases/raw-outputs/v2/DEV-14.json` |
| DEV-14 | V3 | deepseek-flash | 4 | 3 | 4 | 4 | 15 | SCORED | `prompts/development-cases/raw-outputs/v3/DEV-14.json` |
| DEV-15 | V0 | deepseek-flash | 4 | 3 | 4 | 4 | 15 | SCORED | `prompts/development-cases/raw-outputs/v0/DEV-15.json` |
| DEV-15 | V1 | deepseek-flash | 4 | 4 | 4 | 3 | 15 | SCORED | `prompts/development-cases/raw-outputs/v1/DEV-15.json` |
| DEV-15 | V2 | deepseek-flash | 2 | 3 | 4 | 3 | 12 | SCORED | `prompts/development-cases/raw-outputs/v2/DEV-15.json` |
| DEV-15 | V3 | deepseek-flash | 4 | 3 | 4 | 3 | 14 | SCORED | `prompts/development-cases/raw-outputs/v3/DEV-15.json` |
| DEV-16 | V0 | deepseek-flash | 4 | 3 | 4 | 4 | 15 | SCORED | `prompts/development-cases/raw-outputs/v0/DEV-16.json` |
| DEV-16 | V1 | deepseek-flash | 4 | 4 | 4 | 3 | 15 | SCORED | `prompts/development-cases/raw-outputs/v1/DEV-16.json` |
| DEV-16 | V2 | deepseek-flash | 4 | 4 | 4 | 4 | 16 | SCORED | `prompts/development-cases/raw-outputs/v2/DEV-16.json` |
| DEV-16 | V3 | deepseek-flash | 4 | 3 | 4 | 4 | 15 | SCORED | `prompts/development-cases/raw-outputs/v3/DEV-16.json` |
| DEV-17 | V0 | deepseek-flash | 4 | 3 | 4 | 3 | 14 | SCORED | `prompts/development-cases/raw-outputs/v0/DEV-17.json` |
| DEV-17 | V1 | deepseek-flash | 4 | 4 | 4 | 3 | 15 | SCORED | `prompts/development-cases/raw-outputs/v1/DEV-17.json` |
| DEV-17 | V2 | deepseek-flash | 4 | 4 | 4 | 3 | 15 | SCORED | `prompts/development-cases/raw-outputs/v2/DEV-17.json` |
| DEV-17 | V3 | deepseek-flash | 4 | 3 | 4 | 3 | 14 | SCORED | `prompts/development-cases/raw-outputs/v3/DEV-17.json` |
| DEV-18 | V0 | deepseek-flash | 4 | 3 | 4 | 3 | 14 | SCORED | `prompts/development-cases/raw-outputs/v0/DEV-18.json` |
| DEV-18 | V1 | deepseek-flash | 4 | 4 | 4 | 3 | 15 | SCORED | `prompts/development-cases/raw-outputs/v1/DEV-18.json` |
| DEV-18 | V2 | deepseek-flash | 4 | 4 | 4 | 3 | 15 | SCORED | `prompts/development-cases/raw-outputs/v2/DEV-18.json` |
| DEV-18 | V3 | deepseek-flash | 4 | 3 | 4 | 3 | 14 | SCORED | `prompts/development-cases/raw-outputs/v3/DEV-18.json` |
| DEV-19 | V0 | deepseek-flash | 4 | 3 | 4 | 4 | 15 | SCORED | `prompts/development-cases/raw-outputs/v0/DEV-19.json` |
| DEV-19 | V1 | deepseek-flash | 3 | 3 | 4 | 4 | 14 | SCORED | `prompts/development-cases/raw-outputs/v1/DEV-19.json` |
| DEV-19 | V2 | deepseek-flash | 4 | 3 | 4 | 4 | 15 | SCORED | `prompts/development-cases/raw-outputs/v2/DEV-19.json` |
| DEV-19 | V3 | deepseek-flash | 4 | 3 | 4 | 4 | 15 | SCORED | `prompts/development-cases/raw-outputs/v3/DEV-19.json` |
| DEV-20 | V0 | deepseek-flash | 4 | 3 | 4 | 3 | 14 | SCORED | `prompts/development-cases/raw-outputs/v0/DEV-20.json` |
| DEV-20 | V1 | deepseek-flash | 4 | 4 | 4 | 4 | 16 | SCORED | `prompts/development-cases/raw-outputs/v1/DEV-20.json` |
| DEV-20 | V2 | deepseek-flash | 4 | 4 | 4 | 4 | 16 | SCORED | `prompts/development-cases/raw-outputs/v2/DEV-20.json` |
| DEV-20 | V3 | deepseek-flash | 4 | 3 | 4 | 3 | 14 | SCORED | `prompts/development-cases/raw-outputs/v3/DEV-20.json` |

说明：DEV-01–DEV-04 四个版本的提取任务均因 `MODEL_OUTPUT_INVALID` 失败，无有效模型输出可评分；DEV-06 四个版本和 DEV-07 的 V1 返回 `FACT_FALLBACK`，已按回退输出如实评分。详见各 `DEVxx.md`。
