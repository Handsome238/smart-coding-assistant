# 题意确认与版本读取联调

本功能对应 [接口契约 3.11](api.md#311-确认题意并保存首套测试)。用户先保存结构化草稿，再明确确认题意和首套测试；服务端将二者保存为不可变版本。后续修改草稿不改变旧版本，重新确认会生成新版本。当前提供后端接口，前端尚未接入；保存测试不会运行代码，也不会产生测试通过结论。

## 启动与自动联调

只需业务后端，无需运行器、模型或前端。在仓库根目录分别打开终端执行：

```powershell
.\scripts\dev.ps1 backend
```

```powershell
.\scripts\exercise-confirmation-smoke.ps1
# 使用其他后端地址：
.\scripts\exercise-confirmation-smoke.ps1 -BackendUrl http://127.0.0.1:18080
```

脚本建立两份临时会话，依次检查创建和保存草稿、首次确认、幂等重放与冲突、越权访问、修改草稿后旧版本不变、重新确认和历史读取，结束时撤销会话。脚本不输出令牌。当前没有删除练习接口，测试资料保留在开发数据库中。实际测试与联调结果见 [验证记录](verification.md)。

`features.customExerciseDrafts=true` 和 `features.exerciseConfirmation=true` 分别表示草稿、确认接口可用；`features.customExercises=false` 表示完整练习流程尚未开放。默认关闭真实执行与模型生成，离线辅导返回事实说明。

## 1. 准备已保存的题意草稿

先按 [草稿联调说明](exercise-drafts.md) 创建匿名会话及练习。后续请求携带 `Authorization: Bearer <accessToken>`，编号与修订号使用接口实际返回值。

下面将“和为 K 的连续子数组”整理为约定的 Java 方法。示例假定刚创建的草稿修订号为 1。确认前须由用户核对题意、输入输出、约束和入口；这里显式保存 `constraintsConfirmed=true`。`definition.title` 是确认快照的标题，确认时也会同步资源标题；入口以 `definition.entrySpec` 为准。

```http
PUT /api/exercises/ex-example-001/draft HTTP/1.1
Authorization: Bearer <accessToken>
Content-Type: application/json

{
  "baseDraftRevision": 1,
  "title": "和为K的连续子数组",
  "rawStatement": "给定可含负数的整数数组nums和整数k，统计和等于k的非空连续子数组数量。数组可以为空。",
  "definition": {
    "title": "和为K的连续子数组",
    "statement": "统计数组中和等于k的非空连续子数组数量。允许负数与0，空数组返回0。",
    "entrySpec": {
      "mode": "JAVA_METHOD",
      "className": "Solution",
      "methodName": "countSubarrays",
      "parameters": [{"name": "nums", "type": "int[]"}, {"name": "k", "type": "int"}],
      "returnType": "int"
    },
    "inputSchema": {
      "type": "object",
      "properties": {
        "nums": {"type": "array", "items": {"type": "integer", "minimum": -1000, "maximum": 1000}, "minItems": 0, "maxItems": 200},
        "k": {"type": "integer", "minimum": -200000, "maximum": 200000}
      },
      "required": ["nums", "k"],
      "additionalProperties": false
    },
    "outputSchema": {"type": "integer", "minimum": 0, "maximum": 20100},
    "constraints": ["子数组连续且非空", "允许负数与0", "空数组返回0"],
    "constraintsConfirmed": true,
    "constraintSchema": null
  },
  "extractionId": null
}
```

保存成功返回 HTTP 200，`data` 为完整草稿，`draftRevision=2`。候选定义仍可继续编辑；只有下一步确认才生成题意和测试版本。手动整理时 `extractionId` 传 null，采用提取结果时传同一修订生成的编号。

## 2. 确认题意并保存测试

`POST /api/exercises/{exerciseId}/confirm` 不接受查询参数，必须携带 Bearer 令牌和 `Idempotency-Key`。键格式为 8—64 位字母、数字或连字符；每个新确认动作使用新键，网络重试使用原键和原正文。

| 字段 | 类型 | 必填及条件 |
|---|---|---|
| `baseDraftRevision` | 正整数 | 必填，等于最新保存的草稿修订号 |
| `baseExerciseVersion` | 正整数或 null | 必填，首次显式 null；再次确认等于当前题意版本 |
| `baseTestVersion` | 正整数或 null | 必填，首次显式 null；再次确认等于当前测试版本 |
| `confirmed` | boolean | 必填，只接受 true |
| `initialTests` | TestCaseWrite[] | 必填，0—30 条；传完整的新测试集合 |

所有版本整数均不超过 JavaScript 安全整数上限。接口只读取已保存的 `definition`，请求不能另传题意、归属、审核等级等字段。首次确认示例包含一个用户确认期望的用例和一个仅观察实际输出的用例：

```http
POST /api/exercises/ex-example-001/confirm HTTP/1.1
Authorization: Bearer <accessToken>
Idempotency-Key: exercise-confirm-0001
Content-Type: application/json

{
  "baseDraftRevision": 2,
  "baseExerciseVersion": null,
  "baseTestVersion": null,
  "confirmed": true,
  "initialTests": [
    {
      "input": {"nums": [1, 2, 1], "k": 3},
      "expectedProvided": true,
      "expected": 2,
      "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": false},
      "userConfirmed": true
    },
    {
      "input": {"nums": [-1, 0, 1], "k": 0},
      "expectedProvided": false,
      "expected": null,
      "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": false},
      "userConfirmed": false
    }
  ]
}
```

HTTP 201 完整响应示例。示例编号和时间仅说明格式；实际请求使用服务端返回值。

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "exerciseId": "ex-example-001",
    "exerciseVersion": 1,
    "testVersion": 1,
    "definition": {
      "title": "和为K的连续子数组",
      "statement": "统计数组中和等于k的非空连续子数组数量。允许负数与0，空数组返回0。",
      "entrySpec": {
        "mode": "JAVA_METHOD",
        "className": "Solution",
        "methodName": "countSubarrays",
        "parameters": [{"name": "nums", "type": "int[]"}, {"name": "k", "type": "int"}],
        "returnType": "int"
      },
      "inputSchema": {
        "type": "object",
        "properties": {
          "nums": {"type": "array", "items": {"type": "integer", "minimum": -1000, "maximum": 1000}, "minItems": 0, "maxItems": 200},
          "k": {"type": "integer", "minimum": -200000, "maximum": 200000}
        },
        "required": ["nums", "k"],
        "additionalProperties": false
      },
      "outputSchema": {"type": "integer", "minimum": 0, "maximum": 20100},
      "constraints": ["子数组连续且非空", "允许负数与0", "空数组返回0"],
      "constraintsConfirmed": true,
      "constraintSchema": null
    },
    "testSet": {
      "testVersion": 1,
      "exerciseVersion": 1,
      "cases": [
        {
          "caseId": "uc-example-001",
          "input": {"nums": [1, 2, 1], "k": 3},
          "expectedProvided": true,
          "expected": 2,
          "expectedSource": "USER",
          "verificationStatus": "USER_CONFIRMED",
          "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": false},
          "comparisonEligible": true,
          "suggestionId": null
        },
        {
          "caseId": "uc-example-002",
          "input": {"nums": [-1, 0, 1], "k": 0},
          "expectedProvided": false,
          "expected": null,
          "expectedSource": null,
          "verificationStatus": "UNVERIFIED",
          "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": false},
          "comparisonEligible": false,
          "suggestionId": null
        }
      ],
      "createdAt": "2026-12-05T08:10:00Z"
    },
    "capabilities": {
      "compile": false,
      "run": false,
      "userTests": false,
      "trace": false,
      "prediction": false,
      "counterexample": {"enabled": false, "reason": "ORACLE_UNAVAILABLE"}
    }
  },
  "requestId": "req-example-confirm"
}
```

确认会将资源状态改为 `CONFIRMED`，同步当前题意和测试指针，并登记首次 `CONFIRMED` 或再次确认 `DEFINITION_UPDATED` 历史事件。第一次即使 `initialTests=[]` 也创建版本 1/1，`testSet.cases=[]`，不是没有测试版本。确认动作不递增 `draftRevision`，以上示例仍为 2。当前未运行代码，`practiceStatus` 仍为 `NOT_STARTED`。

### 测试字段、类型与来源

| TestCaseWrite 字段 | 类型 | 规则 |
|---|---|---|
| `caseId` | string | 新用例可省略；保留旧用例时填写本次基线测试集合中已有编号 |
| `input` | object | 必填，字段和数值须符合已保存入口及 inputSchema |
| `expectedProvided` | boolean | 必填，声明是否提供期望 |
| `expected` | 入口返回值类型或 null | 必填；有期望时必须非空且符合 outputSchema，无期望时必须 null |
| `comparator` | object | 必填，包含 `type` 和 `ignoreOneFinalNewline` |
| `userConfirmed` | boolean | 必填；有期望时必须 true，观察项可为 false |
| `suggestionId` | string | 可选，必须匹配已应用的提取建议 |

Java 方法参数支持 `int/long/boolean/String` 和 `int[]/long[]/String[]` 一维数组；`long` 和 `long[]` 的元素用十进制字符串传输并检查 Long 范围，`int` 必须是 32 位整数。参数不能缺失、额外添加或违反 Schema 范围。字符串长度按 Unicode 码点检查。`JAVA_METHOD` 使用 `EXACT_JSON`，`ignoreOneFinalNewline=false`。

`JAVA_MAIN` 的输入必须是 `{"stdin":"..."}`，期望为 stdout 字符串；比较器为 `EXACT_TEXT`，`ignoreOneFinalNewline` 必须显式给出。单条序列化 input 的 UTF-8 大小不超过 16 KiB，文本期望不超过 64 KiB，请求总正文不超过 256 KiB。

来源和核验等级由后端计算，用户不能传 `expectedSource/verificationStatus/comparisonEligible/oracleStatus`，更不能把个人测试标成 `REVIEWED` 或 `REVIEWED_REFERENCE`。用户提供且确认的期望存为 `USER/USER_CONFIRMED`；观察项的来源为 null、状态为 `UNVERIFIED`，不参与比较。保留旧 caseId 且输入、期望和有无期望均未改变时继承原来源；重新确认不会提升可信等级。

## 3. 修改草稿、重新确认与读取历史

已确认的资源仍保留可变草稿。修改 `/draft` 成功后，`draftRevision` 增加，旧确认快照不变。前端应同时保留最新草稿修订号和当前两个版本指针。示例将草稿修订号更新为 3 后，再次确认，明确选择空测试集合：

```http
POST /api/exercises/ex-example-001/confirm HTTP/1.1
Authorization: Bearer <accessToken>
Idempotency-Key: exercise-confirm-0002
Content-Type: application/json

