package cn.edu.smartcoding.backend.tutor;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import cn.edu.smartcoding.backend.submission.Contexts;
import cn.edu.smartcoding.backend.runner.*;
import cn.edu.smartcoding.backend.task.TaskEngine;
import cn.edu.smartcoding.backend.evidence.LearningRecords;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
public class TutorService {
    private static final String RULES = """
        只返回一个 JSON 对象。必需字段 diagnosis（限1000字）、hintLevel（不超过用户要求）、hintText（限2000字）、
        evidenceRefs（只引用所给证据编号）、sourceRefs（空数组）、nextAction（{type:"NONE",label:"继续思考"}，
        或 {type:"EDIT_CODE",label:"修改代码",targetId:当前提交编号}）。无运行证据时只做静态分析。
        自由代码不判断算法正确。没有用户明确请求不要给代码。只有第三级才可附 suggestedCode
        对象，含 baseSubmissionId、baseCodeHash、snippet（仅局部片段）。不得输出完整程序。
        """;
    private final WorkspaceStore store;
    private final ObjectMapper json;
    private final Contexts contexts;
    private final ModelCalls model;
    private final LearningRecords records;
    private final RunnerClient runner;
    private final JobFactory jobs;
    private final ExecutionService execution;
    private final Counterexamples search;

