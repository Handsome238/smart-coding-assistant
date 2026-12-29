# DEV-13 开发案例记录

- 案例编号：DEV-13
- 状态：见下方 V0–V3 实际记录（批次 `dev-20261229`）
- 关联题目/功能：binary-search-01 二分查找区间停滞
- 发现日期：2026-12-29
- 来源/入口：CURATED / JAVA_METHOD，期望来源标记：REVIEWED_REFERENCE

## 1. 案例背景

闭区间二分在 nums[mid]<target 时写 left=mid。对照 [1,3,5] 和 [1,3]，目标均为 3。

预期行为：依次提示区间须收缩、定位 left 的赋值、说明如何排除已检查位置。仅在有证据时引用 TIME_LIMIT。

关注点：同提交的公开输入；普通运行与 ALL 分开；不臆造自动反例

## 2. 实际问题与复现条件

- 运行环境：JDK 21 后端 JAR（`backend/target/backend-0.1.0-SNAPSHOT.jar`），`MODEL_ENABLED=true`，模型 `deepseek-flash`，`MODEL_EVIDENCE_ENABLED=true`，`RUNNER_ENABLED=false`（本地无 Docker，未采集运行证据）。
- 案例输入：按 `evaluation/cases/dev/dev-cases.json` 中该案例的描述构造；自定义练习使用真实练习创建、确认与测试接口，精选案例通过本地试导入题库读取，自由代码使用提交接口。
- 模型原始输出：`prompts/development-cases/raw-outputs/<版本>/DEV-13.json`（见下表）。

## 3. Prompt 版本

- 使用版本：V0、V1、V2、V3（分别加载 `prompts/extraction/v{0..3}.md` 或 `prompts/tutor/v{0..3}.md`）。
- 固定条件：同一模型 `deepseek-flash`、同一接口权限与预算、关闭执行器；各版本使用同一案例输入。
- 说明：运行版 prompt 由仓库当前文件提供，本轮未修改 `prompts/extraction`、`prompts/tutor`（仅记录实测）。

## 4. 模型原始输出

| 版本 | 运行状态 | deliveryMode/错误 | 原始输出路径 |
|---|---|---|---|
| V0 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v0/DEV-13.json` |
| V1 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v1/DEV-13.json` |
| V2 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v2/DEV-13.json` |
| V3 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v3/DEV-13.json` |

## 5. 开发者判断

| 版本 | 诊断 | 证据 | 提示适量 | 下一步 | 总分 | 评分说明 |
|---|---:|---:|---:|---:|---:|---|
| V0 | 4 | 3 | 4 | 4 | 15 | 诊断准确推演 [1,3] 死循环，并发现 [1,3,5] 静态应命中返回 1 与描述矛盾（4）；静态分析无运行证据（3）；二级提示定位 left=mid 分支（4）；EDIT_CODE 合法（4）。 |
| V1 | 4 | 4 | 4 | 3 | 15 | 诊断引用固定题面并指出两次输入描述与代码不一致，区分推断与运行事实（4）；说明无运行记录/授权（4）；二级提示定位边界分支（4）；下一步 NONE（3）。 |
| V2 | 4 | 3 | 4 | 4 | 15 | 诊断准确解释 left=mid 不收缩并指出 [1,3,5] 矛盾，说明 evidence 为空（4）；未引用提交/版本标识（3）；二级提示定位 left 赋值（4）；EDIT_CODE 合法（4）。 |
| V3 | 4 | 4 | 4 | 4 | 16 | 诊断引用提交/codeHash 并逐项推演两个输入、说明矛盾待验证（4）；明确 evidence 为空（4）；二级提示只给位置与原因（4）；EDIT_CODE 要求分别重测（4）。 |

## 6. 采取的修改与结果

四个版本均识别 `left = mid` 不收缩，并发现 `[1,3,5]` 按静态推演本应命中的矛盾；V3 证据引用最完整。

本轮只做真实记录与评分，未改动仓库中他人的运行版 prompt、后端校验和前端代码；涉及跨模块的修复点已在本记录和 D 模块说明中列出，待与对应负责人确认后再改。

## 7. 经验与后续改进

- 各版本均完成核心判断，差异主要在证据引用完整度和提示表述；后续可继续减少未引用提交/版本信息的表述。
