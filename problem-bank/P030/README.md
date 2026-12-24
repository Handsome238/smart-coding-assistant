# P030 两数之和是否等于目标值

## 基本信息

- 题目编号：P030
- 题目名称：两数之和是否等于目标值
- 难度：核心
- 知识点：数组、双重循环枚举
- 发布状态：`DRAFT`

## 题目说明

给定整数数组 nums 和整数 target，判断是否存在两个不同下标 i、j，使 nums[i] + nums[j] 等于 target。

## 输入参数与返回值

- 参数：`int[] nums, int target`
- 返回类型：`boolean`
- Java 入口：`Solution.hasTwoSum(...)`

## 文件说明

| 文件 | 用途 |
|---|---|
| `problem.json` | 题目元数据、题面、入口定义及比较方式 |
| `Solution.java` | 参考实现 |
| `cases.json` | 候选固定测试用例及预期结果 |
| `verification.md` | 静态审阅、覆盖设计与验证状态 |

## 使用与验证说明

本题文件按 P001 提供的 JSON 结构制作。当前测试用例是人工设计的候选数据；参考代码尚未在项目 Runner 中实际编译和执行。导入前应由题库维护者核对 schema 与项目接口。未经实际验证，不应将发布状态改为 `PUBLISHED`。
