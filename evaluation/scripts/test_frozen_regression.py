"""Fast checks for the frozen regression harness. No services, credentials or network."""
import contextlib
import io
import json
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch

if __package__:
    from . import run_frozen_regression as run
else:
    import run_frozen_regression as run

cases = run.extended


class FrozenRegressionTest(unittest.TestCase):
    def test_real_handlers_cover_manifest(self):
        expected = {c["caseId"] for c in run.validate_coverage()}
        self.assertEqual(expected - set(run.NON_DOCKER_CASE_IDS), set(cases.CASES))
        self.assertEqual(35, len(run.DOCKER_RUNNER_CASE_IDS))
        self.assertEqual(14, len(run.DOCKER_RUNNER_CASE_IDS & run.LIVE_MODEL_CASE_IDS))
        with patch.dict(cases.CASES, {"REG-CT-08": None}):
            with self.assertRaises(RuntimeError):
                run.validate_coverage()

    def test_fixture_is_disposable_and_contains_no_plaintext_token(self):
        with tempfile.TemporaryDirectory() as td:
            run.write_fixture_sql(Path(td), "test-token-only")
            sql = next(Path(td).glob("*.sql")).read_text(encoding="utf-8")
        self.assertNotIn("test-token-only", sql)
        self.assertIn("ev-negative", sql)
        self.assertIn("'echo-01',2,2", sql)
        self.assertIn('"strategySet": "array-v1"', sql)

    def dispatch(self, handlers, docker=True, live=None):
        api = SimpleNamespace(new_session=lambda: {})
        with patch.dict(cases.CASES, handlers, clear=True), contextlib.redirect_stdout(io.StringIO()):
            return run.run_extended(api, api, live, SimpleNamespace(), "local", docker)

    def test_blocking_does_not_hide_a_failed_prerequisite(self):
        def broken(s):
            raise AssertionError("wrong verdict")

        def mixed(s):
            s.hint("提示", 1, None, "解释")

        handlers = {"REG-CUR-01": broken, "REG-CUR-02": mixed, "REG-CUR-03": lambda s: None,
                    "REG-FREE-03": broken}
        blocked = self.dispatch(handlers, docker=False)
        self.assertEqual({"BLOCKED"}, {r["status"] for r in blocked.values()})
        results = self.dispatch(handlers)
        self.assertEqual("FAILED", results["REG-CUR-01"]["status"])
        self.assertEqual("BLOCKED", results["REG-CUR-02"]["status"])
        self.assertEqual("PASSED", results["REG-CUR-02"]["prerequisiteChecks"])
        self.assertEqual("PASSED", results["REG-CUR-03"]["status"])
        self.assertEqual("REQUIRES_LIVE_MODEL", results["REG-FREE-03"]["blockedReason"])

    def timeout_history(self, sizes, selected=2, reason="BUDGET_REACHED"):
        # For each size, the strategy runs student, reference, then the student again.
        def candidate(n):
            return {"nums": [1, 3, 5][:n], "target": 2}

        jobs = [dict(jobId=str(i), submissionId="student", input=candidate(n))
                for i, n in enumerate(sizes)]
        statuses = {j["jobId"]: "TIME_LIMIT" for j in jobs}
        data = dict(input=candidate(selected), stopReason=reason,
                    shrink=dict(beforeSize=3, afterSize=selected))
        return jobs, statuses, data

    def test_budget_can_interrupt_the_next_smaller_trial(self):
        # The last singleton timed out once, but only the pair was accepted.
        jobs, statuses, data = self.timeout_history([3, 3, 2, 2, 1])
        cases.verify_timeout_history(jobs, statuses, "student", data)
        data["stopReason"] = "FOUND"
        with self.assertRaises(AssertionError):
            cases.verify_timeout_history(jobs, statuses, "student", data)

    def test_every_accepted_step_requires_two_separate_student_timeouts(self):
        for sizes in ([3, 2, 2, 1], [3, 3, 2, 1, 1], [3, 3, 1, 1]):
            with self.subTest(sizes=sizes), self.assertRaises(AssertionError):
                jobs, statuses, data = self.timeout_history(sizes)
                cases.verify_timeout_history(jobs, statuses, "student", data)

    def test_budget_cannot_discard_a_confirmed_smaller_input(self):
        jobs, statuses, data = self.timeout_history([3, 3, 2, 2, 1, 1])
        with self.assertRaises(AssertionError):
            cases.verify_timeout_history(jobs, statuses, "student", data)

    def test_reference_duplicate_or_other_outcome_cannot_confirm_timeout(self):
        for mutation in ("reference", "duplicate", "different"):
            jobs, statuses, data = self.timeout_history([3, 3, 2, 2])
            if mutation == "reference":
                jobs[-1]["submissionId"] = "ref"
            elif mutation == "duplicate":
                jobs[-1]["jobId"] = jobs[-2]["jobId"]
            else:
                statuses[jobs[-1]["jobId"]] = "RUNTIME_ERROR"
            with self.subTest(mutation=mutation), self.assertRaises(AssertionError):
                cases.verify_timeout_history(jobs, statuses, "student", data)

    def test_confirmed_full_shrink_and_no_shrink(self):
        for sizes, selected, reason in [([3, 3, 2, 2, 1, 1], 1, "FOUND"), ([3, 3], 3, "BUDGET_REACHED")]:
            jobs, statuses, data = self.timeout_history(sizes, selected, reason)
            cases.verify_timeout_history(jobs, statuses, "student", data)

    def test_missing_fields_and_boolean_integer_mixups_fail(self):
        with self.assertRaises(AssertionError):
            cases.fields({}, actual=None)
        with self.assertRaises(AssertionError):
            cases.fields({"matched": 1}, matched=True)

    def test_probe_only_modifies_the_selected_result(self):
        probe = cases.Probe()
        result = dict(status="SUCCEEDED", cleanupState="CLEANED", jobId="j", executionStatus="COMPLETED",
                      result=dict(tests=dict(complete=True, total=2, caseResults=[{}, {}])))
        before = json.dumps(result)
        probe.inspect("GET", result)
        self.assertEqual(before, json.dumps(result))
        probe.fault = "incomplete"
        probe.inspect("GET", result)
        self.assertTrue(probe.injected)
        self.assertEqual("INCOMPLETE", result["verdict"])
        self.assertEqual(1, len(result["result"]["tests"]["caseResults"]))

    def test_no_implicit_live_model_or_silent_required_docker_skip(self):
        for option in ("--live-model", "--docker"):
            with (patch.object(run.sys, "argv", ["regression", "--run", option]),
                  patch.dict(run.os.environ, {}, clear=True), patch.object(run, "docker_ready", return_value=False),
                  patch.object(run, "execute") as execute, contextlib.redirect_stderr(io.StringIO()),
                  self.assertRaises(SystemExit) as raised):
                run.main()
            self.assertEqual(2, raised.exception.code)
            execute.assert_not_called()


if __name__ == "__main__":
    unittest.main()