    public TutorService(WorkspaceStore store,ObjectMapper json,Contexts contexts,ModelCalls model,LearningRecords records,
                        RunnerClient runner,JobFactory jobs,ExecutionService execution,Counterexamples search) {
        this.store=store; this.json=json; this.contexts=contexts; this.model=model; this.records=records;
        this.runner=runner; this.jobs=jobs; this.execution=execution; this.search=search;
    }
    void append(String user,String cid,String sid,String text,String reply) {
        String time=store.now().toString(), key=uid("msg");
        var message=json.createObjectNode().put("messageId",key).put("role",reply==null ? "USER" : "ASSISTANT")
                .put("text",text).put("replyId",reply).put("submissionId",sid).put("createdAt",time);
        store.insert(user,"message",key,cid,null,message);
        var conv=store.get(user,"conversation",cid).put("lastSubmissionId",sid).put("updatedAt",time);
        store.update(user,"conversation",cid,conv);
    }
    TaskEngine.Work prepare(String user,String task,ObjectNode sub,ObjectNode body,ArrayNode evidence) {
        String sid=str(sub,"submissionId"), cid=str(body,"conversationId");
        var binding=contexts.resolve(user,sub);
        // A fresh question can reuse existing public results, never another submission's evidence.
        boolean withEvidence=model.evidenceEnabled();
        if (!withEvidence) evidence.removeAll();
        if (withEvidence && evidence.isEmpty()) {
            for (var item : store.recent(user,"evidence",sid,3)) {
                if (Contexts.same(sub,item) && sub.get("codeHash").equals(item.get("codeHash"))
                        && "SUCCESS".equals(item.path("toolStatus").asText())) evidence.add(item);
            }
        }
        var prompt=select(body,"text hintLevel");
        var history=prompt.putArray("previousTurns");
        // Previous replies can quote tool results even when the new request has no refs.
        if (withEvidence) for (var message : store.recent(user,"message",cid,6).reversed()) {
            if (!sid.equals(message.path("submissionId").asText())) continue;
            if (message.hasNonNull("replyId")) {
                var reply=store.get(user,"reply",str(message,"replyId"));
                if (reply.at("/content/hintLevel").asInt()<=body.path("hintLevel").asInt())
                    history.addObject().put("role","ASSISTANT").set("content",reply.get("content"));
            } else history.add(select(message,"role text"));
        }
        prompt.set("submission",sub);
        prompt.set("definition",json.valueToTree(binding.definition()));
        prompt.set("evidence",evidence);
        if (withEvidence && "CUSTOM".equals(str(sub,"sourceType"))) prompt.set("userCases",binding.cases());
        var scopes=new HashSet<String>();
        if (runner.available() && binding.problem()!=null) scopes.addAll(List.of("SAMPLE","ALL"));
        if (runner.available() && binding.problem()==null) for (var row : binding.cases())
            if (row.path("comparisonEligible").asBoolean()) scopes.add("USER_TESTS");
        return new TaskEngine.Work() {
            private volatile ObjectNode job;
            private ExecutionService.Run extra;
            private boolean consumed;
            public boolean cleanup() { return job==null || extra!=null || runner.cancel(str(job,"jobId")); }

            public TaskEngine.Product run(Instant deadline) throws Exception {
                ObjectNode content=null;
                int repairs=0;
                while (model.available()) {
                    boolean mayTest=withEvidence && !consumed && !scopes.isEmpty();
                    String policy=mayTest ? "证据不足时可仅返回 {\"runTests\":{\"submissionId\":当前提交编号,\"testScope\":允许范围之一}}。范围为"+scopes
                            : "当前不可再调用工具，只给教学回复。";
                    try {
                        var answer=model.ask(user,task,"tutor",RULES+policy+(repairs>0 ? "请修正上一轮结构错误。" : ""),prompt,deadline);
                        if (answer.has("runTests")) {
                            if (!mayTest) throw new ApiException(409,"TOOL_BUDGET_EXCEEDED","本轮不再允许补测");
                            consumed=true;
                            fields(answer,"runTests","");
                            var args=answer.get("runTests");
                            fields(args,"submissionId testScope","");
                            if (!sid.equals(str(args,"submissionId")) || !scopes.contains(str(args,"testScope"))) throw mismatch();
                            supplement(str(args,"testScope"),deadline);
                            continue;
                        }
                        validate(user,answer,body,sub,evidence,binding,scopes);
                        content=answer;
                        break;
                    } catch (ApiException e) {
                        if ("TOOL_BUDGET_EXCEEDED".equals(e.code())) throw e;
                        if ("MODEL_UNAVAILABLE".equals(e.code()) || repairs++>=1) break;
                    }
                }
                boolean fallback=content==null;
                if (fallback) content=facts(evidence);
                var key=uid("reply");
                var reply=json.createObjectNode().put("replyId",key).put("conversationId",cid)
                        .put("submissionId",sid).put("deliveryMode",fallback ? "FACT_FALLBACK" : "MODEL")
                        .put("createdAt",store.now().toString());
                reply.set("content",content);
                return new TaskEngine.Product("TUTOR_REPLY",key,() -> {
                    if (extra!=null) extra.publish().run();
                    store.insert(user,"reply",key,cid,null,reply);
                    append(user,cid,sid,null,key);
                    records.activity(user,sub,task,"TUTOR");
                    if (!fallback) records.hint(user,sub,reply.at("/content/hintLevel").asInt());
                });
            }

            private void supplement(String scope,Instant deadline) throws Exception {
                long started=System.nanoTime();
                job=store.locked(user,() -> jobs.build(user,sub,task,scope,null,deadline));
                var audit=select(job,"jobId taskId submissionId testScope runnerVersion");
                try {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    extra=execution.execute(user,job,deadline);
                    evidence.add(extra.evidence());
                    audit.put("status","SUCCESS").put("evidenceId",str(extra.evidence(),"evidenceId"));
                } catch (InterruptedException interrupted) {
                    audit.put("status","CANCELLED");
                    throw interrupted;
                } catch (Exception failure) {
                    if (failure instanceof RunnerClient.RejectedJob) job=null;
                    audit.put("status","FAILED").put("cleaned",cleanup());
                    var tool=select(sub,CONTEXT+" submissionId codeHash").put("toolStatus","FAILED").put("verdict","INCOMPLETE")
                            .putNull("evidenceId").putNull("runnerVersion").putNull("data")
                            .put("durationMs",(System.nanoTime()-started)/1000000).put("truncated",false);
                    String code=failure instanceof ApiException e ? e.code() : "RUNNER_UNAVAILABLE";
                    audit.put("errorCode",code);
                    tool.putObject("error").put("code",code).put("message","补测未完成")
                            .put("retryable",!(failure instanceof ApiException e) || e.retryable());
                    prompt.set("toolFailure",tool);
                } finally {
                    audit.put("durationMs",(System.nanoTime()-started)/1_000_000);
                    store.insert(user,"tool_call",uid("call"),task,scope,audit);
                }
            }
        };
    }

