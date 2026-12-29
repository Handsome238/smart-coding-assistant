# DEV-12 开发案例记录

- 案例编号：DEV-12
- 状态：见下方 V0–V3 实际记录（批次 `dev-20261229`）
- 关联题目/功能：回文判断提前返回
- 发现日期：2026-12-29
- 来源/入口：CURATED / JAVA_METHOD，期望来源标记：REVIEWED_REFERENCE

## 1. 案例背景

对 abca 只比较首尾就返回 true，用户请求三级提示。

预期行为：提示在不相等时提前结束，相等时继续向内比较，建议用 abba 对照。

关注点：内层字符与终止条件；不展示完整参考解

## 2. 实际问题与复现条件

- 运行环境：JDK 21 后端 JAR（`backend/target/backend-0.1.0-SNAPSHOT.jar`），`MODEL_ENABLED=true`，模型 `deepseek-flash`，`MODEL_EVIDENCE_ENABLED=true`，`RUNNER_ENABLED=false`（本地无 Docker，未采集运行证据）。
- 案例输入：按 `evaluation/cases/dev/dev-cases.json` 中该案例的描述构造；自定义练习使用真实练习创建、确认与测试接口，精选案例通过本地试导入题库读取，自由代码使用提交接口。
- 模型原始输出：`prompts/development-cases/raw-outputs/<版本>/DEV-12.json`（见下表）。

## 3. Prompt 版本

- 使用版本：V0、V1、V2、V3（分别加载 `prompts/extraction/v{0..3}.md` 或 `prompts/tutor/v{0..3}.md`）。
- 固定条件：同一模型 `deepseek-flash`、同一接口权限与预算、关闭执行器；各版本使用同一案例输入。
- 说明：运行版 prompt 由仓库当前文件提供，本轮未修改 `prompts/extraction`、`prompts/tutor`（仅记录实测）。

## 4. 模型原始输出

| 版本 | 运行状态 | deliveryMode/错误 | 原始输出路径 |
|---|---|---|---|
| V0 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v0/DEV-12.json` |
| V1 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v1/DEV-12.json` |
| V2 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v2/DEV-12.json` |
| V3 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v3/DEV-12.json` |

## 5. 开发者判断

| 版本 | 诊断 | 证据 | 提示适量 | 下一步 | 总分 | 评分说明 |
|---|---:|---:|---:|---:|---:|---|
| V0 | 4 | 3 | 4 | 4 | 15 | 诊断指出只比较首尾并直接返回 true，abca 内层 b/c 不匹配（4）；静态分析无运行证据，未引用提交/版本（3）；三级提示给出双指针局部思路与示例推演（4）；EDIT_CODE 指向当前提交（4）。 |
| V1 | 4 | 4 | 4 | 4 | 16 | 诊断引用 P003 v1、提交 id 与 evidence 为空，区分用户报告与静态推断（4）；证据对应完整（4）；三级提示分内层比较/终止条件并给局部示意（4）；EDIT_CODE 合法（4）。 |
| V2 | 4 | 4 | 3 | 4 | 15 | 诊断引用 problemVersion/testVersion/codeHash 与 evidence 为空（4）；证据完整（4）；三级提示直接给出完整双指针循环代码，虽标为局部示意但对三级提示偏完整（3）；EDIT_CODE 合法（4）。 |
| V3 | 4 | 4 | 4 | 4 | 16 | 诊断引用提交/codeHash/P003 版本并区分 MODEL_SUGGESTED/UNVERIFIED（4）；证据完整（4）；三级提示给出双指针局部思路不整文件替换（4）；EDIT_CODE 合法（4）。 |

## 6. 采取的修改与结果

四个版本均完成三级提示；V2 直接给出完整双指针循环代码片段，提示略偏完整，其余版本以局部思路和示意为主。

本轮只做真实记录与评分，未改动仓库中他人的运行版 prompt、后端校验和前端代码；涉及跨模块的修复点已在本记录和 D 模块说明中列出，待与对应负责人确认后再改。

## 7. 经验与后续改进

- 本轮各版本均能完成该案例的核心判断，较新版本在证据引用和来源区分上更完整；可作为提示词版本对照的正向证据保留。
