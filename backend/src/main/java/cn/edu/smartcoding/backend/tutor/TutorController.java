package cn.edu.smartcoding.backend.tutor;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import cn.edu.smartcoding.backend.submission.Contexts;
import cn.edu.smartcoding.backend.config.AppProperties;
import cn.edu.smartcoding.backend.exercise.ConfirmationRequestHash;
import cn.edu.smartcoding.backend.task.TaskEngine;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/tutor")
public class TutorController {
    private final WorkspaceStore store;
    private final Contexts contexts;
    private final ObjectMapper json;
    private final AppProperties config;
    private final TaskEngine engine;
    private final TutorService tutor;
    public TutorController(WorkspaceStore store, Contexts contexts, ObjectMapper json, AppProperties config,
                           TaskEngine engine, TutorService tutor) {
        this.store=store; this.contexts=contexts; this.json=json; this.config=config; this.engine=engine; this.tutor=tutor;
    }
    @PostMapping("/conversations")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<ObjectNode> create(@RequestBody ObjectNode body,HttpServletRequest req) {
        fields(body,CONTEXT,"");
        String user=owner(req);
        return ok(req,store.post(req,body,() -> {
            contexts.resolve(user,body);
            String id=uid("conv"), time=store.now().toString();
            var conversation=context(body).put("conversationId",id).put("createdAt",time).put("updatedAt",time).putNull("lastSubmissionId");
            store.insert(user,"conversation",id,ConfirmationRequestHash.of(json,body),null,conversation);
            return conversation;
        }));
    }
    @GetMapping("/conversations")
    ApiResponse<ObjectNode> list(HttpServletRequest req) {
        var c=contexts.fromQuery(req,"cursor limit");
        return ok(req,store.page(req,"conversation",ConfirmationRequestHash.of(json,c),null));
    }
    @GetMapping("/conversations/{key}/messages")
    ApiResponse<ObjectNode> messages(@PathVariable String key,HttpServletRequest req) {
        query(req,"cursor limit");
        store.get(owner(req),"conversation",key);
        return ok(req,store.page(req,"message",key,null));
    }
    @GetMapping("/replies/{key}")
    ApiResponse<ObjectNode> reply(@PathVariable String key,HttpServletRequest req) {
        query(req,"");
        return ok(req,store.get(owner(req),"reply",key));
    }
    @PostMapping("/messages")
    @ResponseStatus(HttpStatus.ACCEPTED)
    ApiResponse<ObjectNode> ask(@RequestBody ObjectNode body,HttpServletRequest req) {
        fields(body,"conversationId submissionId text hintLevel","evidenceRefs");
        String user=owner(req);
        return ok(req,store.post(req,body,() -> {
            String cid=str(body,"conversationId"), sid=str(body,"submissionId"), text=str(body,"text");
            if (text.isBlank() || text.codePointCount(0,text.length())>4000 || number(body,"hintLevel",1)>3) throw bad("message");
            var conversation=store.get(user,"conversation",cid);
            var sub=store.get(user,"submission",sid);
            if (!Contexts.same(conversation,sub)) throw mismatch();
            var evidence=json.createArrayNode();
            if (body.has("evidenceRefs")) {
                var refs=body.get("evidenceRefs");
                if (!refs.isArray() || refs.size()>10) throw bad("evidenceRefs");
                Set<String> used=new HashSet<>();
                for (var ref : refs) {
                    if (!ref.isTextual() || !used.add(ref.asText())) throw bad("evidenceRefs");
                    var e=store.get(user,"evidence",ref.asText());
                    if (!Contexts.same(sub,e) || !sid.equals(str(e,"submissionId")) || !e.get("codeHash").equals(sub.get("codeHash"))
                            || !"SUCCESS".equals(str(e,"toolStatus"))) throw new ApiException(422,"EVIDENCE_INVALID","证据与代码版本不符");
                    evidence.add(e);
                }
            }
            String task=uid("t");
            var work=tutor.prepare(user,task,sub,body,evidence);
            tutor.append(user,cid,sid,text,null);
            return engine.enqueue(user,sub,task,"TUTOR",cid,store.now().plusMillis(config.limits().tutorMs()),work);
        }));
    }
}
