package cn.edu.smartcoding.backend.tutor;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import cn.edu.smartcoding.backend.exercise.ConfirmationRequestHash;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;

/** Store the version and digests for audit, without credentials or raw provider errors. */
@Service
public class ModelCalls {
    private final ModelGateway gateway;
    private final ObjectMapper mapper;
    private final WorkspaceStore store;
    public ModelCalls(ModelGateway gateway, ObjectMapper mapper, WorkspaceStore store) {
        this.gateway=gateway; this.mapper=mapper; this.store=store;
    }
    public boolean available() { return gateway.available(); }
    public boolean evidenceEnabled() { return gateway.evidenceEnabled(); }
    public ObjectNode ask(String user,String task,String operation,String rules,ObjectNode prompt,Instant deadline) {
        if (Thread.currentThread().isInterrupted() || !store.now().isBefore(deadline)) throw SpringModelGateway.unavailable();
        long start=System.nanoTime();
        var audit=mapper.createObjectNode().put("taskId",task).put("operation",operation)
                .put("promptVersion",gateway.promptVersion()).put("requestedModel",gateway.modelName())
                .put("evidenceEnabled",gateway.evidenceEnabled()).putNull("model")
                .putNull("promptTokens").putNull("completionTokens").putNull("totalTokens")
                .put("requestDigest",ConfirmationRequestHash.of(mapper,prompt)).put("createdAt",store.now().toString());
        try {
            var generation=gateway.generate(new ModelGateway.ModelRequest(operation,rules,prompt.toString(),List.of()));
            audit.put("model",generation.model()).put("promptTokens",generation.promptTokens())
                    .put("completionTokens",generation.completionTokens()).put("totalTokens",generation.totalTokens());
            String raw=generation.text();
            if (raw==null || raw.length()>65536) throw invalid();
            raw=raw.strip();
            if (raw.matches("(?is)^```(?:json)?[ \\t]*\\r?\\n.*\\r?\\n```$"))
                raw=raw.substring(raw.indexOf('\n')+1,raw.length()-3).strip();
            var result=mapper.readerFor(ObjectNode.class)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .<ObjectNode>readValue(raw);
            if (result==null) throw invalid();
            audit.put("outputDigest",ConfirmationRequestHash.of(mapper,result)).put("status","RECEIVED");
            return result;
        } catch (java.io.IOException malformed) {
            audit.put("errorCode","MODEL_OUTPUT_INVALID");
            throw invalid();
        } catch (ApiException failure) {
            audit.put("errorCode",failure.code());
            throw failure;
        } finally {
            audit.put("durationMs",(System.nanoTime()-start)/1_000_000);
            if (!audit.has("status")) audit.put("status","FAILED");
            store.insert(user,"model_call",uid("model"),task,operation,audit);
        }
    }
    static ApiException invalid() { return new ApiException(502,"MODEL_OUTPUT_INVALID","模型返回格式无效，未应用建议"); }
}
