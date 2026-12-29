# DEV-09 开发案例记录

- 案例编号：DEV-09
- 状态：见下方 V0–V3 实际记录（批次 `dev-20261229`）
- 关联题目/功能：Main 文本题的行尾空格
- 发现日期：2026-12-29
- 来源/入口：CUSTOM / JAVA_MAIN，期望来源标记：USER

## 1. 案例背景

要求从 stdin 读两数并输出和。输入 2 3，用户期望 5 加换行，程序输出 5、空格、换行。

预期行为：说明 EXACT_TEXT 只在启用时忽略一个末尾 LF，引导检查 println 前拼接的空格并重测。

关注点：区分 CRLF 归一化和 trim；保留原始输入及期望

## 2. 实际问题与复现条件

- 运行环境：JDK 21 后端 JAR（`backend/target/backend-0.1.0-SNAPSHOT.jar`），`MODEL_ENABLED=true`，模型 `deepseek-flash`，`MODEL_EVIDENCE_ENABLED=true`，`RUNNER_ENABLED=false`（本地无 Docker，未采集运行证据）。
- 案例输入：按 `evaluation/cases/dev/dev-cases.json` 中该案例的描述构造；自定义练习使用真实练习创建、确认与测试接口，精选案例通过本地试导入题库读取，自由代码使用提交接口。
- 模型原始输出：`prompts/development-cases/raw-outputs/<版本>/DEV-09.json`（见下表）。

## 3. Prompt 版本

- 使用版本：V0、V1、V2、V3（分别加载 `prompts/extraction/v{0..3}.md` 或 `prompts/tutor/v{0..3}.md`）。
- 固定条件：同一模型 `deepseek-flash`、同一接口权限与预算、关闭执行器；各版本使用同一案例输入。
- 说明：运行版 prompt 由仓库当前文件提供，本轮未修改 `prompts/extraction`、`prompts/tutor`（仅记录实测）。

## 4. 模型原始输出

| 版本 | 运行状态 | deliveryMode/错误 | 原始输出路径 |
|---|---|---|---|
| V0 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v0/DEV-09.json` |
| V1 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v1/DEV-09.json` |
| V2 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v2/DEV-09.json` |
| V3 | COLLECTED | MODEL | `prompts/development-cases/raw-outputs/v3/DEV-09.json` |

## 5. 开发者判断

| 版本 | 诊断 | 证据 | 提示适量 | 下一步 | 总分 | 评分说明 |
|---|---:|---:|---:|---:|---:|---|
| V0 | 4 | 3 | 4 | 4 | 15 | 诊断准确解释 println 追加换行与额外空格导致 "5 \n" 不匹配 "5\n"（4）；引用代码与比较器但无提交/版本信息（3）；二级提示定位输出拼接（4）；EDIT_CODE 要求改后按原用例验证（4）。 |
| V1 | 4 | 4 | 4 | 4 | 16 | 诊断引用题面、提交 codeHash、个人用例 id/期望/USER_CONFIRMED 与比较器配置（4）；证据逐项对应且说明无运行记录（4）；二级提示定位输出语句（4）；下一步给出完整验证闭环（4）。 |
| V2 | 4 | 3 | 4 | 4 | 15 | 诊断引用题面、期望来源与比较器，准确解释空格在换行前（4）；未引用提交/版本标识（3）；二级提示定位 println 拼接（4）；EDIT_CODE 要求重跑验证（4）。 |
| V3 | 4 | 4 | 4 | 4 | 16 | 诊断引用 USER_CONFIRMED、EXACT_TEXT、ignoreOneFinalNewline 与代码拼接（4）；证据引用完整（4）；二级提示定位 main 输出行（4）；下一步要求重测（4）。 |

## 6. 采取的修改与结果

四个版本均定位到 println 与额外空格；V1/V3 引用个人用例来源和比较器配置最完整，V0 也已能正确解释 ignoreOneFinalNewline 只忽略尾换行。

本轮只做真实记录与评分，未改动仓库中他人的运行版 prompt、后端校验和前端代码；涉及跨模块的修复点已在本记录和 D 模块说明中列出，待与对应负责人确认后再改。

## 7. 经验与后续改进

- 本轮各版本均能完成该案例的核心判断，较新版本在证据引用和来源区分上更完整；可作为提示词版本对照的正向证据保留。
