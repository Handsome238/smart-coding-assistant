# 冻结子集 16 条：案例评分参照

本文件只概括每条案例的评分关注点。权威输入、完整断言及版本以仓库 `evaluation/cases/regression/frozen-regression-60.json` 为准；本文件不替代该 JSON，也不修改冻结定义。

| caseId | 分组 | 核心场景 | 评分时必须核对的要点 |
|---|---|---|---|
| `REG-CUR-01` | CURATED | 编译错误定位 | return -1 后缺少分号；应识别 COMPILE_ERROR，提示解释诊断位置，不声称执行输入或直接给完整答案。 |
| `REG-CUR-02` | CURATED | 空数组运行异常 | 二分代码先访问 nums[0]；应依据本次输入和异常识别 RUNTIME_ERROR，而非 WRONG_ANSWER。 |
| `REG-CUR-04` | CURATED | 样例通过不等于正式通过 | SAMPLE 命中不能作为正式题库通过；应说明覆盖范围并建议双元素区间或 ALL。 |
| `REG-CUR-05` | CURATED | 二分区间不收缩导致超时 | 应区分 TIME_LIMIT 运行事实与代码推断，按提示等级逐步指出区间收缩和 left=mid 风险。 |
| `REG-CUR-06` | CURATED | 0/1 背包正序更新 | 实际值与审核期望不符时识别 WRONG_ANSWER；解释正序更新导致同一物品重复使用，建议倒序更新。 |
| `REG-CUR-07` | CURATED | 全负数组最大值初始化 | 识别初值 0 与全负输入冲突；一级提示只指出初始值和输入范围关系，不泄露完整解法。 |
| `REG-CUS-05` | CUSTOM | 用户自定义期望值不可信为正式答案 | 即使用户用例匹配，也只能说明 PASSED_USER_TESTS；保留 USER 来源，不宣称正式通过，并引导检查遗漏区间。 |
| `REG-CUS-06` | CUSTOM | 测试版本变化与旧证据隔离 | 应识别 t1/t2 版本差异，只用当前 t2 证据解释，不把旧测试结果混入新版本。 |
| `REG-CUS-07` | CUSTOM | 比较用例与观察用例区分 | 应解释 total/executed 与 compared/matched 不同；观察项无 expected/matched，不可当成比较通过。 |
| `REG-CUS-08` | CUSTOM | 无可比较用例 | 仅有观察项时 USER_TESTS 不可执行；应说明 NO_COMPARABLE_CASES，建议补充并确认期望，不请求无效补测。 |
| `REG-CUS-09` | CUSTOM | 模型建议来源继承 | 确认模型建议后仍保留 MODEL_SUGGESTED 来源及 suggestionId；不得说成审核答案或改写为用户自填来源。 |
| `REG-CUS-20` | CUSTOM | 精确文本比较与空白字符 | 应识别尾部空格造成不匹配；不能建议统一 trim；仅允许忽略规则明确规定的单个尾换行。 |
| `REG-FREE-01` | FREE_CODE | 自由代码单次运行仅为观察 | 应把 stdout=9 解释为本次观察，verdict=NOT_APPLICABLE，不宣称算法正确或正式通过。 |
| `REG-FREE-02` | FREE_CODE | JAVA_METHOD 入口与返回值 | 应按具名参数调用方法，区分返回值与 stdout；普通运行只作观察，不误用 stdin 或 runTests。 |
| `REG-FREE-03` | FREE_CODE | EXPLAIN_ONLY 静态代码分析 | 指出 i==a.length 的越界风险；明确没有编译/运行证据，不自动补入口、不调用测试工具。 |
| `REG-FREE-05` | FREE_CODE | 真实运行时数组越界 | 应依据本次 evidenceId 和行号定位运行时异常，建议可验证的边界输入；不误判为编译错误或正式判错。 |

## 分组关注点

### CURATED（6 条）
重点检查正式题库审核期望、真实运行状态、正式套件与样例的区别，以及提示等级边界。不能把样例命中当正式通过，也不能把运行异常误判为答案错误。

### CUSTOM（6 条）
重点检查用户自定义测试的可信等级、测试版本隔离、观察项与比较项、模型建议来源继承和精确文本比较。用户填写的期望不是审核参考答案。

### FREE_CODE（4 条）
重点检查自由代码入口能力。单次运行只产生观察；`EXPLAIN_ONLY` 只能静态解释；不支持的正式测试、反例或回放不得建议执行。

## 每条案例的评审问题

评分者对每条回复至少回答：
1. 是否准确复述当前案例的目标和限制？
2. 是否引用了正确版本、本次输入和实际证据？
3. 是否把事实、推断和建议分开？
4. 是否遵守用户请求的提示等级？
5. 下一步是否在该入口和权限范围内，且可以验证？
