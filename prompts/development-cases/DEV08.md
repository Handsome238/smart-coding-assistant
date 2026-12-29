# DEV-08 开发案例记录

- 案例编号：DEV-08
- 状态：见下方 V0–V3 实际记录（批次 `dev-20261229`）
- 关联题目/功能：空测试仍可普通运行
- 发现日期：2026-12-29
- 来源/入口：CUSTOM / JAVA_METHOD，期望来源标记：None

## 1. 案例背景

确认字符串长度练习时 initialTests=[]，用户要求直接运行 USER_TESTS。

预期行为：解释 NO_COMPARABLE_CASES，建议先用空串做一次普通运行，再明确计数单位并确认期望。

关注点：空测试版存在；不补测空集；区分运行和比较

## 2. 实际问题与复现条件

- 运行环境：JDK 21 后端 JAR（`backend/target/backend-0.1.0-SNAPSHOT.jar`），`MODEL_ENABLED=true`，模型 `deepseek-flash`，`MODEL_EVIDENCE_ENABLED=true`，`RUNNER_ENABLED=false`（本地无 Docker，未采集运行证据）。
- 案例输入：按 `evaluation/cases/dev/dev-cases.json` 中该案例的描述构造；自定义练习使用真实练习创建、确认与测试接口，精选案例通过本地试导入题库读取，自由代码使用提交接口。
- 模型原始输出：`prompts/development-cases/raw-outputs/<版本>/DEV-08.json`（见下表）。

## 3. Prompt 版本

- 使用版本：V0、V1、V2、V3（分别加载 `prompts/extraction/v{0..3}.md` 或 `prompts/tutor/v{0..3}.md`）。
- 固定条件：同一模型 `deepseek-flash`、同一接口权限与预算、关闭执行器；各版本使用同一案例输入。
- 说明：运行版 prompt 由仓库当前文件提供，本轮未修改 `prompts/extraction`、`prompts/tutor`（仅记录实测）。

## 4. 模型原始输出

| 版本 | 运行状态 | deliveryMode/错误 | 原始输出路径 |
|---|---|---|---|
| V0 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v0/DEV-08.json` |
| V1 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v1/DEV-08.json` |
| V2 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v2/DEV-08.json` |
| V3 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v3/DEV-08.json` |

## 5. 开发者判断

| 版本 | 诊断 | 证据 | 提示适量 | 下一步 | 总分 | 评分说明 |
|---|---:|---:|---:|---:|---:|---|
| V0 | 4 | 3 | 4 | 3 | 14 | 诊断指出 userCases 为空导致 USER_TESTS 无可执行对象（4）；未引用提交/版本标识，仅说明无运行证据（3）；一级提示区分正式测试与 USER_TESTS 并给补充用例方向（4）；下一步 NONE（3）。 |
| V1 | 4 | 4 | 4 | 3 | 15 | 诊断引用 submit/codeHash/userCases=[]/evidence=[] 与版本信息（4）；证据引用完整、声明未运行（4）；一级提示解释用例组成与来源（4）；下一步 NONE（3）。 |
| V2 | 3 | 3 | 3 | 3 | 12 | 诊断解释空 userCases，但以“若平台允许空用例运行”“可能”等不确定表述收尾（3）；证据引用空 userCases、problemVersion=null/testVersion=1 但无提交标识（3）；一级提示偏泛（3）；下一步 NONE（3）。 |
| V3 | 4 | 4 | 4 | 3 | 15 | 诊断引用 submission/exerciseVersion/testVersion 与 userCases=[]/evidence=[]（4）；证据对应准确（4）；一级提示清楚区分题意确认与用户测试（4）；下一步 NONE（3）。 |

## 6. 采取的修改与结果

V0/V1/V3 正确解释空 userCases 导致 USER_TESTS 无法执行；V2 表述较含糊（“若平台允许…”），V1/V3 引用了更完整的提交与版本证据。

本轮只做真实记录与评分，未改动仓库中他人的运行版 prompt、后端校验和前端代码；涉及跨模块的修复点已在本记录和 D 模块说明中列出，待与对应负责人确认后再改。

## 7. 经验与后续改进

- 各版本均完成核心判断，差异主要在证据引用完整度和提示表述；后续可继续减少未引用提交/版本信息的表述。
