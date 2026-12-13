package cn.edu.smartcoding.backend.runner;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import static cn.edu.smartcoding.backend.runner.RunnerClient.unavailable;
import java.util.*;

/** Derive the public verdict from the scheduled scope and the individual results. */
public final class RunResults {
    private RunResults() {}
    private static final Set<String> FAILURES = Set.of("RUNTIME_ERROR","TIME_LIMIT","OUTPUT_LIMIT","MEMORY_LIMIT");

    public static ObjectNode map(ObjectNode job, ObjectNode response) {
        String mode = str(job,"mode");
        String scope = switch(mode) {
            case "TEST" -> str(job,"testScope");
            case "RUN" -> "CUSTOM";
            default -> "COMPILE";
        };
        String status = str(response,"executionStatus");
        var result = response.path("result");
        var data = context(job).put("scope",scope).put("executionStatus",status).put("validationBasis","NONE")
                .put("stdout","").put("stderr","").put("durationMs",0).put("outputTruncated",false);
        var diagnostics = data.putArray("diagnostics");
        if (!result.path("diagnostics").isArray()) throw unavailable();
        for (var d : result.get("diagnostics")) {
            if (!Set.of("Solution.java","Main.java").contains(str(d,"source"))) throw unavailable();
            diagnostics.add(select(d,"severity code message source line column"));
        }
        var cases = data.putArray("cases");
        var planned = job.at("/testSuite/cases");
        int total = mode.equals("RUN") ? 1 : planned.size();
        int eligible=0, compared=0, matched=0, executed=0;
        boolean hidden = false;
        for (var c : planned) {
            if (c.path("comparisonEligible").asBoolean()) eligible++;
            hidden |= "HIDDEN".equals(str(c,"visibility"));
        }
        String verdict = "NOT_APPLICABLE";
        if (mode.equals("COMPILE")) data.put("durationMs",number(result,"compileDurationMs",0));
        if ("COMPILE_ERROR".equals(status)) {
            verdict = status;
        } else if (mode.equals("RUN")) {
            var run = result.path("run");
            RunnerClient.verify(job,run,"inputRef");
            if (!status.equals("COMPLETED") && !FAILURES.contains(status)) throw unavailable();
            executed = 1;
            if (!status.equals("COMPLETED")) verdict = status;
            data.put("validationBasis","OBSERVATION");
            copyOutput(data,run,false);
            var c = cases.addObject().put("caseId",str(job,"inputRef")).put("visibility","PUBLIC")
                    .put("inputRef",str(job,"inputRef")).put("expectedProvided",false).putNull("expected")
                    .putNull("expectedSource").put("verificationStatus","UNVERIFIED").put("comparisonEligible",false)
                    .putNull("matched").put("verdict",verdict);
            var actual = c.putObject("actual").put("executionStatus",status).put("stderr",str(run,"stderr"));
            actual.set("value",status.equals("COMPLETED") ?
                    run.get("JAVA_MAIN".equals(job.at("/entrySpec/mode").asText()) ? "stdout" : "returnValue") : null);
        } else if (mode.equals("TEST")) {
            var tests = result.path("tests");
            if (!scope.equals(str(tests,"scope")) || !tests.path("caseResults").isArray() || total!=number(tests,"total",1))
                throw unavailable();
            copyOutput(data,tests,hidden);
            boolean custom = scope.equals("USER_TESTS");
            data.put("validationBasis",custom ? "USER_CASES" : scope.equals("ALL") ? "CURATED_SUITE" : "OBSERVATION");
            for (var row : tests.path("caseResults")) {
                if (executed>=total) throw unavailable();
                var expected = planned.get(executed++);
                RunnerClient.verify(expected,row,"caseId visibility inputRef comparisonEligible expectedProvided expectedSource verificationStatus");
                var c = select(expected,"caseId visibility inputRef expectedProvided expectedSource verificationStatus comparisonEligible expected");
                var outcome = str(row,"executionStatus");
                boolean compare = expected.get("comparisonEligible").asBoolean();
                boolean visible = "PUBLIC".equals(str(expected,"visibility"));
                if (!visible) c.putNull("expected");
                c.set("actual",visible && row.hasNonNull("actual") ? select(row.get("actual"),"executionStatus value stderr") : null);
                c.putNull("matched");
                String itemVerdict = "NOT_APPLICABLE";
                if (FAILURES.contains(outcome)) itemVerdict = outcome;
                else if (!"COMPLETED".equals(outcome)) throw unavailable();
                else if (compare) {
                    if (!row.path("matched").isBoolean()) throw unavailable();
                    if (visible) {
                        var actual = row.path("actual");
                        if (!"COMPLETED".equals(actual.path("executionStatus").asText()) || !actual.hasNonNull("value")
                                || compareValue(expected,actual.get("value"))!=row.get("matched").asBoolean()) throw unavailable();
                    }
                    compared++;
                    c.set("matched",row.get("matched"));
                    if (row.get("matched").asBoolean()) matched++;
                    else itemVerdict = custom ? "EXPECTED_MISMATCH" : "WRONG_ANSWER";
                } else if (row.hasNonNull("matched")) throw unavailable();
                cases.add(c.put("verdict",itemVerdict));
                if (verdict.equals("NOT_APPLICABLE")) verdict = itemVerdict;
            }
            if (executed!=number(tests,"executed",0) || compared!=number(tests,"compared",0) ||
                    matched!=number(tests,"matched",0) || matched!=number(tests,"passed",0) ||
                    eligible!=number(tests,"comparisonTotal",0) || total-eligible!=number(tests,"observationTotal",0) ||
                    !tests.path("complete").isBoolean() || tests.get("complete").asBoolean()!=(executed==total)) throw unavailable();
            if (executed<total && (custom || verdict.equals("NOT_APPLICABLE"))) verdict="INCOMPLETE";
            else if (verdict.equals("NOT_APPLICABLE") && eligible>0 && matched==eligible && executed==total) {
                if (!status.equals("COMPLETED")) throw unavailable();
                if (custom) verdict="PASSED_USER_TESTS";
                else if (scope.equals("ALL")) verdict="PASSED_TESTS";
            }
        } else if (!"COMPLETED".equals(status)) throw unavailable();
        if (!verdict.equals(str(response,"verdict"))) throw unavailable();
        data.putObject("summary").put("total",total).put("executed",executed).put("passed",matched)
                .put("comparisonTotal",eligible).put("compared",compared).put("matched",matched)
                .put("observationTotal",total-eligible);
        return data.put("verdict",verdict);
    }
    private static boolean compareValue(JsonNode planned, JsonNode actual) {
        var expected = planned.get("expected");
        if ("EXACT_JSON".equals(planned.at("/comparator/type").asText())) return expected.equals(actual);
        if (!expected.isTextual() || !actual.isTextual()) throw unavailable();
        boolean trim = planned.at("/comparator/ignoreOneFinalNewline").asBoolean();
        return normalize(expected.textValue(),trim).equals(normalize(actual.textValue(),trim));
    }
    private static String normalize(String text, boolean trim) {
        String value = text.replace("\r\n","\n").replace('\r','\n');
        return trim && value.endsWith("\n") ? value.substring(0,value.length()-1) : value;
    }
    private static void copyOutput(ObjectNode data, JsonNode from, boolean redact) {
        data.put("stdout",redact ? "" : str(from,"stdout")).put("stderr",redact ? "" : str(from,"stderr"))
                .put("durationMs",number(from,"durationMs",0)).put("outputTruncated",from.path("outputTruncated").asBoolean());
    }
}
