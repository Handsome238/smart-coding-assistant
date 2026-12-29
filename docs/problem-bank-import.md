# 题库转换与审核

仓库根目录执行以下命令。脚本默认处理 P001 至 P030，输出到 scripts/generated。指定 --problem P004 只处理一题，单题调试请搭配 --output-dir 指向单独目录，以免覆盖整批 SQL。

    python -X utf8 scripts/test_prepare_problem_import.py
    python -X utf8 evaluation/scripts/audit_problem_bank.py --compile-and-run --strict
    python -X utf8 scripts/prepare_problem_import.py

实编只针对仓库内可信参考解。生成前先检查命名、类型、输入边界、等长及有序规则。出现错误时逐题打印并返回非零退出码，不覆盖上一轮文件。long 的值和数组元素均用十进制字符串。

## 试导入

生成的 import-problems.sql 供临时库验证。后端 ProblemImportAndFixesRegressionTest 用 H2 导入并逐题查询详情，验证公开样例和重复主键。默认前两例公开，后续例隐藏。运行测试无需操作已有数据库。

## 发布

发布前人工核验题意、约束、参考解、难度、用例和可见性。核验后更新 publicationStatus 为 REVIEWED，使用 --confirm-constraints 重新生成。需要启用 P001 和 P004 的搜索时，另加 --reviewed-search。脚本会拒绝把未审核的反例策略写为可信依据。未审核题使用 --confirm-constraints 会被拒绝。普通预览只供查看题目、样例和试导入，不受理 SAMPLE 或 ALL 判题。单独发布已核验题请配合 --problem 生成。

用目标环境数据库客户端在事务内执行核验后的 INSERT 脚本。已有 P001 至 P006 的库不要重复导入相同版本，使用新库试跑，正式库按题号分批导入并递增变更题目版本。禁止通过覆盖已发布记录修改历史。
