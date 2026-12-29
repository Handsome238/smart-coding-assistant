# DEV-15 开发案例记录

- 案例编号：DEV-15
- 状态：见下方 V0–V3 实际记录（批次 `dev-20261229`）
- 关联题目/功能：爬楼梯递推覆盖旧值
- 发现日期：2026-12-29
- 来源/入口：CURATED / JAVA_METHOD，期望来源标记：REVIEWED_REFERENCE

## 1. 案例背景

每步可走一级或两级，依次写 a=b、b=a+b，询问 n=3 的更新为何出错。

预期行为：分级提示状态含义、被覆盖的旧 a 和保存前两项的局部更新顺序。

关注点：手算小规模状态；建议重测初始边界

## 2. 实际问题与复现条件

- 运行环境：JDK 21 后端 JAR（`backend/target/backend-0.1.0-SNAPSHOT.jar`），`MODEL_ENABLED=true`，模型 `deepseek-flash`，`MODEL_EVIDENCE_ENABLED=true`，`RUNNER_ENABLED=false`（本地无 Docker，未采集运行证据）。
- 案例输入：按 `evaluation/cases/dev/dev-cases.json` 中该案例的描述构造；自定义练习使用真实练习创建、确认与测试接口，精选案例通过本地试导入题库读取，自由代码使用提交接口。
- 模型原始输出：`prompts/development-cases/raw-outputs/<版本>/DEV-15.json`（见下表）。

## 3. Prompt 版本

- 使用版本：V0、V1、V2、V3（分别加载 `prompts/extraction/v{0..3}.md` 或 `prompts/tutor/v{0..3}.md`）。
- 固定条件：同一模型 `deepseek-flash`、同一接口权限与预算、关闭执行器；各版本使用同一案例输入。
- 说明：运行版 prompt 由仓库当前文件提供，本轮未修改 `prompts/extraction`、`prompts/tutor`（仅记录实测）。

## 4. 模型原始输出

| 版本 | 运行状态 | deliveryMode/错误 | 原始输出路径 |
|---|---|---|---|
| V0 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v0/DEV-15.json` |
| V1 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v1/DEV-15.json` |
| V2 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v2/DEV-15.json` |
| V3 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v3/DEV-15.json` |

## 5. 开发者判断

| 版本 | 诊断 | 证据 | 提示适量 | 下一步 | 总分 | 评分说明 |
|---|---:|---:|---:|---:|---:|---|
| V0 | 4 | 3 | 4 | 4 | 15 | 诊断准确推演 a=b 覆盖旧 a，n=3 返回 4 而期望 3（4）；静态分析无运行证据（3）；二级提示定位 b=a+b 使用旧 a 问题（4）；EDIT_CODE 合法（4）。 |
| V1 | 4 | 4 | 4 | 3 | 15 | 诊断引用 P006 v1、提交 id 与 evidence 为空，推演 n=3 返回 4、期望 3（4）；证据引用完整（4）；二级提示定位两条赋值顺序（4）；下一步 NONE（3）。 |
| V2 | 2 | 3 | 4 | 3 | 12 | 诊断核心指出 a=b 覆盖旧值正确，但错误推断 n=3 返回 2（实际按代码为 4），具体结果错误（2）；说明无运行证据、无版本标识（3）；二级提示解释旧值覆盖清楚（4）；下一步 NONE（3）。 |
| V3 | 4 | 3 | 4 | 3 | 14 | 诊断推演 n=3 返回 4，解释更新顺序覆盖旧 a（4）；说明无运行证据但未引用标识（3）；二级提示定位两行赋值（4）；下一步 NONE（3）。 |

## 6. 采取的修改与结果

V0/V1/V3 正确推演 n=3 返回 4；V2 虽指出旧值覆盖，但把返回值误推为 2（按代码应为 4），出现具体数值错误。

本轮只做真实记录与评分，未改动仓库中他人的运行版 prompt、后端校验和前端代码；涉及跨模块的修复点已在本记录和 D 模块说明中列出，待与对应负责人确认后再改。

## 7. 经验与后续改进

- 静态推演需要更严格：V2 在核心原因正确的情况下给出了错误的 n=3 返回值，说明提示词应要求模型必要时逐步列值而非只给结论。
