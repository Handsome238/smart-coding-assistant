package cn.edu.smartcoding.backend.exercise;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import cn.edu.smartcoding.backend.tutor.ModelGateway;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
public class SuggestionSource {
    private final WorkspaceStore store;
    private final ModelGateway model;
    public SuggestionSource(WorkspaceStore store, ModelGateway model) { this.store=store; this.model=model; }

    public void apply(String user,String exercise,long revision,String extraction) {
        var result=store.find(user,"extraction",extraction).orElseThrow(() -> {
            if (!model.available()) return new ApiException(403,"FEATURE_DISABLED","模型提取未启用");
            return missing();
        });
        if (!exercise.equals(str(result,"exerciseId"))) throw mismatch();
        if (result.get("sourceDraftRevision").asLong()!=revision)
            throw new ApiException(409,"EXTRACTION_STALE","题面已修改，请重新提取或手动整理");
        for (var row : result.path("testSuggestions")) {
            var copy=(ObjectNode)row.deepCopy();
            copy.put("exerciseId",exercise).put("revision",revision+1);
            store.insert(user,"suggestion",str(row,"suggestionId"),exercise,null,copy);
        }
    }
    public void confirm(String user,String exercise,long revision,String extraction) {
        var result=store.get(user,"extraction",extraction);
        if (!exercise.equals(str(result,"exerciseId")) || number(result,"sourceDraftRevision",1)!=revision-1)
            throw mismatch();
        for (var item : result.path("testSuggestions")) {
            var key=str(item,"suggestionId");
            var original=store.get(user,"suggestion",key);
            if (!exercise.equals(str(original,"exerciseId")) || number(original,"revision",1)!=revision) throw mismatch();
            store.update(user,"suggestion",key,original.put("confirmedRevision",revision+1));
        }
    }

    public Map<String,JsonNode> allowed(String user, String exercise, long revision, List<ExerciseTestCases.Write> writes) {
        var allowed=new HashMap<String,JsonNode>();
        if (writes!=null) for (var w : writes) {
            if (w==null || w.suggestionId()==null) continue;
            var row=store.find(user,"suggestion",w.suggestionId()).orElseThrow(() -> {
                if (!model.available()) return new ApiException(403,"FEATURE_DISABLED","模型建议未启用");
                return missing();
            });
            if (!exercise.equals(str(row,"exerciseId")) ||
                    (revision!=row.get("revision").asLong() && revision!=row.path("confirmedRevision").asLong(-1)))
                throw mismatch();
            allowed.put(w.suggestionId(),row);
        }
        return allowed;
    }
}