    private ObjectNode facts(ArrayNode evidence) {
        var result=json.createObjectNode().put("hintLevel",1);
        result.putArray("sourceRefs");
        var refs=result.putArray("evidenceRefs");
        if (evidence.isEmpty()) result.put("diagnosis","本次没有可引用的运行证据。");
        else {
            var last=evidence.get(evidence.size()-1);
            refs.add(str(last,"evidenceId"));
            result.put("diagnosis","已记录的工具为 "+str(last,"toolName")+"，结论为 "+str(last,"verdict")+"。");
        }
        result.put("hintText","本次未生成模型提示。请核对题意、输入和现有结果，稍后可重新提问。");
        result.putObject("nextAction").put("type","NONE").put("label","查看已有记录");
        return result;
    }
    private void validate(String user,ObjectNode answer,ObjectNode body,ObjectNode sub,ArrayNode evidence,
                          Contexts.Binding binding,Set<String> scopes) {
        fields(answer,"diagnosis hintLevel hintText evidenceRefs nextAction sourceRefs","suggestedCode");
        long level=number(answer,"hintLevel",1);
        if (level>body.get("hintLevel").asInt() || !answer.path("sourceRefs").isArray() || !answer.get("sourceRefs").isEmpty()
                || !answer.path("evidenceRefs").isArray() || answer.get("evidenceRefs").size()>10) throw ModelCalls.invalid();
        text(answer,"diagnosis",1000);
        text(answer,"hintText",2000);
        Set<String> allowed=new HashSet<>();
        for (var ev : evidence) allowed.add(str(ev,"evidenceId"));
        for (var ref : answer.get("evidenceRefs")) if (!ref.isTextual() || !allowed.remove(ref.asText())) throw ModelCalls.invalid();
        var action=answer.get("nextAction");
        fields(action,"type label","targetId");
        text(action,"label",100);
        var type=str(action,"type");
        String sid=str(sub,"submissionId");
        if (type.equals("NONE")) {
            if (action.has("targetId")) throw ModelCalls.invalid();
        } else if (type.equals("OPEN_TRACE")) {
            var trace=store.get(user,"trace",str(action,"targetId"));
            if (!sid.equals(str(trace,"submissionId"))) throw ModelCalls.invalid();
        } else {
            boolean valid=switch(type) {
                case "EDIT_CODE" -> true;
                case "RUN_INPUT" -> runner.available() && !"EXPLAIN_ONLY".equals(sub.at("/entrySpec/mode").asText());
                case "RUN_ALL" -> scopes.contains("ALL");
                case "RUN_USER_TESTS" -> scopes.contains("USER_TESTS");
                case "REQUEST_REFERENCE" -> binding.problem()!=null && binding.problem().reference().hasNonNull("source");
                case "SEARCH_COUNTEREXAMPLE" -> search.strategy(binding.problem()).isPresent();
                default -> false;
            };
            if (!valid || !sid.equals(str(action,"targetId"))) throw ModelCalls.invalid();
        }
        if (answer.has("suggestedCode")) {
            var patch=answer.get("suggestedCode");
            fields(patch,"baseSubmissionId baseCodeHash snippet","");
            text(patch,"snippet",4000);
            if (level!=3 || !str(body,"text").matches("(?is).*(改|代码片段|修复|写法|fix|snippet).*")
                    || !sid.equals(str(patch,"baseSubmissionId")) || !sub.get("codeHash").equals(patch.get("baseCodeHash"))
                    || str(patch,"snippet").matches("(?s).*\\bclass\\s+(Main|Solution)\\b.*")) throw ModelCalls.invalid();
        }
    }
    private void text(JsonNode value,String name,int max) {
        String s=str(value,name);
        if (s.isBlank() || s.codePointCount(0,s.length())>max) throw ModelCalls.invalid();
    }
}
