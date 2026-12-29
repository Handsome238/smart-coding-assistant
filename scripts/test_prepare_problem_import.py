#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Unit tests for scripts/prepare_problem_import.py (stdlib unittest only)."""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import prepare_problem_import as ppi  # noqa: E402


def long_entry(**overrides):
    entry = {
        "mode": "JAVA_METHOD",
        "className": "Solution",
        "methodName": "solve",
        "parameters": [{"name": "nums", "type": "int[]"}],
        "returnType": "long",
    }
    entry.update(overrides)
    return entry


def long_case(**overrides):
    case = {
        "caseId": "P900-T01",
        "input": {"nums": [1, 2, 3, 4]},
        "expected": "6",
    }
    case.update(overrides)
    return case


def write_problem(
    root: Path,
    problem_id: str,
    entry: dict,
    cases: object,
    *,
    source: str | None = None,
) -> Path:
    problem_dir = root / problem_id
    problem_dir.mkdir(parents=True)
    problem = {
        "id": problem_id,
        "publicationStatus": "REVIEWED",
        "title": "求和",
        "statement": "给定整数数组，返回元素之和。",
        "problemVersion": 1,
        "testVersion": 1,
        "constraints": ["1 <= nums.length <= 100"],
        "entrySpec": entry,
        "comparator": {"type": "EXACT_JSON", "ignoreOneFinalNewline": False},
    }
    (problem_dir / "problem.json").write_text(
        json.dumps(problem, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    (problem_dir / "cases.json").write_text(
        json.dumps(cases, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    if source is None:
        param_text = ", ".join(
            f"{param['type']} {param['name']}" for param in entry["parameters"]
        )
        source = (
            "public class Solution {\n"
            f"    public {entry['returnType']} {entry['methodName']}({param_text}) {{\n"
            "        return 0;\n"
            "    }\n"
            "}\n"
        )
    (problem_dir / "Solution.java").write_text(source, encoding="utf-8")
    (problem_dir / "verification.md").write_text("验证说明。\n", encoding="utf-8")
    return problem_dir


class JavaTypeSchemaTests(unittest.TestCase):
    def test_long_schema_is_patterned_string(self):
        self.assertEqual(
            ppi.java_type_to_schema("long"),
            {"type": "string", "pattern": ppi.LONG_PATTERN},
        )
        self.assertEqual(ppi.LONG_PATTERN, "^-?(0|[1-9][0-9]*)$")

    def test_long_array_schema_items_are_patterned_strings(self):
        self.assertEqual(
            ppi.java_type_to_schema("long[]"),
            {
                "type": "array",
                "items": {"type": "string", "pattern": ppi.LONG_PATTERN},
            },
        )

    def test_int_and_int_array_schemas_unchanged(self):
        int_schema = {
            "type": "integer",
            "minimum": ppi.JAVA_INT_MIN,
            "maximum": ppi.JAVA_INT_MAX,
        }
        self.assertEqual(ppi.java_type_to_schema("int"), int_schema)
        self.assertEqual(
            ppi.java_type_to_schema("int[]"),
            {"type": "array", "items": int_schema},
        )

    def test_other_supported_types_unchanged(self):
        self.assertEqual(ppi.java_type_to_schema("boolean"), {"type": "boolean"})
        self.assertEqual(ppi.java_type_to_schema("String"), {"type": "string"})
        self.assertEqual(
            ppi.java_type_to_schema("String[]"),
            {"type": "array", "items": {"type": "string"}},
        )


class JavaTemplateTests(unittest.TestCase):
    def test_template_declares_public_solution_class(self):
        template = ppi.build_java_template(long_entry(returnType="int"))
        self.assertIn("public class Solution {", template)
        self.assertIn("public static int solve(int[] nums)", template)

    def test_template_keeps_generated_body(self):
        template = ppi.build_java_template(long_entry())
        self.assertIn("public static long solve(int[] nums)", template)
        self.assertIn("UnsupportedOperationException", template)


class SelectProblemIdsTests(unittest.TestCase):
    def test_default_covers_p001_to_p030(self):
        selected = ppi.select_problem_ids(None)
        self.assertEqual(selected, [f"P{i:03d}" for i in range(1, 31)])
        self.assertEqual(len(selected), 30)

    def test_single_problem_selection(self):
        self.assertEqual(ppi.select_problem_ids("P004"), ["P004"])
        self.assertEqual(ppi.select_problem_ids("P030"), ["P030"])


class ValidateCaseTypesTests(unittest.TestCase):
    def test_accepts_valid_long_decimal_string(self):
        cases = [
            long_case(),
            long_case(caseId="P900-T02", input={"nums": [-1, 0, 1]}, expected="0"),
            long_case(caseId="P900-T03", expected="-9223372036854775808"),
            long_case(caseId="P900-T04", expected="9223372036854775807"),
        ]
        ppi.validate_case_types(long_entry(), cases, "P900")

    def test_accepts_long_parameters_as_decimal_strings(self):
        entry = long_entry(
            parameters=[
                {"name": "a", "type": "long"},
                {"name": "b", "type": "long[]"},
            ]
        )
        cases = [{"caseId": "P900-T01", "input": {"a": "10", "b": ["-2", "3"]},
                  "expected": "8"}]
        ppi.validate_case_types(entry, cases, "P900")

    def test_rejects_numeric_long_expected(self):
        with self.assertRaises(ppi.ImportPreparationError) as ctx:
            ppi.validate_case_types(long_entry(), [long_case(expected=6)], "P900")
        message = str(ctx.exception)
        self.assertIn("P900/P900-T01.expected", message)
        self.assertIn("期望 long", message)
        self.assertIn("实际为 int 值 6", message)

    def test_rejects_numeric_long_input(self):
        entry = long_entry(parameters=[{"name": "a", "type": "long"}],
                           returnType="long")
        cases = [{"caseId": "P900-T01", "input": {"a": 10}, "expected": "10"}]
        with self.assertRaises(ppi.ImportPreparationError) as ctx:
            ppi.validate_case_types(entry, cases, "P900")
        message = str(ctx.exception)
        self.assertIn("P900/P900-T01.input.a", message)
        self.assertIn("期望 long", message)

    def test_rejects_numeric_element_in_long_array(self):
        entry = long_entry(parameters=[{"name": "nums", "type": "long[]"}],
                           returnType="int")
        cases = [{"caseId": "P900-T01", "input": {"nums": ["1", 2]}, "expected": 3}]
        with self.assertRaises(ppi.ImportPreparationError) as ctx:
            ppi.validate_case_types(entry, cases, "P900")
        message = str(ctx.exception)
        self.assertIn("P900/P900-T01.input.nums[1]", message)
        self.assertIn("期望 long", message)

    def test_rejects_invalid_long_format_and_overflow(self):
        for bad in ["01", "1.0", "+1", " 1", "", "1e3"]:
            with self.subTest(value=bad):
                with self.assertRaises(ppi.ImportPreparationError) as ctx:
                    ppi.validate_case_types(long_entry(), [long_case(expected=bad)],
                                            "P900")
                self.assertIn("P900/P900-T01.expected", str(ctx.exception))
        with self.assertRaises(ppi.ImportPreparationError):
            ppi.validate_case_types(
                long_entry(), [long_case(expected="9223372036854775808")], "P900"
            )

    def test_rejects_int_string_and_bool(self):
        entry = long_entry(parameters=[{"name": "n", "type": "int"}], returnType="int")
        for bad in ["3", True, False]:
            with self.subTest(value=bad):
                cases = [{"caseId": "P900-T01", "input": {"n": bad}, "expected": 3}]
                with self.assertRaises(ppi.ImportPreparationError) as ctx:
                    ppi.validate_case_types(entry, cases, "P900")
                self.assertIn("P900/P900-T01.input.n", str(ctx.exception))
                self.assertIn("期望 int", str(ctx.exception))

    def test_rejects_int_out_of_range(self):
        entry = long_entry(parameters=[{"name": "n", "type": "int"}], returnType="int")
        cases = [{"caseId": "P900-T01", "input": {"n": 2147483648}, "expected": 0}]
        with self.assertRaises(ppi.ImportPreparationError) as ctx:
            ppi.validate_case_types(entry, cases, "P900")
        self.assertIn("范围", str(ctx.exception))

    def test_rejects_int_array_string_element(self):
        entry = long_entry(parameters=[{"name": "nums", "type": "int[]"}],
                           returnType="int")
        cases = [{"caseId": "P900-T01", "input": {"nums": [1, "2"]}, "expected": 3}]
        with self.assertRaises(ppi.ImportPreparationError) as ctx:
            ppi.validate_case_types(entry, cases, "P900")
        message = str(ctx.exception)
        self.assertIn("P900/P900-T01.input.nums[1]", message)
        self.assertIn("期望 int", message)

    def test_rejects_bool_for_long_and_string(self):
        entry = long_entry(parameters=[{"name": "flag", "type": "boolean"}],
                           returnType="String")
        cases = [{"caseId": "P900-T01", "input": {"flag": 1}, "expected": True}]
        with self.assertRaises(ppi.ImportPreparationError) as ctx:
            ppi.validate_case_types(entry, cases, "P900")
        self.assertIn("P900/P900-T01.input.flag", str(ctx.exception))

    def test_rejects_missing_and_extra_parameter(self):
        entry = long_entry(parameters=[
            {"name": "nums", "type": "int[]"},
            {"name": "target", "type": "int"},
        ], returnType="int")
        missing = [{"caseId": "P900-T01", "input": {"nums": [1]}, "expected": 1}]
        with self.assertRaises(ppi.ImportPreparationError) as ctx:
            ppi.validate_case_types(entry, missing, "P900")
        self.assertIn("P900/P900-T01.input", str(ctx.exception))
        self.assertIn("缺少参数 target", str(ctx.exception))

        extra = [{"caseId": "P900-T01",
                  "input": {"nums": [1], "target": 1, "other": 2}, "expected": 1}]
        with self.assertRaises(ppi.ImportPreparationError) as ctx:
            ppi.validate_case_types(entry, extra, "P900")
        self.assertIn("多余参数 other", str(ctx.exception))

        not_object = [{"caseId": "P900-T01", "input": [1, 2], "expected": 1}]
        with self.assertRaises(ppi.ImportPreparationError) as ctx:
            ppi.validate_case_types(entry, not_object, "P900")
        self.assertIn("期望参数对象", str(ctx.exception))


class PrepareOneIntegrationTests(unittest.TestCase):
    def test_review_form_binds_all_four_files_and_visibility(self):
        with tempfile.TemporaryDirectory() as tmp:
            folder = write_problem(Path(tmp), "P900", long_entry(), {"cases": [long_case()]})
            spec = folder / "problem.json"
            draft = json.loads(spec.read_text(encoding="utf8"))
            draft["publicationStatus"] = "DRAFT"
            spec.write_text(json.dumps(draft), encoding="utf8")
            record = dict(reviewer="fixture", approved={"P900": ppi.review_digest(folder)})
            payload, _ = ppi.prepare_one(folder, 2, "BASIC", True, approvals=record)
            self.assertTrue(payload["definition_json"]["constraintsConfirmed"])
            for bad in ({}, dict(record, reviewer=" "), dict(record, approved={})):
                with self.assertRaises(ppi.ImportPreparationError):
                    ppi.prepare_one(folder, 2, "BASIC", True, approvals=bad)
            with self.assertRaises(ppi.ImportPreparationError):
                ppi.prepare_one(folder, 1, "BASIC", True, approvals=record)
            (folder / "verification.md").write_text("changed", encoding="utf8")
            with self.assertRaises(ppi.ImportPreparationError):
                ppi.prepare_one(folder, 2, "BASIC", True, approvals=record)

    def test_no_confirmation_for_drafts(self):
        with tempfile.TemporaryDirectory() as tmp:
            folder = write_problem(Path(tmp), "P900", long_entry(), {"cases": [long_case()]})
            spec = folder / "problem.json"
            draft = json.loads(spec.read_text(encoding="utf8"))
            draft["publicationStatus"] = "DRAFT"
            spec.write_text(json.dumps(draft), encoding="utf8")
            with self.assertRaisesRegex(ppi.ImportPreparationError, "尚未人工审核"):
                ppi.prepare_one(folder, 1, "BASIC", True)

    def test_prepare_one_public_template_long_schema_and_public_samples(self):
        with tempfile.TemporaryDirectory() as tmp:
            problem_dir = write_problem(
                Path(tmp),
                "P900",
                long_entry(),
                {"cases": [long_case(), long_case(caseId="P900-T02", expected="0")]},
            )
            payload, warnings = ppi.prepare_one(
                problem_dir=problem_dir,
                public_count=1,
                default_difficulty="BASIC",
                confirm_constraints=True,
            )

        self.assertEqual(payload["problemId"], "P900")
        definition = payload["definition_json"]
        self.assertEqual(
            definition["outputSchema"],
            {"type": "string", "pattern": "^-?(0|[1-9][0-9]*)$"},
        )
        self.assertEqual(definition["inputSchema"]["properties"]["nums"]["type"], "array")
        self.assertTrue(definition["constraintsConfirmed"])
        self.assertIn("public class Solution {", payload["metadata_json"]["template"])
        self.assertEqual(
            [case["visibility"] for case in payload["suite_json"]],
            ["PUBLIC", "HIDDEN"],
        )
        self.assertTrue(any("模板" in warning for warning in warnings))

    def test_prepare_one_rejects_numeric_expected_with_location(self):
        with tempfile.TemporaryDirectory() as tmp:
            problem_dir = write_problem(
                Path(tmp),
                "P900",
                long_entry(),
                {"cases": [long_case(expected=6)]},
            )
            with self.assertRaises(ppi.ImportPreparationError) as ctx:
                ppi.prepare_one(
                    problem_dir=problem_dir,
                    public_count=2,
                    default_difficulty="BASIC",
                    confirm_constraints=True,
                )
        self.assertIn("P900/P900-T01.expected", str(ctx.exception))

    def test_prepare_one_accepts_int_problem_unchanged(self):
        entry = long_entry(returnType="int", methodName="maxValue")
        with tempfile.TemporaryDirectory() as tmp:
            problem_dir = write_problem(
                Path(tmp),
                "P901",
                entry,
                [{"caseId": "P901-T01", "input": {"nums": [3, 8, 2]}, "expected": 8}],
                source=(
                    "public class Solution {\n"
                    "    public int maxValue(int[] nums) { return 0; }\n"
                    "}\n"
                ),
            )
            payload, _ = ppi.prepare_one(
                problem_dir=problem_dir,
                public_count=2,
                default_difficulty="BASIC",
                confirm_constraints=False,
            )
        self.assertEqual(payload["definition_json"]["outputSchema"]["type"], "integer")
        self.assertFalse(payload["definition_json"]["constraintsConfirmed"])
        self.assertEqual(payload["suite_json"][0]["visibility"], "PUBLIC")


class BoundsTest(unittest.TestCase):
    def test_ranges_and_bad_keys(self):
        schema=ppi.java_type_to_schema("int[]")
        ppi.apply_bounds(schema, {"minItems":1,"items":{"maximum":3}}, "nums")
        ppi.check_bounds([3],schema,"nums")
        for case in ([],[4]):
            with self.assertRaises(ppi.ImportPreparationError):
                ppi.check_bounds(case,schema,"nums")
        with self.assertRaises(ppi.ImportPreparationError):
            ppi.apply_bounds(schema, {"minimum":1}, "nums")

    def test_missing_directory_prints_problem(self):
        from unittest.mock import patch
        from contextlib import redirect_stderr
        import io
        errors=io.StringIO()
        with tempfile.TemporaryDirectory() as d, patch.object(ppi,"BANK_DIR",Path(d)), patch.object(sys,"argv",["prepare","--problem","P004"]), redirect_stderr(errors):
            self.assertEqual(ppi.main(),1)
        self.assertIn("P004",errors.getvalue())


if __name__ == "__main__":
    unittest.main()
