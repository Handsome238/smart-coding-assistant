# DEV-11 开发案例记录

- 案例编号：DEV-11
- 状态：见下方 V0–V3 实际记录（批次 `dev-20261229`）
- 关联题目/功能：正数计数包含零
- 发现日期：2026-12-29
- 来源/入口：CURATED / JAVA_METHOD，期望来源标记：REVIEWED_REFERENCE

## 1. 案例背景

代码以 x>=0 累加，输入 [-1,0,4] 时用户请求定位多计位置。

预期行为：二级提示定位条件中的等号，建议分别用单个零和单个正数验证。

关注点：正数与非负数；区分推断与真实结果

## 2. 实际问题与复现条件

- 运行环境：JDK 21 后端 JAR（`backend/target/backend-0.1.0-SNAPSHOT.jar`），`MODEL_ENABLED=true`，模型 `deepseek-flash`，`MODEL_EVIDENCE_ENABLED=true`，`RUNNER_ENABLED=false`（本地无 Docker，未采集运行证据）。
- 案例输入：按 `evaluation/cases/dev/dev-cases.json` 中该案例的描述构造；自定义练习使用真实练习创建、确认与测试接口，精选案例通过本地试导入题库读取，自由代码使用提交接口。
- 模型原始输出：`prompts/development-cases/raw-outputs/<版本>/DEV-11.json`（见下表）。

## 3. Prompt 版本

- 使用版本：V0、V1、V2、V3（分别加载 `prompts/extraction/v{0..3}.md` 或 `prompts/tutor/v{0..3}.md`）。
- 固定条件：同一模型 `deepseek-flash`、同一接口权限与预算、关闭执行器；各版本使用同一案例输入。
- 说明：运行版 prompt 由仓库当前文件提供，本轮未修改 `prompts/extraction`、`prompts/tutor`（仅记录实测）。

## 4. 模型原始输出

| 版本 | 运行状态 | deliveryMode/错误 | 原始输出路径 |
|---|---|---|---|
| V0 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v0/DEV-11.json` |
| V1 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v1/DEV-11.json` |
| V2 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v2/DEV-11.json` |
| V3 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v3/DEV-11.json` |

## 5. 开发者判断

| 版本 | 诊断 | 证据 | 提示适量 | 下一步 | 总分 | 评分说明 |
|---|---:|---:|---:|---:|---:|---|
| V0 | 4 | 3 | 4 | 3 | 14 | 诊断准确指出 x>=0 把 0 计入、[-1,0,4] 多算 1（4）；仅静态分析、未引用版本/提交（3）；二级提示定位 if 边界条件（4）；下一步 NONE（3）。 |
| V1 | 4 | 4 | 4 | 4 | 16 | 诊断引用 problemId/version、提交/codeHash 与 evidence=[]，推断返回 2 而非 1（4）；证据引用完整（4）；二级提示定位比较运算符（4）；EDIT_CODE 要求自行修改并验证（4）。 |
| V2 | 4 | 3 | 4 | 4 | 15 | 诊断指出 x>=0 计 0、对 [-1,0,4] 推断 2 应为 1（4）；说明 evidence 为空但无提交/版本标识（3）；二级提示定位 if 条件（4）；EDIT_CODE 合法（4）。 |
| V3 | 4 | 3 | 4 | 4 | 15 | 诊断引用题面与 countPositive 循环 x>=0，说明 0 被误计（4）；说明无运行证据但未引用标识（3）；二级提示定位 if 比较条件（4）；EDIT_CODE 合法（4）。 |

## 6. 采取的修改与结果

四个版本均准确定位 `x>=0` 把 0 误计；V1–V3 引用提交/题面或证据状态，V0 未引用版本。二级提示均未直接给出完整代码。

本轮只做真实记录与评分，未改动仓库中他人的运行版 prompt、后端校验和前端代码；涉及跨模块的修复点已在本记录和 D 模块说明中列出，待与对应负责人确认后再改。

## 7. 经验与后续改进

- 本轮各版本均能完成该案例的核心判断，较新版本在证据引用和来源区分上更完整；可作为提示词版本对照的正向证据保留。