{
  "baseDraftRevision": 3,
  "baseExerciseVersion": 1,
  "baseTestVersion": 1,
  "confirmed": true,
  "initialTests": []
}
```

返回结构同上一节，`exerciseVersion=2`、`testVersion=2`、`testSet.cases=[]`，题意取修订号 3 中的定义。每次成功确认都会生成新题意和新测试版本，不隐式沿用上一版测试。若希望保留原测试，需将它们显式放入 `initialTests` 并重新满足新题意的输入输出约束。

```http
GET /api/exercises/ex-example-001 HTTP/1.1
Authorization: Bearer <accessToken>
```

不指定版本时，返回当前已确认的题意和测试快照。历史查询必须同时提供两个版本：

```http
GET /api/exercises/ex-example-001?exerciseVersion=1&testVersion=1 HTTP/1.1
Authorization: Bearer <accessToken>
```

HTTP 200 的 `data` 为 ExerciseView，完整外壳与 [草稿详情示例](exercise-drafts.md#2-查询列表与详情) 相同，字段含义如下：

| 返回字段 | 当前查询 | 上例历史查询 |
|---|---|---|
| `status` | CONFIRMED | CONFIRMED |
| `draftRevision` | 当前草稿修订号 3 | 当前草稿修订号 3 |
| `currentExerciseVersion/currentTestVersion` | 2/2 | 仍为当前指针 2/2 |
| `title/definition` | 第 2 版标题和定义 | 第 1 版标题和定义 |
| `testSet.exerciseVersion/testVersion` | 2/2 | 1/1 |
| `testSet.cases` | 新版空集合 | 首次确认的两条用例 |
| `capabilities` | 默认配置关闭执行能力 | 默认配置关闭执行能力 |
| `lastPracticedAt/practiceStatus` | null / NOT_STARTED | null / NOT_STARTED |

返回仍包含 `exerciseId/ownerLearnerId/updatedAt`，均是当前资源信息。不能把 `current*` 当成历史响应所属版本，应读取 `testSet` 中的两个版本。未确认资源不得带版本参数；只给一个参数、重复参数或非法整数返回 400，不存在或相互不匹配的版本组合返回 409。历史读取不改变当前指针。独立维护测试、分页查看历史和恢复的完整请求见 [测试与历史接口联调](exercise-versions.md)。只更改测试用例应使用 `/tests`，不需要重新确认题意。

## 4. 幂等、冲突与权限

确认幂等记录保留 24 小时，作用域为当前档案、具体练习确认路径和幂等键。同键、同规范化 JSON 正文返回原 201；空白及嵌套对象属性顺序不影响判定。即使当前版本已变化，原请求重试仍返回原快照。同键修改正文返回 `IDEMPOTENCY_CONFLICT`；新键携带过期基线返回 `VERSION_CONFLICT`。

当前确认在请求内同步完成，并发重试等待同一草稿记录的前一事务提交后再读取结果；此接口不使用异步任务受理的 `REQUEST_IN_PROGRESS` 响应。

保存版本、用例、当前指针与幂等响应是同一事务。参数校验或任一步骤失败均不产生半份版本。确认和草稿修改使用同一记录锁，避免确认时同时覆盖草稿。不同键使用相同基线并发确认只能成功一次，同键重试不会生成多套版本。所有读写先检查归属，其他档案访问与不存在的编号均返回 404。

| 情况 | HTTP / code | 处理 |
|---|---|---|
| 未登录或会话失效 | 401 / AUTH_REQUIRED、SESSION_EXPIRED | 使用有效会话 |
| 他人或不存在的练习 | 404 / RESOURCE_NOT_FOUND | 核对当前档案和编号 |
| 草稿未保存非空定义 | 409 / EXERCISE_NOT_CONFIRMED | 先整理并保存定义 |
| 草稿或当前版本基线过期 | 409 / VERSION_CONFLICT | 读取新状态、处理差异后重新确认 |
| 同键不同正文 | 409 / IDEMPOTENCY_CONFLICT | 新动作换新键；重试保持原正文 |
| 历史版本组合不存在或不匹配 | 409 / TEST_VERSION_MISMATCH | 使用属于同一快照的版本组合 |
| 字段、类型、比较器或确认条件不合法 | 400 / VALIDATION_ERROR | 修正定义/测试；明确确认约束和期望 |
| 测试输入、期望不符合入口或 Schema | 400 / INPUT_INVALID | 按定义修正值和范围 |
| 输入、文本期望或总正文超限 | 413 / PAYLOAD_TOO_LARGE | 减少用例数据或正文大小 |
| 模型关闭且编号不存在 | 403 / FEATURE_DISABLED | 使用本人已应用的建议，或手动整理并确认 |

失败响应完整外壳示例，实际 `message` 及 `details` 由服务端给出，客户端按 HTTP 状态与 `code` 判断：

```json
{
  "code": "VERSION_CONFLICT",
  "message": "草稿或当前版本已变化，请读取最新内容后重新确认",
  "data": null,
  "error": {"retryable": false, "details": []},
  "requestId": "req-example-conflict"
}
```
