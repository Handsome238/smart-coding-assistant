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
    public ObjectNode ask(String user,String task,String operation,String rules,ObjectNode prompt,Instant deadline) {
        if (Thread.currentThread().isInterrupted() || !store.now().isBefore(deadline)) throw SpringModelGateway.unavailable();
        var audit=mapper.createObjectNode().put("taskId",task).put("operation",operation).put("promptVersion","v0")
                .put("requestDigest",ConfirmationRequestHash.of(mapper,prompt)).put("createdAt",store.now().toString());
        try {
            String raw=gateway.generate(new ModelGateway.ModelRequest(operation,rules,prompt.toString(),List.of()));
            if (raw==null || raw.length()>65536) throw invalid();
            var result=mapper.readValue(raw,ObjectNode.class);
            if (result==null) throw invalid();
            audit.put("outputDigest",ConfirmationRequestHash.of(mapper,result)).put("status","RECEIVED");
            return result;
        } catch (java.io.IOException malformed) {
            throw invalid();
        } finally {
            if (!audit.has("status")) audit.put("status","FAILED");
            store.insert(user,"model_call",uid("model"),task,operation,audit);
        }
    }
    static ApiException invalid() { return new ApiException(502,"MODEL_OUTPUT_INVALID","模型返回格式无效，未应用建议"); }
}
