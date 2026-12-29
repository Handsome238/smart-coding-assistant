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


## 离线审核与按批发布

在仓库根目录执行以下命令。独立边界检查会执行本仓库的参考解，使用已核对来源的代码。

    python -B -X utf8 evaluation/scripts/check_release_cases.py
    python -B -X utf8 scripts/review_bank.py

用浏览器打开 .local/bank-review.html。此页含完整参考解和隐藏用例，只供组内审核。审核人填写本人姓名，按题核对要求、特殊边界、Java 接口、用例、期望及公开范围。P001 和 P004 还需核对反例策略的合法输入范围。只勾选已通过的题，导出 bank-review.json。记录由审核人保管，组内交付时一并留档。浏览器只缓存勾选进度，不能替代导出的记录。

将导出记录放在 .local/bank-review.json。全量发布前，在仓库根目录执行以下命令。

    python -B -X utf8 scripts/prepare_problem_import.py --confirm-constraints --reviewed-search --review-file .local/bank-review.json --output-dir .local/release

只审核了一题时，可附加 --problem P001 --output-dir .local/release-P001，替换上方输出目录。记录绑定四份原文件的内容，并使用固定的默认公开范围。缺题、勾选不完整、未署名、文件变化或可见性配置变化都会阻止本次整批生成。失败后不要使用目录中遗留的旧文件。审核记录用于协作追踪，不能鉴别签名人的身份。

审核文件与源文件中的 REVIEWED 是两种受理方式。使用表单无须手动批改 problem.json。本次导入元数据中包含审核人及对应的内容摘要，题库源文件仍保留原始状态。通过检查仅生成发布 SQL。完成数据库备份后，在已迁移的目标 PostgreSQL 数据库中使用事务执行。新环境示例如下，连接参数由本机 PostgreSQL 客户端配置。

    psql -v ON_ERROR_STOP=1 --single-transaction -f .local/release/import-problems.sql

导入后检查题目总数、版本及公开样例。启用执行器后，核对正式判题能力，以及只有 P001 和 P004 开放自动反例。已有版本不应覆盖。临时测试库使用专用模拟审核信息，测试退出即销毁，不作为正式发布依据。
