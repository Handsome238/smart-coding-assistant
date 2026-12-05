# 测试维护、历史列表与恢复联调

本功能对应 [接口契约 3.12—3.14](api.md#312-维护个人测试用例)。用户可以在不改变题意的情况下维护测试，再查看版本历史或将某个历史组合复制为新版本。旧快照不会被改写，当前未确认草稿也不会被恢复操作覆盖。

当前交付后端接口；前端尚未接入个人练习流程。保存、恢复和用户确认都不会执行代码，也不会产生测试通过结论。`features.exerciseVersionManagement=true` 表示这组接口可用；缺少该可选字段按 false 处理，完整流程的 `customExercises` 仍为 false。

## 启动与联调

在仓库根目录启动业务后端，再在另一终端运行脚本，无需执行器、前端或模型：

```powershell
.\scripts\dev.ps1 backend
```

```powershell
.\scripts\exercise-versions-smoke.ps1
# 使用其他端口：
.\scripts\exercise-versions-smoke.ps1 -BackendUrl http://127.0.0.1:18080
```

脚本创建两份临时会话，检查确认、独立修改测试、历史分页、恢复、草稿保留、幂等及权限；结束时撤销会话，不输出令牌。测试资料保留在开发数据库。实际执行结果单独记录在 [验证记录](verification.md)。

以下示例沿用 [题意确认说明](exercise-confirmation.md) 中的连续子数组方法题。练习已经确认，当前题意/测试版本为 1/1，首条用例 `nums=[1,2,1], k=3, expected=2` 的编号为 `uc-example-001`。请求中的编号、基线和游标必须换成接口实际返回值。

## 1. 独立维护测试

`PUT /api/exercises/{exerciseId}/tests` 需要 Bearer 令牌，不需要 `Idempotency-Key`，不接受查询参数。请求是整个新集合；保留或修改用例时传原编号，新增时省略编号，未放入数组的旧用例不再属于新集合。`cases=[]` 合法，表示本版没有测试。

| 参数 | 类型与必填 | 规则 |
|---|---|---|
| `exerciseId` path | string，必填 | 本人的已确认练习 |
| `exerciseVersion` body | 正整数，必填 | 必须是当前题意版 |
| `baseTestVersion` body | 正整数，必填 | 必须是当前测试版 |
| `cases` body | TestCaseWrite[]，必填 | 0—30 条，完整替换新集合 |

版本号必须是不超过 9007199254740991 的 JSON 整数，不接受字符串、浮点数或 null。用例字段沿用确认接口：`input`、`expectedProvided`、`expected`、`comparator`、`userConfirmed` 必填，`caseId` 和 `suggestionId` 可选。只有本次基线测试集合中的 `caseId` 可被引用，不能重复或引用其他版本独有的用例。

```http
PUT /api/exercises/ex-example-001/tests HTTP/1.1
Authorization: Bearer <accessToken>
Content-Type: application/json

{
  "exerciseVersion": 1,
  "baseTestVersion": 1,
  "cases": [
    {
      "caseId": "uc-example-001",
      "input": {"nums": [1, -1, 1], "k": 1},
      "expectedProvided": true,
      "expected": 3,
      "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": false},
      "userConfirmed": true
    },
    {
      "input": {"nums": [0, 0], "k": 0},
      "expectedProvided": true,
      "expected": 3,
      "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": false},
      "userConfirmed": true
    }
  ]
}
```

HTTP 201 完整响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "testVersion": 2,
    "exerciseVersion": 1,
    "cases": [
      {
        "caseId": "uc-example-001",
        "input": {"nums": [1, -1, 1], "k": 1},
        "expectedProvided": true,
        "expected": 3,
        "expectedSource": "USER",
        "verificationStatus": "USER_CONFIRMED",
        "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": false},
        "comparisonEligible": true,
        "suggestionId": null
      },
      {
        "caseId": "uc-example-003",
        "input": {"nums": [0, 0], "k": 0},
        "expectedProvided": true,
        "expected": 3,
        "expectedSource": "USER",
        "verificationStatus": "USER_CONFIRMED",
        "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": false},
        "comparisonEligible": true,
        "suggestionId": null
      }
    ],
    "createdAt": "2026-12-05T08:20:00Z"
  },
  "requestId": "req-example-tests"
}
```

成功后只有 `testVersion` 增加，`exerciseVersion` 和 `draftRevision` 不变。新测试集、当前指针与 `TESTS_UPDATED` 历史事件在同一事务保存。版本 1/1 仍可读取。网络响应丢失后重发 PUT 会因旧基线返回 409；此时先读取当前集合核对，不自动换基线覆盖他人的修改。

所有测试按已确认题意验证，不读取尚未确认的候选定义。输入与期望必须满足类型和 Schema；有期望时须 `userConfirmed=true`，无期望时 `expected=null` 且不参与比较。`JAVA_METHOD` 使用 `EXACT_JSON`，`JAVA_MAIN` 使用 `EXACT_TEXT`，换行选项显式提供。单条输入最多 16 KiB、文本期望最多 64 KiB、请求最多 256 KiB。

来源由服务端生成。保留相同 `caseId` 且输入、期望及是否有期望未变时继承原来源；实质修改这些值后记为用户数据。不能提交 `expectedSource/verificationStatus/comparisonEligible` 或审核等级。当前任何非空 `suggestionId` 都返回 `FEATURE_DISABLED`；读取及恢复已有模型来源不会将其改成用户来源或提升为审核结果。

## 2. 读取测试集合

`GET /api/exercises/{exerciseId}/tests` 不接受正文，需要 Bearer 令牌。省略版本参数读取当前组合；`exerciseVersion/testVersion` 必须成对提供，且二者真实关联。

```http
GET /api/exercises/ex-example-001/tests HTTP/1.1
Authorization: Bearer <accessToken>
```

HTTP 200 的响应外壳及 `data` 与上一节 TestSet 示例相同，此时返回 1/2。读取旧版：

```http
GET /api/exercises/ex-example-001/tests?exerciseVersion=1&testVersion=1 HTTP/1.1
Authorization: Bearer <accessToken>
```

旧版仍返回当时的原始输入、期望和来源。只给一个版本、重复参数或非法数字返回 400；不存在或错配的组合返回 409 `TEST_VERSION_MISMATCH`。尚未确认的练习没有测试集合，返回 409 `EXERCISE_NOT_CONFIRMED`。

## 3. 分页查看历史

`GET /api/exercises/{exerciseId}/history` 需要 Bearer 令牌，无正文。可选 `limit` 为 1—100，默认 20；可选 `cursor` 使用上一页返回值。

```http
GET /api/exercises/ex-example-001/history?limit=20 HTTP/1.1
Authorization: Bearer <accessToken>
```

HTTP 200 完整响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "items": [
      {
        "historyId": "eh-example-002",
        "eventType": "TESTS_UPDATED",
        "exerciseVersion": 1,
        "testVersion": 2,
        "restoredFrom": null,
        "createdAt": "2026-12-05T08:20:00Z"
      },
      {
        "historyId": "eh-example-001",
        "eventType": "CONFIRMED",
        "exerciseVersion": 1,
        "testVersion": 1,
        "restoredFrom": null,
        "createdAt": "2026-12-05T08:10:00Z"
      }
    ],
    "nextCursor": null,
    "hasMore": false
  },
  "requestId": "req-example-history"
}
```

