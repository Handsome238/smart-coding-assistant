package cn.edu.smartcoding.backend;

import cn.edu.smartcoding.backend.session.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:workspace;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa", "spring.datasource.password=", "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
class WorkspaceApiTest extends WorkspaceRequests {
    @Test void offlineTutorOnlyReportsFactsAndNeverClaimsExecution() throws Exception {
        var source=free();
        String sid=create("submissions",source).get("submissionId").asText();
        source.remove(java.util.List.of("source","language","entrySpec"));
        var conversation=create("tutor/conversations",source);
        String cid=conversation.path("conversationId").asText();
        assertThat(read("tutor/conversations?sourceType=FREE_CODE").at("/items/0/conversationId").asText()).isEqualTo(cid);
        var message=json.createObjectNode().put("conversationId",cid).put("submissionId",sid).put("text","解释代码").put("hintLevel",2);
        var task=request(write("tutor/messages",message,key()),202);
        var result=awaitTask(task);
        var reply=read("tutor/replies/"+result.at("/resultRef/id").asText());
        assertThat(reply.path("deliveryMode").asText()).isEqualTo("FACT_FALLBACK");
        assertThat(reply.at("/content/evidenceRefs").size()).isZero();
        assertThat(read("tutor/conversations/"+cid+"/messages").path("items").size()).isEqualTo(2);
        assertThat(read("tasks?submissionId="+sid).at("/items/0/type").asText()).isEqualTo("TUTOR");
        request(write("submissions/"+sid+"/runs",body("{\"scope\":\"COMPILE\"}"),key()),502);
        request(write("submissions/"+sid+"/reference-view",body("{\"confirmed\":true}"),key()),409);
        login();
        request(get("/api/tasks/"+task.path("taskId").asText()),404);
        request(get("/api/tutor/conversations/"+cid+"/messages"),404);
    }
    @Test void draftAndSubmissionHaveIndependentLifetimes() throws Exception {
        String lookup = "drafts/lookup?sourceType=FREE_CODE&language=java";
        var first = read(lookup);
        assertThat(first.path("exists").asBoolean()).isFalse();
        String url = "/api/drafts/"+first.get("draftKey").asText();
        request(get(url),404);
        var code = free().put("baseRevision",0).put("source","a\r\nb\r");
        var saved = request(put(url).contentType(MediaType.APPLICATION_JSON).content(code.toString()),200);
        assertThat(saved.get("source").asText()).isEqualTo("a\nb\n");
        request(put(url).contentType(MediaType.APPLICATION_JSON).content(code.toString()),409);
        assertThat(read(lookup).path("revision").asLong()).isOne();
        String key = key();
        var sub = request(write("submissions",free(),key),201);
        assertThat(sub.path("codeHash").asText()).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(request(write("submissions",free(),key),201)).isEqualTo(sub);
        request(write("submissions",free().put("source","def"),key),409);
        String sid = sub.get("submissionId").asText();
        create("submissions",free().put("source","changed").put("parentSubmissionId",sid));
        var page = read("submissions?limit=1");
        assertThat(page.at("/items/0/source").isMissingNode()).isTrue();
        var next = read("submissions?limit=1&cursor="+page.path("nextCursor").asText());
        assertThat(next.at("/items/0/submissionId").asText()).isEqualTo(sid);
        request(get("/api/submissions?sourceType=CUSTOM&limit=1&cursor="+page.path("nextCursor").asText()),400);
        assertThat(read("submissions/"+sid)).isEqualTo(sub);
        assertThat(request(get(url),200)).isEqualTo(saved);
        var input = create("submissions/"+sid+"/inputs",body("{\"value\":{\"stdin\":\"x\"}}"));
        request(write("submissions/"+sid+"/inputs",body("{\"value\":{\"stdin\":3}}"),key()),400);
        login();
        request(get(url),404);
        request(get("/api/submissions/"+sid),404);
        request(get("/api/inputs/"+input.get("inputRef").asText()),404);
        request(write("submissions",free().put("parentSubmissionId",sid),key()),404);
    }
    @Test void rejectsSpoofedContextsUnsupportedEntriesAndOversizedSource() throws Exception {
        var bad = free();
        bad.remove("problemId");
        request(write("submissions",bad,key()),400);
        request(write("submissions",free().put("exerciseId","ex-1"),key()),400);
        request(write("submissions",free().put("source","中".repeat(22000)),key()),413);
        request(write("submissions",free().put("language","c"),key()),403);
        var snippet = free();
        snippet.putObject("entrySpec").put("mode","EXPLAIN_ONLY").putNull("methodName")
                .putNull("className").putNull("returnType").putArray("parameters");
        var sub = create("submissions",snippet);
        request(write("submissions/"+sub.get("submissionId").asText()+"/inputs",body("{\"value\":{}}"),key()),409);
        var method = free();
        method.putObject("entrySpec").put("mode","JAVA_METHOD").put("methodName","solve")
                .put("className","Solution").put("returnType","long").putArray("parameters")
                .addObject().put("name","x").put("type","long[]");
        String path = "submissions/"+create("submissions",method).path("submissionId").asText()+"/inputs";
        request(write(path,body("{\"value\":{\"x\":[1]}}"),key()),400);
        create(path,body("{\"value\":{\"x\":[\"9223372036854775807\"]}}"));
    }
}

abstract class WorkspaceRequests {
    ObjectNode awaitTask(ObjectNode task) throws Exception {
        var t = awaitTerminal(task);
        assertThat(t.get("state").asText()).as(t.toString()).isEqualTo("SUCCEEDED");
        return t;
    }
    ObjectNode awaitTerminal(ObjectNode task) throws Exception {
        String url="tasks/"+task.path("taskId").asText();
        for (int i=0;i<70;i++) {
            var t=read(url);
            if (t.hasNonNull("finishedAt")) {
                return t;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Task did not finish");
    }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired SessionService sessions;
    String token;
    @BeforeEach void login() {
        token = sessions.create(key(),key(),new CreateSessionRequest("练习者")).accessToken();
    }
    String key() { return UUID.randomUUID().toString(); }
    ObjectNode body(String text) throws Exception { return json.readValue(text,ObjectNode.class); }
    ObjectNode request(MockHttpServletRequestBuilder req, int status) throws Exception {
        var response = mvc.perform(req.header("Authorization","Bearer "+token)).andReturn().getResponse();
        var envelope = json.readTree(response.getContentAsByteArray());
        assertThat(response.getStatus()).as(envelope.toString()).isEqualTo(status);
        return (ObjectNode)(status<400 ? envelope.get("data") : envelope);
    }
    MockHttpServletRequestBuilder write(String path, JsonNode payload, String key) {
        return post("/api/"+path).header("Idempotency-Key",key).contentType(MediaType.APPLICATION_JSON).content(payload.toString());
    }
    ObjectNode create(String path, JsonNode payload) throws Exception { return request(write(path,payload,key()),201); }
    ObjectNode read(String path) throws Exception { return request(get("/api/"+path),200); }
    ObjectNode free() throws Exception {
        return body("""
            {"sourceType":"FREE_CODE","problemId":null,"problemVersion":null,"exerciseId":null,
            "exerciseVersion":null,"testVersion":null,"language":"java","source":"abc",
            "entrySpec":{"mode":"JAVA_MAIN","className":"Main","methodName":"main","returnType":"void",
            "parameters":[{"name":"args","type":"String[]"}]}}
            """);
    }
}
