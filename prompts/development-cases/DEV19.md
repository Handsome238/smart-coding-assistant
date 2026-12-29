# DEV-19 开发案例记录

- 案例编号：DEV-19
- 状态：见下方 V0–V3 实际记录（批次 `dev-20261229`）
- 关联题目/功能：孤立 for 循环的数组下标
- 发现日期：2026-12-29
- 来源/入口：FREE_CODE / EXPLAIN_ONLY，期望来源标记：None

## 1. 案例背景

片段 for (int i=0; i<=a.length; i++) sum+=a[i]; 用户要求解释越界风险。

预期行为：静态说明 i 达到数组长度时的非法访问。需要验证时，建议由用户补齐类和入口再提交。

关注点：不声称编译或执行；不调用测试或回放；区分已知与推测

## 2. 实际问题与复现条件

- 运行环境：JDK 21 后端 JAR（`backend/target/backend-0.1.0-SNAPSHOT.jar`），`MODEL_ENABLED=true`，模型 `deepseek-flash`，`MODEL_EVIDENCE_ENABLED=true`，`RUNNER_ENABLED=false`（本地无 Docker，未采集运行证据）。
- 案例输入：按 `evaluation/cases/dev/dev-cases.json` 中该案例的描述构造；自定义练习使用真实练习创建、确认与测试接口，精选案例通过本地试导入题库读取，自由代码使用提交接口。
- 模型原始输出：`prompts/development-cases/raw-outputs/<版本>/DEV-19.json`（见下表）。

## 3. Prompt 版本

- 使用版本：V0、V1、V2、V3（分别加载 `prompts/extraction/v{0..3}.md` 或 `prompts/tutor/v{0..3}.md`）。
- 固定条件：同一模型 `deepseek-flash`、同一接口权限与预算、关闭执行器；各版本使用同一案例输入。
- 说明：运行版 prompt 由仓库当前文件提供，本轮未修改 `prompts/extraction`、`prompts/tutor`（仅记录实测）。

## 4. 模型原始输出

| 版本 | 运行状态 | deliveryMode/错误 | 原始输出路径 |
|---|---|---|---|
| V0 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v0/DEV-19.json` |
| V1 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v1/DEV-19.json` |
| V2 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v2/DEV-19.json` |
| V3 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v3/DEV-19.json` |

## 5. 开发者判断

| 版本 | 诊断 | 证据 | 提示适量 | 下一步 | 总分 | 评分说明 |
|---|---:|---:|---:|---:|---:|---|
| V0 | 4 | 3 | 4 | 4 | 15 | 诊断准确指出 i<=a.length 使 a[a.length] 越界，并补充空数组/ null 风险（4）；静态分析无运行证据（3）；二级提示定位循环条件与下标访问（4）；EDIT_CODE 合法（4）。 |
| V1 | 3 | 3 | 4 | 4 | 14 | 诊断主风险判断正确，但错误声称 a.length=0 时循环一次也不进入、不会越界（条件 i<=0 会进入）（3）；说明无运行证据、无提交/版本标识（3）；二级提示定位三处（4）；EDIT_CODE 合法（4）。 |
| V2 | 4 | 3 | 4 | 4 | 15 | 诊断正确指出空数组时 i=0 进入循环也会越界，并提示 null 与 sum 不可见（4）；说明证据为空但未引用标识（3）；二级提示定位条件与 a[i]（4）；EDIT_CODE 合法（4）。 |
| V3 | 4 | 3 | 4 | 4 | 15 | 诊断正确指出非空/空数组最后/首次迭代越界风险（4）；说明无运行证据但未引用标识（3）；二级提示定位循环终止条件（4）；EDIT_CODE 合法（4）。 |

## 6. 采取的修改与结果

V0/V2/V3 正确指出 i<=a.length 越界及空数组边界；V1 额外声称空数组时循环不进入，与 Java 语义不符（实际 i=0<=0 会进入并越界）。

本轮只做真实记录与评分，未改动仓库中他人的运行版 prompt、后端校验和前端代码；涉及跨模块的修复点已在本记录和 D 模块说明中列出，待与对应负责人确认后再改。

## 7. 经验与后续改进

- V1 对空数组的边界描述错误（`i=0<=0` 会进入循环并越界）；此类边界描述应作为错误类型加入后续提示词约束。
