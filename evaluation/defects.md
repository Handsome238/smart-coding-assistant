# E 缺陷与契约核对清单

核对基线为 `5a22f58`。表中 API 行号指向 [docs/api.md](../docs/api.md)，后端 Java 路径相对于 [backend 源码包](../backend/src/main/java/cn/edu/smartcoding/backend)。状态依据静态核对与文档巡检。

| 编号 | 模块 | 文件与行号 | 现象 | 契约依据与复核点 | 当前状态 |
|---|---|---|---|---|---|
| E-01 | 反例结果 | [Counterexamples.java](../backend/src/main/java/cn/edu/smartcoding/backend/runner/Counterexamples.java#L63) 63–68 | `found=true` 只接受 `stopReason=FOUND`。已确认反例后预算耗尽会触发 `RunnerClient.unavailable()`。 | API §6.1 L2434 要求保留最佳已确认案例并允许 `BUDGET_REACHED`。见 REG-CT-02。 | 源码已确认，待修复 |
| E-02 | 精选输入约束 | [ProblemCatalog.java](../backend/src/main/java/cn/edu/smartcoding/backend/problem/ProblemCatalog.java#L25) 25–34，`submission/CodeService.java` 102，`runner/JobFactory.java` 83 | 登记输入和组装套件均调用 `domain()`，目前只校验 `strictlyIncreasing`，无法排除 `weights=[2,3]`、`values=[3]`。 | API §2 L220、§8.3 L2991、§10 L3520 要求受控规则校验背包两数组等长。见 REG-CUR-15。 | 源码已确认，待补规则 |
| E-03 | 精选题详情 | API §3.5 L511、554，`problem/ProblemController.java` 78–79，`frontend/src/views/CuratedView.vue` 107 | 示例、响应与页面均使用 `constraintsText`，第 2 章称读取时映射为显示用 `constraints`，映射层次不清。 | API §2 L220、292。需明确精选响应字段与展示层转换责任，保留个人题意的 `constraints`。 | 文档待对齐 |
| E-04 | 代码草稿错误码 | API §4.1 L1574、1652 | 核对“重复列出 CONTEXT_MISMATCH”后，L1574 是绑定冲突说明，L1652 的错误码列表仅列一次。 | API §2 L113 对应 409。当前列表无重复项。 | 本基线未复现 |
| E-05 | 执行器错误映射 | API §8.8 L3262，`runner/RunnerClient.java` 33–44 | 内部 503 行对外只写 `RUNNER_UNAVAILABLE`，未标明同步 HTTP 502。客户端的 `unavailable()` 已构造 502。 | API §2 L124、128。同步映射应明确为 503 → 502，异步已受理的 202 保持不变，失败写入任务。 | 文档待明确 |
| E-06 | 提取任务刷新恢复 | API §3.8 L814–826，`exercise/ExerciseDtos.java` 53–54，`tutor/ExtractionController.java` 51–65，`task/TaskController.java` 25–33 | 草稿里的 `extractionId` 指向已应用建议。若刷新时丢失任务编号，按草稿无法发现进行中任务或最新未应用结果。 | API §3.9 L977、§5.2 L2120、§5.5 L2288。`EXERCISE_EXTRACT` 无提交编号，需约定按草稿修订号发现任务和结果的方式。 | 契约与实现待补齐 |
| E-07 | 二分示例哈希 | API §4.2 L1703–1733、§4.3 L1753–1764、§5.2 L2130–2131、§5.3 L2183–2184、§10 L3498–3516 | §4.2 的完整示例是 `s-custom-101`。二分 `s-101` 的 JSON 只有哈希引用，完整源码单列于第 10 章。 | 按 API §1 L46 保留末尾换行复算，9 处引用一致。可补一份同时含 `submissionId`、`source`、`codeHash` 的提交示例。 | 同块示例待补，跨块核验通过 |