| `eventType` | 含义 |
|---|---|
| `CONFIRMED` | 首次确认，首次建立题意和测试版本 |
| `DEFINITION_UPDATED` | 再次确认候选定义，建立新的两个版本 |
| `TESTS_UPDATED` | 独立更新测试，题意版本不变 |
| `RESTORED` | 从历史组合复制为新版本，`restoredFrom` 给出来源 |

`historyId` 为事件编号，其余版本字段表示该事件新建的版本组合；`restoredFrom` 仅恢复事件非 null。尚未确认的资源返回空页。修改草稿不会单独产生上述版本事件，代码、任务和运行也不在此列表中。

按 `createdAt` 降序、`historyId` 降序分页。`hasMore=true` 时，将 `nextCursor` 编码为查询参数，同时保持原 `limit`。游标绑定当前身份、练习和页大小，不能在练习列表接口复用，不能修改或用于其他档案。列表不是冻结快照；期间新增的记录从第一页重新查看。缺省使用进程内签名密钥时，服务重启会使旧游标失效。

V4 迁移会给已有 V3 确认快照补记 `CONFIRMED/DEFINITION_UPDATED`，保留原快照时间；不会把迁移当作新确认或生成执行事件。

## 4. 恢复历史为新版本

`POST /api/exercises/{exerciseId}/restore` 需要 Bearer 令牌和 `Idempotency-Key`，不接受查询参数。幂等键为 8—64 位字母、数字或连字符；新动作使用新键，网络重试保留原键和原正文。

