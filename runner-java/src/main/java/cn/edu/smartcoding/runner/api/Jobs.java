package cn.edu.smartcoding.runner.api;

import com.fasterxml.jackson.databind.node.*;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.stereotype.Service;
import static cn.edu.smartcoding.runner.api.JobContract.*;

@Service
final class Jobs implements org.springframework.boot.actuate.health.HealthIndicator {
    private static final org.slf4j.Logger log=org.slf4j.LoggerFactory.getLogger(Jobs.class);
    @Override public org.springframework.boot.actuate.health.Health health() {
        return healthy ? org.springframework.boot.actuate.health.Health.up().build()
                : org.springframework.boot.actuate.health.Health.down().build();
    }
    private final Map<String,Job> jobs=new LinkedHashMap<>();
    private final ThreadPoolExecutor pool=new ThreadPoolExecutor(2,2,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(8));
    private final Grader grader;
    private volatile boolean healthy=true;
    Jobs(Grader grader) { this.grader=grader; }

    @PreDestroy void stop() { pool.shutdownNow(); }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=60000)
    synchronized void purge() {
        jobs.values().removeIf(Job::expired);
    }
    synchronized ObjectNode submit(ObjectNode request,Instant deadline) {
        purge();
        String id=request.get("jobId").asText();
        Job known=jobs.get(id);
        if (known!=null) {
            if (!known.request.equals(request)) throw new Invalid(409,"IDEMPOTENCY_CONFLICT");
            return known.accepted.deepCopy();
        }
        if (!healthy) throw new Invalid(503,"RUNNER_UNAVAILABLE");
        require(Instant.now().isBefore(deadline));
        if (jobs.size()>=128) throw new Invalid(429,"RUNNER_BUSY");
        var job=new Job(request,deadline);
        try { pool.execute(job); }
        catch (RejectedExecutionException full) { throw new Invalid(429,"RUNNER_BUSY"); }
        jobs.put(id,job);
        return job.accepted.deepCopy();
    }
    synchronized Job get(String key) {
        var job=jobs.get(key);
        if (job==null || job.expired()) throw new Invalid(404,"JOB_NOT_FOUND");
        return job;
    }

    final class Job implements Runnable {
        final ObjectNode request, accepted, state;
        final Instant deadline;
        private ArrayNode events;
        private Instant expires;
        private Thread worker;
        private boolean cancelled;

        Job(ObjectNode request,Instant deadline) {
            this.request=request;
            this.deadline=deadline;
            accepted=request.deepCopy().retain("jobId","taskId","attemptId").put("status","QUEUED")
                    .put("acceptedAt",Instant.now().toString());
            state=accepted.deepCopy().put("stage","QUEUE").putNull("startedAt").putNull("finishedAt")
                    .putNull("toolStatus").put("executionStatus","NOT_RUN").put("verdict","INCOMPLETE")
                    .putNull("result").putNull("error").put("cleanupState","PENDING");
            for (String k:CONTEXT) state.set(k,request.get(k));
            for (String k:List.of("submissionId","codeHash","runnerVersion","mode")) state.set(k,request.get(k));
        }
        synchronized boolean expired() { return expires!=null && Instant.now().isAfter(expires); }
        synchronized ObjectNode snapshot() { return state.deepCopy(); }
        synchronized ObjectNode cancel() {
            boolean applied=expires==null && !cancelled;
            if (applied) {
                cancelled=true;
                finish("CANCELLED");
                if (worker!=null) worker.interrupt();
            }
            return snapshot().retain("jobId","attemptId","status","cleanupState").put("cancelAccepted",applied);
        }
        synchronized ObjectNode page(int after,int limit) {
            if (!"TRACE".equals(state.get("mode").asText())) throw new Invalid(404,"TRACE_NOT_FOUND");
            if (expires==null) throw new Invalid(409,"TRACE_NOT_READY");
            if (events==null) throw new Invalid(404,"TRACE_NOT_FOUND");
            require(after>=0 && after<=events.size() && limit>0 && limit<=100);
            int end=Math.min(events.size(),after+limit);
            var page=JsonNodeFactory.instance.objectNode().put("nextAfterEventId",end).put("hasMore",end<events.size());
            var items=page.putArray("items");
            for (int i=after;i<end;i++) items.add(events.get(i));
            return page;
        }
        private void finish(String status) {
            state.put("stage","DONE").put("status",status).put("finishedAt",Instant.now().toString())
                    .put("toolStatus",status.equals("SUCCEEDED")?"SUCCESS":status);
        }
        private synchronized void stage(String stage) {
            if (!cancelled) state.put("stage",stage);
        }
        public void run() {
            Grader.Outcome result=null;
            boolean cleaned=true;
            try {
                synchronized (this) {
                    if (cancelled || !Instant.now().isBefore(deadline)) return;
                    worker=Thread.currentThread();
                    state.put("startedAt",Instant.now().toString()).put("status","RUNNING").put("stage","COMPILE");
                }
                if (healthy) result=grader.execute(request,deadline,this::stage);
            } catch (Sandbox.CleanupFailed failure) {
                log.error("Runner cleanup failed for job {}, taking worker out of service",request.path("jobId").asText());
                healthy=false;
                cleaned=false;
            } catch (Exception failure) {
                if (!(failure instanceof InterruptedException))
                    log.warn("Runner job {} failed during {} ({})", request.path("jobId").asText(),
                            state.path("stage").asText(),failure.getClass().getSimpleName());
            } finally {
                synchronized (this) {
                    worker=null;
                    if (!cancelled) {
                        if (!Instant.now().isBefore(deadline)) finish("TIMED_OUT");
                        else if (result==null) {
                            finish("FAILED");
                            state.putObject("error").put("code","RUNNER_INTERNAL_ERROR")
                                    .put("message","隔离执行失败").put("retryable",cleaned);
                        } else {
                            state.setAll(result.fields());
                            events=result.events();
                            finish("SUCCEEDED");
                        }
                    }
                    state.put("cleanupState",cleaned?"CLEANED":"FAILED");
                    expires=Instant.now().plusSeconds(300);
                }
            }
        }
    }
}
