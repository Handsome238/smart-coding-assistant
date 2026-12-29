package cn.edu.smartcoding.backend.runner;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import cn.edu.smartcoding.backend.config.AppProperties;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class RunnerClient {
    private final AppProperties.Runner config;
    private final ObjectMapper mapper;
    private final boolean enabled;
    private final boolean trace;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    public RunnerClient(AppProperties properties, ObjectMapper mapper,
                        @Value("${app.runner.enabled:false}") boolean enabled,
                        @Value("${app.runner.trace-enabled:false}") boolean trace) {
        this.config = properties.runner();
        this.mapper = mapper;
        this.enabled = enabled && !config.serviceToken().isBlank();
        this.trace = trace;
    }
    // After a confirmed cleanup failure the runner stops taking new jobs.
    // Probe only on recovery, and never prevent polling/cancelling jobs already accepted.
    private volatile boolean cleanupBlocked;
    private Instant nextProbe=Instant.MIN;
    public boolean available() {
        return enabled && (!cleanupBlocked || recovered());
    }
    private synchronized boolean recovered() {
        if (!cleanupBlocked) return true;
        if (Instant.now().isBefore(nextProbe)) return false;
        nextProbe=Instant.now().plusSeconds(3);
        try {
            var request=HttpRequest.newBuilder(URI.create(config.baseUrl()+"/actuator/health"))
                    .timeout(Duration.ofSeconds(1)).GET().build();
            var response=client.send(request,HttpResponse.BodyHandlers.ofString());
            if (response.statusCode()==200 && mapper.readTree(response.body()) instanceof ObjectNode info
                    && "UP".equals(info.path("status").asText()))
                cleanupBlocked=false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.io.IOException | IllegalArgumentException failure) {
            // Keep the last known state until the next probe.
        }
        return !cleanupBlocked;
    }
    public boolean traceAvailable() { return available() && trace; }
    static ApiException unavailable() {
        return new ApiException(502,"RUNNER_UNAVAILABLE","执行器不可用或返回数据无效",true,List.of());
    }
    // The worker may return a private message. Only translate known status/code pairs.
    static ApiException failure(int status, String code) {
        return switch (status + ":" + code) {
            case "404:JOB_NOT_FOUND", "404:TRACE_NOT_FOUND" -> missing();
            case "409:HASH_MISMATCH", "409:VERSION_MISMATCH" -> mismatch();
            case "409:IDEMPOTENCY_CONFLICT" -> new ApiException(409,"IDEMPOTENCY_CONFLICT","执行任务编号已绑定其他请求");
            case "409:TRACE_NOT_READY" -> new ApiException(409,"TASK_NOT_READY","轨迹尚未封存",true,List.of());
            case "422:INPUT_INVALID" -> new ApiException(400,"INPUT_INVALID","执行输入与入口不匹配");
            case "422:CAPABILITY_UNAVAILABLE" -> unsupported();
            case "429:RUNNER_BUSY" -> new ApiException(429,"QUEUE_FULL","执行队列已满，请稍后重试",true,List.of());
            default -> unavailable();
        };
    }
    /** A definitive rejection means there is no owned job to cancel, even on an ID conflict. */
    public static final class RejectedJob extends ApiException {
        private RejectedJob(ApiException error) {
            super(error.status(),error.code(),error.getMessage(),error.retryable(),error.details());
        }
    }
    private ObjectNode call(String path, ObjectNode body, Instant deadline) throws Exception {
        long ms = Duration.between(Instant.now(),deadline).toMillis();
        if (!enabled || ms<=0 || (path.isEmpty() && !available())) throw unavailable();
        var request = HttpRequest.newBuilder(URI.create(config.baseUrl()+"/internal/runner/jobs"+path))
                .header("Authorization","Bearer "+config.serviceToken()).header("Content-Type","application/json")
                .timeout(Duration.ofMillis(Math.min(5000,ms)));
        if (body!=null) request.POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body)));
        HttpResponse<byte[]> response;
        try { response = client.send(request.build(),HttpResponse.BodyHandlers.ofByteArray()); }
        catch (java.io.IOException lost) {
            if (body == null) throw unavailable();
            throw lost;
        }
        if (response.body().length>4194304) throw unavailable();
        JsonNode result;
        try { result = mapper.readTree(response.body()); }
        catch (java.io.IOException invalid) { throw unavailable(); }
        if (result==null) throw unavailable();
        if (response.statusCode()==503 && "RUNNER_UNAVAILABLE".equals(result.path("code").asText()))
            cleanupBlocked=true;
        if (response.statusCode()/100!=2) {
            var error=failure(response.statusCode(),result.path("code").asText());
            if (path.isEmpty() && response.statusCode()/100==4) throw new RejectedJob(error);
            throw error;
        }
        if (!"OK".equals(result.path("code").asText()) || !(result.get("data") instanceof ObjectNode data)) throw unavailable();
        if ("FAILED".equals(data.path("cleanupState").asText())) cleanupBlocked=true;
        return data;
    }
    public ObjectNode execute(ObjectNode job, Instant deadline) throws Exception {
        String key = id(str(job,"jobId"));
        try {
            var accepted = call("",job,deadline);
            verify(job,accepted,"jobId attemptId taskId");
        } catch (java.io.IOException lost) {
            // A lost POST response is not a reason to issue a new job.
        }
        while (Instant.now().isBefore(deadline)) {
            var result = call("/"+key,null,deadline);
            verify(job,result,CONTEXT+" jobId attemptId taskId submissionId codeHash runnerVersion mode");
            if (Set.of("QUEUED","RUNNING").contains(str(result,"status"))) {
                Thread.sleep(250);
                continue;
            }
            if ("SUCCEEDED".equals(result.path("status").asText()) && "PENDING".equals(result.path("cleanupState").asText())) {
                Thread.sleep(250);
                continue;
            }
            if (!"SUCCEEDED".equals(str(result,"status")) || !"SUCCESS".equals(str(result,"toolStatus"))
                    || !"CLEANED".equals(str(result,"cleanupState")) || !result.path("result").isObject()) throw unavailable();
            return result;
        }
        throw unavailable();
    }
    static void verify(JsonNode job, JsonNode response, String keys) {
        for (var k : keys.split(" ")) if (!job.has(k) || !job.get(k).equals(response.get(k))) throw unavailable();
    }
    public boolean cancel(String key) {
        try {
            var body = mapper.createObjectNode().put("attemptId","attempt-1").put("reason","PARENT_TERMINATED");
            Instant end=Instant.now().plusSeconds(7);
            var data=call("/"+id(key)+"/cancel",body,end);
            while ("PENDING".equals(data.path("cleanupState").asText()) && Instant.now().isBefore(end)) {
                Thread.sleep(100);
                data=call("/"+id(key),null,end);
            }
            return key.equals(str(data,"jobId")) && "CLEANED".equals(str(data,"cleanupState"));
        } catch (Exception e) { return false; }
    }
    public ArrayNode events(ObjectNode job, Instant deadline) throws Exception {
        var all = mapper.createArrayNode();
        String traceId = job.at("/traceOptions/traceId").asText();
        int limit = job.at("/traceOptions/maxEvents").asInt();
        while (true) {
            ObjectNode page;
            try {
                page = call("/"+str(job,"jobId")+"/trace-events?afterEventId="+all.size()+"&limit=100",null,deadline);
            } catch (ApiException e) {
                if (!"TASK_NOT_READY".equals(e.code())) throw e;
                Thread.sleep(250);
                continue;
            }
            if (!page.path("items").isArray() || !page.path("hasMore").isBoolean()) throw unavailable();
            for (var event : page.get("items")) {
                verify(job,event,"submissionId inputRef");
                if (!traceId.equals(str(event,"traceId")) || number(event,"eventId",1)!=all.size()+1 || all.size()>=limit)
                    throw unavailable();
                if (!Set.of("LOCATION","METHOD_ENTER","METHOD_EXIT","EXCEPTION","TRUNCATION").contains(str(event,"kind")))
                    throw unavailable();
                if ("LOCATION".equals(str(event,"kind")) &&
                        (!"BEFORE_LOCATION".equals(event.path("phase").asText()) || number(event,"line",1)>Integer.MAX_VALUE))
                    throw unavailable();
                all.add(select(event,"eventId traceId submissionId inputRef kind source line phase depth frameId method " +
                        "locals arrays variableMeta stack changed returnValue exception truncated truncationReason"));
            }
            if (number(page,"nextAfterEventId",0)!=all.size()) throw unavailable();
            if (!page.get("hasMore").asBoolean()) return all;
            if (page.get("items").isEmpty() || all.size()==limit) throw unavailable();
        }
    }
}
