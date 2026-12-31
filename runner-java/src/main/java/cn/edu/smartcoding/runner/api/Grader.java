package cn.edu.smartcoding.runner.api;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/** Only the worker holds the suite and chooses verdicts. The sandbox receives one input. */
@Service
final class Grader {
    private final Sandbox sandbox;
    private final ObjectMapper mapper;
    record Outcome(ObjectNode fields,ArrayNode events) {}
    Grader(Sandbox sandbox,ObjectMapper mapper) { this.sandbox=sandbox; this.mapper=mapper; }

    Outcome execute(ObjectNode job,Instant end,Consumer<String> stage) throws Exception {
        boolean main="JAVA_MAIN".equals(job.at("/entrySpec/mode").asText());
        String file=main?"Main.java":"Solution.java";
        var dir=sandbox.workspace(file,job.get("sourceCode").asText());
        try {
            var compile=sandbox.invoke(dir,file,new byte[0],end);
            var fields=mapper.createObjectNode().put("executionStatus","COMPLETED").put("verdict","NOT_APPLICABLE");
            var result=fields.putObject("result").put("compileDurationMs",compile.millis())
                    .putNull("run").putNull("tests").putNull("traceId");
            var diagnostics=result.putArray("diagnostics");
            if (!"COMPLETED".equals(compile.status())) {
                if (compile.exitCode()!=1) throw new IOException("Compiler unavailable");
                var matcher=Pattern.compile("(?m)^"+Pattern.quote(file)+":(\\d+): (.+)$(?:\\R[^\\r\\n]*\\R([ \\t]*)\\^)?").matcher(compile.stderr());
                while (matcher.find() && diagnostics.size()<20) {
                    var diagnostic=diagnostics.addObject().put("source",file).put("line",Integer.parseInt(matcher.group(1)))
                            .putNull("column").put("code","JAVAC").put("severity","ERROR").put("message",matcher.group(2));
                    // javac echoes the source line followed by an indented caret.
                    if (matcher.group(3)!=null) diagnostic.put("column",matcher.group(3).length()+1);
                }
                if (diagnostics.isEmpty()) throw new IOException("Compiler failed without student diagnostics");
                fields.put("executionStatus","COMPILE_ERROR").put("verdict","COMPILE_ERROR");
                return new Outcome(fields,null);
            }
            String mode=job.get("mode").asText();
            if ("TRACE".equals(mode)) {
                stage.accept("TRACE");
                var spec=job.deepCopy().retain("entrySpec","input","traceOptions","submissionId","inputRef");
                var trace=sandbox.invoke(dir,Sandbox.TRACER,mapper.writeValueAsBytes(spec),end);
                if (!"COMPLETED".equals(trace.status())) throw new IOException("Trace process failed");
                var payload=mapper.readTree(trace.stdout());
                var events=(ArrayNode)payload.required("events");
                fields.set("executionStatus",payload.required("executionStatus"));
                result.set("traceId",job.at("/traceOptions/traceId"));
                return new Outcome(fields,events);
            }
            if ("RUN".equals(mode)) {
                stage.accept("EXECUTE");
                var run=run(dir,job,job,main,end);
                var status=run.remove("executionStatus").asText();
                fields.put("executionStatus",status);
                if (!"COMPLETED".equals(status)) fields.put("verdict",status);
                result.set("run",run);
            } else if ("TEST".equals(mode)) {
                stage.accept("EXECUTE");
                test(dir,job,main,end,fields,result.putObject("tests"));
            }
            return new Outcome(fields,null);
        } finally {
            stage.accept("CLEANUP");
            sandbox.remove(dir);
        }
    }
    private ObjectNode run(Path dir,ObjectNode job,JsonNode row,boolean main,Instant end) throws Exception {
        var input=row.get("input");
        byte[] bytes;
        if (main) bytes=input.get("stdin").asText().getBytes(StandardCharsets.UTF_8);
        else {
            var spec=mapper.createObjectNode();
            spec.set("entrySpec",job.get("entrySpec"));
            spec.set("input",input);
            bytes=mapper.writeValueAsBytes(spec);
        }
        var output=sandbox.invoke(dir,main?"Main":Sandbox.BRIDGE,bytes,end);
        String status=output.status();
        var data=mapper.createObjectNode().put("stdout",output.stdout()).put("stderr",output.stderr())
                .put("outputTruncated","OUTPUT_LIMIT".equals(status)).put("durationMs",output.millis()).putNull("returnValue");
        data.set("inputRef",row.get("inputRef"));
        if (output.exitCode()<0) data.putNull("exitCode"); else data.put("exitCode",output.exitCode());
        if (!main && "COMPLETED".equals(status)) {
            try {
                int separator=output.stdout().lastIndexOf('\n');
                if (separator<0) throw new IOException();
                data.put("stdout",output.stdout().substring(0,separator));
                JsonNode value=mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .readTree(output.stdout().substring(separator+1));
                if (value==null || !JobContract.valid(job.at("/entrySpec/returnType").asText(),value,null))
                    throw new IOException();
                data.set("returnValue",value);
            } catch (IOException invalid) {
                data.put("stderr","未获得符合入口类型的返回值");
                status="RUNTIME_ERROR";
            }
        }
        return data.put("executionStatus",status);
    }
    private void test(Path dir,ObjectNode job,boolean main,Instant end,ObjectNode fields,ObjectNode tests) throws Exception {
        String scope=job.get("testScope").asText();
        boolean personal="USER_TESTS".equals(scope);
        var cases=job.at("/testSuite/cases");
        var rows=tests.putArray("caseResults");
        int comparable=0,compared=0,passed=0,failed=0;
        long duration=0;
        boolean truncated=false;
        for (var plan:cases) {
            var run=run(dir,job,plan,main,end);
            String status=run.get("executionStatus").asText();
            boolean visible="PUBLIC".equals(plan.get("visibility").asText());
            boolean compare=plan.get("comparisonEligible").asBoolean();
            if (compare) comparable++;
            duration+=run.get("durationMs").asLong();
            truncated|=run.get("outputTruncated").asBoolean();
            var row=((ObjectNode)plan).deepCopy().retain("caseId","visibility","inputRef","comparisonEligible",
                    "expectedProvided","expectedSource","verificationStatus","expected")
                    .put("executionStatus",status).putNull("matched").putNull("actual");
            JsonNode value=run.get(main?"stdout":"returnValue");
            if (!visible) row.putNull("expected");
            else row.putObject("actual").put("executionStatus",status).put("stderr",run.get("stderr").asText())
                    .set("value","COMPLETED".equals(status)?value:null);
            String failure=null;
            if (!"COMPLETED".equals(status)) {
                failure=status;
                if (fields.get("executionStatus").asText().equals("COMPLETED")) fields.put("executionStatus",status);
            } else if (compare) {
                compared++;
                boolean strip=plan.at("/comparator/ignoreOneFinalNewline").asBoolean();
                boolean match=main ? normalize(value.asText(),strip).equals(normalize(plan.get("expected").asText(),strip))
                        : value.equals(plan.get("expected"));
                row.put("matched",match);
                if (match) passed++;
                else failure=personal?"EXPECTED_MISMATCH":"WRONG_ANSWER";
            }
            if (failure!=null) {
                if (failed==0) fields.put("verdict",failure);
                failed++;
            }
            rows.add(row);
        }
        if (failed==0 && !"SAMPLE".equals(scope)) fields.put("verdict",personal?"PASSED_USER_TESTS":"PASSED_TESTS");
        tests.put("scope",scope).put("executed",rows.size()).put("total",cases.size()).put("passed",passed)
                .put("failed",failed).put("skipped",0).put("comparisonTotal",comparable).put("compared",compared)
                .put("matched",passed).put("observationTotal",cases.size()-comparable).put("complete",true)
                .put("durationMs",duration).put("stdout","").put("stderr","").put("outputTruncated",truncated)
                .put("validationBasis",personal?"USER_CASES":"SAMPLE".equals(scope)?"OBSERVATION":"CURATED_SUITE");
    }
    private static String normalize(String text,boolean strip) {
        String value=text.replace("\r\n","\n").replace('\r','\n');
        return strip && value.endsWith("\n")?value.substring(0,value.length()-1):value;
    }
}