| 正文字段 | 类型与必填 | 规则 |
|---|---|---|
| `fromExerciseVersion` | 正整数，必填 | 要恢复的历史题意版本 |
| `fromTestVersion` | 正整数，必填 | 属于该历史题意的测试版本 |
| `baseExerciseVersion` | 正整数，必填 | 当前题意版本 |
| `baseTestVersion` | 正整数，必填 | 当前测试版本 |
| `confirmed` | boolean，必填 | 必须 true，明确确认重用旧内容 |

```http
POST /api/exercises/ex-example-001/restore HTTP/1.1
Authorization: Bearer <accessToken>
Idempotency-Key: exercise-restore-0001
Content-Type: application/json

{
  "fromExerciseVersion": 1,
  "fromTestVersion": 1,
  "baseExerciseVersion": 1,
  "baseTestVersion": 2,
  "confirmed": true
}
```

HTTP 201 完整响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "exerciseId": "ex-example-001",
    "exerciseVersion": 2,
    "testVersion": 3,
    "restoredFrom": {"exerciseVersion": 1, "testVersion": 1},
    "needsNewSubmission": true
  },
  "requestId": "req-example-restore"
}
```

恢复不是把指针退回 1/1，而是复制旧定义和旧测试为 2/3。新编号分别取当前练习已有最大题意、测试编号加一；后续确认或测试维护继续递增。恢复时重新校验入口、输入及期望，保留用例编号、期望来源和核验等级，不提升为审核答案。

返回后通过资源详情读取新定义，通过 `/tests` 读取新测试；历史列表新增 `RESTORED`。当前练习状态重置为 `NOT_STARTED`，不复制旧通过结论或执行证据。`needsNewSubmission=true` 表示后续运行需要基于新版本另建代码提交；当前提交和执行功能仍未接入。

恢复不会修改 `/draft` 的标题、原题面、候选定义、修订号或更新时间。若草稿里还有未确认改动，恢复后仍保留这些内容。要继续编辑恢复内容，客户端先让用户选择，再按最新草稿基线调用 PUT 草稿，不静默覆盖。

恢复快照、当前指针、历史事件和幂等响应在同一事务保存。幂等记录按档案、具体恢复路径和键隔离，保存 24 小时；同键同正文返回原 201，即使后来又有测试修改或确认。JSON 对象字段顺序不影响比较。同键异体返回 `IDEMPOTENCY_CONFLICT`，旧基线的新动作返回 `VERSION_CONFLICT`。确认与恢复是不同路径，可使用相同键而不混淆响应；同一恢复的并发重试只生成一次新版本。

## 5. 错误与权限

所有接口限定当前档案，其他人的练习与不存在编号统一返回 404。客户端按状态与 `code` 处理，不依赖中文错误文案。

| 情况 | HTTP / code | 处理 |
|---|---|---|
| 没有有效身份 | 401 / AUTH_REQUIRED、SESSION_EXPIRED | 建立或使用有效会话 |
| 练习不存在或不属于本人 | 404 / RESOURCE_NOT_FOUND | 核对档案与编号 |
| 草稿尚未确认 | 409 / EXERCISE_NOT_CONFIRMED | 先确认；历史列表仍可返回空页 |
| 当前题意或测试基线过期 | 409 / VERSION_CONFLICT | 重读当前状态，确认差异后提交 |
| 历史版本不存在或错配 | 409 / TEST_VERSION_MISMATCH | 选用真实关联的版本组合 |
| 恢复同键不同正文 | 409 / IDEMPOTENCY_CONFLICT | 新动作用新键；重试不改正文 |
| 字段、类型、重复用例、游标或确认条件不合法 | 400 / VALIDATION_ERROR | 修正请求或从第一页读取 |
| 用例不符合入口或 Schema | 400 / INPUT_INVALID | 修正输入/期望，整套请求重新提交 |
| 用例数量、输入、文本期望或总正文超限 | 413 / PAYLOAD_TOO_LARGE | 减少数据至实际能力接口给出的限额 |
| 写入尚未开放的建议编号 | 403 / FEATURE_DISABLED | 目前手动整理数据，不能伪造建议关联 |
| 请求过频 | 429 / RATE_LIMITED | 按响应提示稍后重试 |

完整失败响应示例：

```json
{
  "code": "VERSION_CONFLICT",
  "message": "当前题意或测试版本已变化，请重新读取后提交",
  "data": null,
  "error": {"retryable": false, "details": []},
  "requestId": "req-example-version-conflict"
}
```

发生冲突不会覆盖已保存内容；测试、恢复和确认失败均不会留下半份新版本或成功历史事件。当前版本管理与确认都在单个请求内同步完成，不产生执行任务。
