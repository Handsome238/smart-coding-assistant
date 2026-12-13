package cn.edu.smartcoding.backend.submission;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import cn.edu.smartcoding.backend.config.AppProperties;
import cn.edu.smartcoding.backend.exercise.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.springframework.stereotype.Service;

@Service
public class CodeService {
    private final WorkspaceStore store;
    private final Contexts contexts;
    private final ExerciseDefinitionValidator definitions;
    private final ExerciseTestCaseValidator inputs;
    private final ObjectMapper mapper;
    private final AppProperties config;

    public CodeService(WorkspaceStore store, Contexts contexts, ExerciseDefinitionValidator definitions,
                       ExerciseTestCaseValidator inputs, ObjectMapper mapper, AppProperties config) {
        this.store = store;
        this.contexts = contexts;
        this.definitions = definitions;
        this.inputs = inputs;
        this.mapper = mapper;
        this.config = config;
    }

    private String hash(String text) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private String draftKey(String user, ObjectNode c) {
        return hash(user + ":java:" + context(c));
    }
    public ObjectNode lookup(String user, ObjectNode c) {
        String key = draftKey(user,c);
        var found = store.find(user,"draft",key);
        return mapper.createObjectNode().put("draftKey",key).put("exists",found.isPresent())
                .put("revision",found.map(d -> d.get("revision").longValue()).orElse(0L));
    }
    private ObjectNode code(String user, ObjectNode body) {
        Contexts.language(str(body,"language"));
        var binding = contexts.resolve(user,body);
        ExerciseDefinition.EntrySpec spec;
        try { spec = mapper.treeToValue(body.get("entrySpec"),ExerciseDefinition.EntrySpec.class); }
        catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw bad("entrySpec"); }
        if (spec == null) throw bad("entrySpec");
        if (binding.definition()!=null && !spec.equals(binding.definition().entrySpec())) throw mismatch();
        if ("EXPLAIN_ONLY".equals(spec.mode())) {
            if (spec.className()!=null || spec.methodName()!=null || spec.returnType()!=null ||
                    spec.parameters()==null || !spec.parameters().isEmpty()) throw bad("entrySpec");
        } else definitions.entryTypes(spec);
        String source = str(body,"source").replace("\r\n","\n").replace('\r','\n');
        if (!StandardCharsets.UTF_8.newEncoder().canEncode(source)) throw bad("source");
        if (source.getBytes(StandardCharsets.UTF_8).length > config.limits().sourceBytes())
            throw new ApiException(413,"PAYLOAD_TOO_LARGE","代码超过限制");
        return select(body,CONTEXT+" entrySpec language").put("source",source);
    }
    public ObjectNode save(String user, String key, ObjectNode body) {
        fields(body,CONTEXT+" entrySpec language source baseRevision","");
        var draft = code(user,body);
        long base = number(body,"baseRevision",0);
        if (!draftKey(user,draft).equals(id(key))) throw mismatch();
        return store.locked(user,() -> {
            var current = store.find(user,"draft",key);
            if (current.map(d -> d.get("revision").longValue()).orElse(0L) != base || base == 9007199254740991L)
                throw new ApiException(409,"VERSION_CONFLICT","代码已更新，请重新读取并合并");
            draft.put("draftKey",key).put("revision",base+1).put("updatedAt",store.now().toString());
            if (current.isEmpty()) store.insert(user,"draft",key,null,null,draft);
            else store.update(user,"draft",key,draft);
            return draft;
        });
    }
    public ObjectNode submit(String user, ObjectNode body) {
        fields(body,CONTEXT+" entrySpec language source","parentSubmissionId");
        var sub = code(user,body);
        var source = str(sub,"source");
        if (source.isEmpty()) throw bad("source");
        String parent = null;
        if (body.hasNonNull("parentSubmissionId")) {
            parent = str(body,"parentSubmissionId");
            var previous = store.get(user,"submission",parent);
            if (!Contexts.resource(previous).equals(Contexts.resource(sub)) ||
                    !previous.get("sourceType").equals(sub.get("sourceType"))) throw mismatch();
        }
        var key = uid("s");
        sub.put("submissionId",key).put("codeHash",hash(source)).put("parentSubmissionId",parent)
                .put("createdAt",store.now().toString());
        store.insert(user,"submission",key,Contexts.resource(sub),str(sub,"sourceType"),sub);
        return sub;
    }
    public ObjectNode input(String user, ObjectNode sub, JsonNode value, String origin) {
        var entry = mapper.convertValue(sub.get("entrySpec"),ExerciseDefinition.EntrySpec.class);
        if ("EXPLAIN_ONLY".equals(entry.mode())) throw unsupported();
        var binding = contexts.resolve(user,sub);
        inputs.checkInput(entry,binding.definition(),value);
        if (binding.problem()!=null) binding.problem().domain(value);
        return register(user,sub,value,origin);
    }
    public ObjectNode register(String user, ObjectNode sub, JsonNode value, String origin) {
        String key = uid("inp");
        var data = context(sub).put("inputRef",key).put("origin",origin)
                .put("submissionId",str(sub,"submissionId")).put("createdAt",store.now().toString());
        data.set("value",value);
        store.insert(user,"input",key,str(sub,"submissionId"),origin,data);
        return data;
    }
}
