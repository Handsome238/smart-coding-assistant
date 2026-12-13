package cn.edu.smartcoding.backend.evidence;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import cn.edu.smartcoding.backend.submission.Contexts;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class LearningRecords {
    private final WorkspaceStore store;
    private final JdbcTemplate db;
    public LearningRecords(WorkspaceStore store, JdbcTemplate db) { this.store=store; this.db=db; }

    private List<ObjectNode> records(String user, String kind, String group, int limit) {
        return db.query("SELECT payload FROM workspace_record WHERE owner_id=? AND kind=?"+
                (group==null ? "" : " AND group_id=?")+" ORDER BY sort_at DESC,record_id DESC LIMIT ?",
                (rs,i) -> store.parse(rs.getString(1)),group==null ? new Object[]{user,kind,limit} : new Object[]{user,kind,group,limit});
    }
    public ObjectNode profile(String user) {
        var result = JsonNodeFactory.instance.objectNode().put("learnerId",user).put("ruleVersion","v1");
        var recent = result.putArray("recentActivities");
        records(user,"activity",null,20).forEach(a -> { a.remove("createdAt"); recent.add(a); });
        var completion = result.putArray("recentCompletions");
        records(user,"completion",null,20).forEach(a -> { a.remove("recordId"); completion.add(a); });
        return result;
    }
    public String hint(String user, ObjectNode sub, int level) {
        String key = uid("learn");
        var event = select(sub,CONTEXT+" submissionId").put("level",level).put("createdAt",store.now().toString());
        store.insert(user,"hint",key,Contexts.resource(sub),str(sub,"sourceType"),event);
        return key;
    }
    public void activity(String user, ObjectNode sub, String task, String type) {
        String now = store.now().toString();
        var event = select(sub,CONTEXT+" submissionId").put("taskId",task).put("activityType",type)
                .put("occurredAt",now).put("createdAt",now);
        store.insert(user,"activity",uid("activity"),Contexts.resource(sub),type,event);
    }
    public void executed(String user, ObjectNode sub, ObjectNode evidence) {
        activity(user,sub,str(evidence,"taskId"),"RUN");
        String resource = Contexts.resource(sub), source = str(sub,"sourceType");
        String verdict = str(evidence,"verdict"), time = store.now().toString();
        boolean passed = Set.of("PASSED_TESTS","PASSED_USER_TESTS").contains(verdict);
        boolean error = !passed && !Set.of("NOT_APPLICABLE","INCOMPLETE").contains(verdict);
        if (error) {
            String key = uid("card");
            var card = select(sub,CONTEXT+" submissionId").put("errorTag",verdict).put("status","OPEN")
                    .put("createdAt",time).put("cardId",key);
            card.putArray("evidenceRefs").add(str(evidence,"evidenceId"));
            store.insert(user,"mistake",key,resource,source,card);
        }
        if (source.equals("FREE_CODE")) return;
        if (passed) for (var card : records(user,"mistake",resource,Integer.MAX_VALUE)) {
            if (Contexts.same(card,sub) && "OPEN".equals(str(card,"status"))) {
                card.put("status",source.equals("CUSTOM") ? "USER_CASES_MATCHED" : "RESOLVED");
                store.update(user,"mistake",str(card,"cardId"),card);
            }
        }
        if (source.equals("CUSTOM")) {
            String status = passed ? "USER_TESTS_MATCHED" : error ? "NEEDS_ATTENTION" : "IN_PROGRESS";
            db.update("""
                UPDATE exercise SET last_practiced_at=?,practice_status=? WHERE owner_learner_id=?
                AND exercise_id=? AND current_exercise_version=? AND current_test_version=?
                """,store.now().atOffset(java.time.ZoneOffset.UTC),status,user,resource,
                sub.get("exerciseVersion").asLong(),sub.get("testVersion").asLong());
        }
        int level = records(user,"hint",resource,Integer.MAX_VALUE).stream()
                .filter(h -> source.equals(str(h,"sourceType"))).mapToInt(h -> h.path("level").asInt()).max().orElse(0);
        String mode = !passed ? "NOT_COMPLETED" : level==4 ? "AFTER_REFERENCE" : level>0 ? "ASSISTED" : "INDEPENDENT";
        var old = records(user,"completion",resource,Integer.MAX_VALUE).stream().filter(c -> Contexts.same(c,sub)).findFirst();
        String key = old.map(c -> str(c,"recordId")).orElseGet(() -> uid("completion"));
        var item = select(sub,CONTEXT+" submissionId").put("recordId",key).put("completionMode",mode)
                .put("maxHintLevel",level).put("validationBasis",evidence.at("/data/validationBasis").asText()).put("updatedAt",time);
        if (old.isPresent()) store.update(user,"completion",key,item);
        else store.insert(user,"completion",key,resource,source,item);
    }
}
