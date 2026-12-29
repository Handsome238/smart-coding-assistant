# 精选题库

共 30 题，按 problem.json 的 difficulty 分成 6 道基础、18 道核心与 6 道进阶。每题的版本、方法签名、约束、参考解、固定用例与解题说明保存在题号目录中。改题后须保留已发布的旧版本。目录里的 DRAFT 表示待人工审核。

P004 查找非递减数组中的第一次出现位置，允许重复。P001 和 P004 提供有限反例策略，须按[导入说明](../docs/problem-bank-import.md)审核并显式开启。P013 采用前缀和与哈希表，P019 为 0/1 背包，P023 为图的最短路，P024 可用于递归回放。

仓库根目录用 JDK 21 执行 `python evaluation/scripts/audit_problem_bank.py --compile-and-run --strict` 检查 172 条固定用例。该命令直接执行仓库参考解，只用于可信代码。
