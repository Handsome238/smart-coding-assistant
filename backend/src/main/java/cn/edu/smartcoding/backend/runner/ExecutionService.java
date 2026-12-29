package cn.edu.smartcoding.backend.runner;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import cn.edu.smartcoding.backend.evidence.LearningRecords;
import cn.edu.smartcoding.backend.task.TaskEngine;
import java.time.*;
import org.springframework.stereotype.Service;

@Service
public class ExecutionService {
    private final WorkspaceStore store;
    private final RunnerClient client;
    private final LearningRecords learning;
    public ExecutionService(WorkspaceStore store, RunnerClient client, LearningRecords learning) {
        this.store=store; this.client=client; this.learning=learning;
    }
    public record Run(ObjectNode evidence, Runnable publish) {}
    public Run execute(String user, ObjectNode job, Instant deadline) throws Exception {
        long start=System.nanoTime();
        var snapshot=client.execute(job,deadline);
        var key=uid("ev");
        var mode=str(job,"mode");
        var evidence=select(job,CONTEXT+" taskId submissionId codeHash runnerVersion")
                .put("evidenceId",key).put("toolStatus","SUCCESS").putNull("error")
                .put("verdict",str(snapshot,"verdict")).put("toolName",switch(mode) {
                    case "TEST" -> "runTests";
                    case "TRACE" -> "trace";
                    case "COMPILE" -> "compile";
                    default -> "run";
                });
        ObjectNode data;
        ArrayNode events;
        if (mode.equals("TRACE") && "COMPILE_ERROR".equals(snapshot.path("executionStatus").asText())) {
            throw new ApiException(409,"COMPILE_ERROR","代码编译失败，先运行编译检查查看诊断。");
        }
        if (mode.equals("TRACE")) {
            var traceId=job.at("/traceOptions/traceId").asText();
            if (!traceId.equals(snapshot.at("/result/traceId").asText()) || !"NOT_APPLICABLE".equals(str(snapshot,"verdict")))
                throw RunnerClient.unavailable();
            events=client.events(job,deadline);
            data=select(job,CONTEXT+" submissionId codeHash inputRef entrySpec runnerVersion")
                    .put("traceId",traceId).put("evidenceId",key).put("eventCount",events.size())
                    .put("phaseSemantics","BEFORE_LOCATION");
            boolean truncated=false;
            String reason=null;
            for (var e : events) {
                if ("TRUNCATION".equals(e.path("kind").asText())) {
                    truncated=true;
                    reason=e.path("truncationReason").asText("TRACE_DEADLINE");
                } else if (e.path("truncated").asBoolean()) {
                    truncated=true;
                    reason=e.path("truncationReason").asText("VALUE_LIMIT");
                }
            }
            data.put("truncated",truncated).put("status",truncated ? "TRUNCATED" : "COMPLETE")
                    .put("truncationReason",reason);
            data.set("executionStatus",snapshot.get("executionStatus"));
            evidence.put("truncated",truncated);
        } else {
            events=null;
            data=RunResults.map(job,snapshot);
            evidence.put("truncated",data.path("outputTruncated").asBoolean());
        }
        evidence.set("data",data);
        evidence.put("durationMs",Duration.ofNanos(System.nanoTime()-start).toMillis());
        return new Run(evidence,() -> {
            store.insert(user,"evidence",key,str(job,"submissionId"),mode,evidence);
            if (events!=null) {
                String trace=str(data,"traceId");
                store.insert(user,"trace",trace,key,null,data);
                for (var e : events) store.insert(user,"event",trace+"-"+e.get("eventId").asInt(),trace,null,(ObjectNode)e);
            } else learning.executed(user,job,evidence);
        });
    }
    public TaskEngine.Work work(String user, ObjectNode job) {
        return new TaskEngine.Work() {
            private volatile boolean rejected;
            public TaskEngine.Product run(Instant deadline) throws Exception {
                Run output;
                try { output=execute(user,job,deadline); }
                catch (RunnerClient.RejectedJob failure) {
                    rejected=true;
                    throw failure;
                }
                return new TaskEngine.Product("EVIDENCE",str(output.evidence(),"evidenceId"),output.publish());
            }
            public boolean cleanup() { return rejected || client.cancel(str(job,"jobId")); }
        };
    }
}
