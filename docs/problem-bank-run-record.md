# 题库批跑与发布记录

本文件记录 F 负责的题库批跑与发布核对结果，便于报告与验收追溯。

## 1. 环境与版本

| 项目 | 值 |
|---|---|
| 操作系统 | Windows，Git Bash |
| JDK | 21.0.6（`JAVA_HOME=D:\jdk-21`） |
| Python | 3.13（`python -B -X utf8`） |
| 题库范围 | `problem-bank/P001`–`P030`，共 30 题、172 条固定用例 |

## 2. 本次实跑结果

| 检查项 | 命令 | 结果 |
|---|---|---|
| 题库契约、编译与固定用例 | `python -B -X utf8 evaluation/scripts/audit_problem_bank.py --compile-and-run --strict` | 30/30 题契约合规、30/30 题 JDK 21 真实编译、172/172 条固定用例一致；占位约束 0 题 |
| 发布前额外边界用例 | `python -B -X utf8 evaluation/scripts/check_release_cases.py` | `Passed 202 checks including 30 extra examples.`（172 条固定用例 + 30 条额外边界） |
| 导入脚本单测 | `python -B -X utf8 scripts/test_prepare_problem_import.py` | `Ran 26 tests`，`OK` |
| 审核页生成 | `python -B -X utf8 scripts/review_bank.py` | 生成 `.local/bank-review.html`，30 道题审核卡片与 30 个内容摘要绑定项 |
| 人工审核记录 | 审核页导出后合并 | `.local/bank-review.json`：审核人 `王坤宁、吴浚逵`，`approved` 30 题，逐题摘要与当前源文件一致 |
| 发布包生成 | `python -B -X utf8 scripts/prepare_problem_import.py --confirm-constraints --reviewed-search --review-file .local/bank-review.json --output-dir .local/release` | 退出码 0；30 份 `payload.json` + `import-problems.sql`（30 条 `INSERT INTO published_problem`） |
| 本地 PostgreSQL 导入 | 单个事务执行 `import-problems.sql`（`psql -v ON_ERROR_STOP=1 -1`） | 30 条 `INSERT 0 1` 成功，退出码 0 |
| 导入后数据库抽查 | 查询 `published_problem` | 30 行 / 30 题；`review.reviewer=F、吴浚逵` 30/30；`constraintsConfirmed=true` 30/30；`strategySet=array-v1` 仅 P001、P004；用例 172 条（PUBLIC 60 / HIDDEN 112）；数据库内容与发布包逐行一致 |
| 后端读取抽查 | 启动后端连接该库后 `GET /api/problems?limit=50` | 返回 30 题（P001–P030，`hasMore=false`） |

说明：

- 题库源文件保持 `DRAFT`，发布走审核记录方式，不手改 `problem.json` 的 `publicationStatus`；审核文件、发布包与数据库导入产物都在 `.local/`，已被 `.gitignore` 忽略，不提交进仓库。
- 导入目标库为本机 `deploy/compose.yml` 启动的 `postgres:16.16-alpine`，由当前后端 Flyway 迁移到 V5 后导入。
- 源文件中的 `publicationStatus=DRAFT`，因此 `audit_problem_bank.py` 报告已开启反例 0 题属正常；反例搜索只在发布包中按审核记录对 P001、P004 开启。

## 3. 逐题批跑汇总

| 题号 | 难度 | 入口签名 | 固定用例 | 编译 | 用例通过 |
|---|---|---|---:|---|---:|
| P001 | BASIC | `int solve(int[] nums)` | 8 | 通过 | 8/8 |
| P002 | BASIC | `int solve(int[] nums)` | 10 | 通过 | 10/10 |
| P003 | BASIC | `boolean solve(String s)` | 10 | 通过 | 10/10 |
| P004 | CORE | `int solve(int[] nums, int target)` | 10 | 通过 | 10/10 |
| P005 | CORE | `int solve(int[] nums)` | 10 | 通过 | 10/10 |
| P006 | CORE | `int solve(int n)` | 10 | 通过 | 10/10 |
| P007 | BASIC | `long solve(int[] nums)` | 8 | 通过 | 8/8 |
| P008 | BASIC | `String solve(String s)` | 8 | 通过 | 8/8 |
| P009 | BASIC | `int solve(int[] nums)` | 8 | 通过 | 8/8 |
| P010 | CORE | `int solve(int[] nums)` | 8 | 通过 | 8/8 |
| P011 | CORE | `int solve(int[] nums)` | 4 | 通过 | 4/4 |
| P012 | CORE | `int solve(String s)` | 4 | 通过 | 4/4 |
| P013 | CORE | `int solve(int[] nums, int k)` | 4 | 通过 | 4/4 |
| P014 | CORE | `int solve(int[] nums)` | 4 | 通过 | 4/4 |
| P015 | CORE | `int[] solve(int[] nums)` | 4 | 通过 | 4/4 |
| P016 | CORE | `boolean solve(String s)` | 4 | 通过 | 4/4 |
| P017 | CORE | `long sumEven(int[] nums)` | 4 | 通过 | 4/4 |
| P018 | CORE | `long sumOdd(int[] nums)` | 4 | 通过 | 4/4 |
| P019 | ADVANCED | `int knapsack(int[] weights, int[] values, int capacity)` | 4 | 通过 | 4/4 |
| P020 | CORE | `int[] solve(int[] a, int[] b)` | 4 | 通过 | 4/4 |
| P021 | ADVANCED | `int solve(int[] nums)` | 4 | 通过 | 4/4 |
| P022 | CORE | `int solve(int[] coins, int amount)` | 4 | 通过 | 4/4 |
| P023 | ADVANCED | `int solve(int[] nums)` | 4 | 通过 | 4/4 |
| P024 | ADVANCED | `int solve(int n)` | 4 | 通过 | 4/4 |
| P025 | ADVANCED | `int solve(String a, String b)` | 4 | 通过 | 4/4 |
| P026 | CORE | `long factorial(int n)` | 4 | 通过 | 4/4 |
| P027 | CORE | `boolean isPrime(int n)` | 5 | 通过 | 5/5 |
| P028 | CORE | `int gcd(int a, int b)` | 4 | 通过 | 4/4 |
| P029 | ADVANCED | `int solve(int[] nums)` | 5 | 通过 | 5/5 |
| P030 | CORE | `boolean hasTwoSum(int[] nums, int target)` | 4 | 通过 | 4/4 |

合计：30 题编译通过 30/30，固定用例 172/172。

## 4. 引用其他成员基线（本次未重跑）

| 口径 | 数值 | 来源 |
|---|---|---|
| Java 双模块测试 | 165/165 | `evaluation/E-handoff.md`（2026-12-30，`41781d9`） |
| 前端单测与构建 | 86/86 | 同上 |
| 冻结功能回归 | 22/60 已执行并通过，38/60 阻塞 | 同上（缺 Docker 环境时采集） |
| 模型教学评分 | 48/48 已评分，第三组 `evidenceRefs` 为空 | 同上；`evaluation/results/model-eval/batch-20261229-d` |

## 5. 复现命令

在仓库根目录执行：

```bash
python -B -X utf8 evaluation/scripts/audit_problem_bank.py --compile-and-run --strict
python -B -X utf8 evaluation/scripts/check_release_cases.py
python -B -X utf8 scripts/test_prepare_problem_import.py
```

审核与发布流程见 [题库转换与审核](problem-bank-import.md)；本次界面流程试用见 [流程试用检查清单](flow-check.md)。

## 6. 遗留事项

  F 的异机复现尚未执行，需要在第二台干净电脑上按 `README.md` 重走启动与主案例流程，并另行记录。
