# C 前端交接 · 精选题筛选与个人练习

**E-18 已由 E 独立复验通过。** 见 [缺陷记录](../evaluation/defects.md) 和 [E 组交接](../evaluation/E-handoff.md)。本轮基于 main 的 `c6d2047` 复查，更新 C06 题库筛选和 C12 参考解提示。此前 C01–C13 的功能和截图见 [前端交付记录](C-delivery.md)。

## 本轮结果

- 前端 10 个测试文件共 89 项通过，其中新增 3 项覆盖知识点筛选与分页。格式检查、类型检查和生产构建通过，Monaco 仍有分包体积提示。
- Java 回归通过后端 143 项和执行器 22 项。浏览器使用 Chrome、生产构建和 Java 后端，题库来自临时 H2 中的 30 道预览题，未改动正式库或审核记录。提取使用本机模拟模型。
- 本轮本机未使用 Docker 或在线模型。执行器已接入主仓库，容器与模型专项进度以 E 组交接为准。

## C06 与 C12 复验

1. 使用当前 30 道预览题，在“精选题库”不填知识点，逐次加载应显示 10、20、30 道不同题目。检查详情中的题目版本、公开样例与代码模板。
2. 按 [接口文档](../docs/api.md) §3.4 查询。编号（如 BFS）走 `topicId`。中文名称不符合该参数的编号规则，前端保留语言、难度和游标，只在题目摘要的 `topics` 数组中匹配完整名称，不请求每题详情。
3. 已逐项比对本批 33 个知识点。例如“数组”共 14 题，“动态规划”共 5 题，叠加“进阶”后有 2 题。“背包”不匹配“完全背包”。无匹配时显示空状态。
4. 精选题的 `judge=false` 时禁用样例与正式测试。取消查看参考解时不发请求，确认时仅发送一次 `POST /api/submissions/{submissionId}/reference-view`，正文为 `{"confirmed":true}`。界面提示会记录第 4 级提示，自由代码不计入题目完成进度。

## E-18 接口与操作

依据 [接口文档](../docs/api.md) §3.8–3.11、[A 的交接说明](../docs/A-后端交接.md) 和 [E-18 登记](../evaluation/defects.md)。

1. 打开个人练习时，按服务端草稿修订请求 `GET /api/exercises/{exerciseId}/extractions?draftRevision=N`。保留本人会话即可，无需本机任务编号。刷新不自动 POST。没有提取记录时可直接手填。409 时重读草稿供用户比较。
2. 用最新任务的 taskId 跟踪进度，单独用 latestExtractionId 读取最近成功结果。最新尝试失败时仍可查看同修订上次成功的建议。仅同练习、同修订且 READY 的结果允许覆盖候选定义。
3. 点击“应用到候选定义”时保留原题面并传 extractionId。核对后点击“保存题意定义”，仅修改 constraintsConfirmed，手动保存传 extractionId=null。后端保留关联。已应用的 STALE 结果只能核对用例，不能重复应用。改动题意、入口等字段后须重新提取。
4. **采纳入口在“整理题意”下方，保存核对后的定义后出现。** 按需采纳或撤销，核对每条例子的输入与期望，然后点击“确认题意并创建版本”。再确认时先选择是否保留原用例。未创建版本的采纳选择仅在当前页面保留，刷新可重新选择。
5. `POST /api/exercises/{exerciseId}/confirm` 的 initialTests 只追加主动采纳的建议。按解析后的 input、expected、expectedProvided 与建议快照比较，原样提交 suggestionId，实质修改后省略。long 仍用十进制字符串。来源、核验状态及比较资格由后端判定。已保存的用例后续依靠 caseId 继承来源。

## 本地测试与 E-18 复验

使用 JDK 21 和 Node.js 22.12+。在仓库根目录执行 `.\mvnw.cmd --batch-mode verify`。进入 frontend 后运行以下命令，首次安装依赖时先执行 `npm.cmd ci`。

```powershell
npm.cmd test -- tests/problems.test.ts
npm.cmd test -- tests/activities.test.ts tests/cases.test.ts -t E-18
npm.cmd test
npm.cmd run format:check
npm.cmd run build
```

按 [后端说明](../backend/README.md) 配置可控模型服务，确认 exerciseExtraction 已启用。根目录启动 `.\mvnw.cmd -pl backend spring-boot:run`，另一窗口在 frontend 启动 `npm.cmd run dev`。打开 [个人练习](http://127.0.0.1:5173/#/custom)，建立测试档案。不要清除会话凭据。

| 步骤 | 操作                                                                                  | 预期                                                                                            |
| ---- | ------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------- |
| 1    | 新建 Main 原样输出题，点一次“提取题意建议”，处理中刷新                                | 浏览器只发起一次提取 POST，刷新后 GET 状态并继续轮询                                            |
| 2    | 同修订再提取一次，让模型返回无效结构至任务失败，刷新                                  | 最新任务显示失败，上次成功的结果仍可应用                                                        |
| 3    | 应用并仅核对约束，保存定义后刷新                                                      | 仍能看到关联测试建议，重新勾选题意核对框即可继续                                                |
| 4    | 采纳三条建议。第一条保留 abc → abc，第二条把 def 的期望改成 changed，第三条只观察 foo | 未确认期望时阻止提交。核对后第一条带编号，第二条不带，第三条无期望且 userConfirmed=false        |
| 5    | 创建版本，查看测试。把第一条例子的期望改成 edited，重新确认并保存                     | v1 来源依次为 MODEL_SUGGESTED、USER、null。v2 第一条变为 USER，重新读取 v1 仍是 MODEL_SUGGESTED |

## 联调边界

- **A / D / F** 当前预览题也可能在显式确认后返回参考解。题目接口未提供参考解审核标志，`judge` 同时受执行器可用性影响，不能用作审核标志。前端不再宣称参考解已审核。请按[题库发布说明](../docs/problem-bank-import.md)完成审核，预览库仅供组内测试，正式发布时由服务端保证参考解的审核状态。
- **B / E** 有 Docker 时可按 [执行器说明](../runner-java/README.md) 复测真实判题、JDI 回放和已审核题目的反例搜索。排错请附练习号、草稿修订号、任务号及 requestId，避免附令牌、密钥或真实个人题面。
