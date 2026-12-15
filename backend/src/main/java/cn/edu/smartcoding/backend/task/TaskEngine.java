package cn.edu.smartcoding.backend.task;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import cn.edu.smartcoding.backend.config.AppProperties;
import jakarta.annotation.PreDestroy;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.*;

/** Single backend instance. Only the final, owner-locked transaction publishes worker output. */
@Service
public class TaskEngine {
    public record Product(String kind, String id, Runnable publish) {}
    public interface Work {
        Product run(Instant deadline) throws Exception;
        default boolean cleanup() { return true; }
    }
    private record Run(String owner, String conversation, Work work, Instant deadline) {}
    private final Map<String,Run> running = new ConcurrentHashMap<>();
    private final Map<String,Future<?>> futures = new ConcurrentHashMap<>();
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private final WorkspaceStore store;
    private final AppProperties config;
    private final JdbcTemplate db;

    public TaskEngine(WorkspaceStore store, AppProperties config, JdbcTemplate db) {
        this.store = store;
        this.config = config;
        this.db = db;
    }
    @PreDestroy void stop() {
        timer.shutdownNow();
        pool.shutdownNow();
    }
    @EventListener(ApplicationReadyEvent.class)
    void recover() {
        // An interrupted job is never automatically executed a second time.
        var rows = db.queryForList("SELECT record_id,owner_id FROM workspace_record WHERE kind='active'");
        for (var row : rows) {
            String user = (String)row.get("owner_id"), marker = (String)row.get("record_id");
            var taskId = marker.substring(2);
            store.locked(user,() -> finish(user,taskId,null,"FAILED","SERVICE_UNAVAILABLE","后端已重启，请重新发起任务","FAILED"));
        }
    }
    public ObjectNode enqueue(String user, ObjectNode source, String taskId, String type,
                              String conversation, Instant deadline, Work work) {
        var task = select(source,CONTEXT+" submissionId codeHash sourceDraftRevision")
                .put("taskId",taskId).put("type",type).put("state","QUEUED").put("createdAt",store.now().toString())
                .putNull("startedAt").putNull("finishedAt").putNull("resultRef").putNull("error").put("cleanupState","PENDING");
        task.putObject("progress").put("stage","QUEUED").put("completed",0).putNull("total");
        var run = new Run(user,conversation,work,deadline);
        synchronized (running) {
            if (conversation!=null && running.values().stream().anyMatch(r -> conversation.equals(r.conversation())))
                throw new ApiException(409,"REQUEST_IN_PROGRESS","该会话已有辅导任务",true,List.of());
            if (running.size()>=32 || running.values().stream().filter(r -> user.equals(r.owner())).count()>=config.limits().concurrentTasks())
                throw new ApiException(429,"QUEUE_FULL","任务已满，请稍后再试",true,List.of());
            running.put(taskId,run);
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                if (status!=STATUS_COMMITTED) { running.remove(taskId); return; }
                var future = new FutureTask<Void>(() -> { execute(taskId,run); return null; });
                futures.put(taskId,future);
                pool.execute(future);
                timer.schedule(() -> timeout(taskId,run),Math.max(1,Duration.between(store.now(),deadline).toMillis()),TimeUnit.MILLISECONDS);
            }
        });
        String group = "EXERCISE_EXTRACT".equals(type)
                ? str(task,"exerciseId")+":"+number(task,"sourceDraftRevision",1)
                : task.path("submissionId").asText(null);
        store.insert(user,"task",taskId,group,type,task);
        store.insert(user,"active","a-"+taskId,taskId,type,JsonNodeFactory.instance.objectNode());
        return task;
    }

    private void execute(String key, Run run) {
        String user = run.owner();
        try {
            boolean start = store.locked(user,() -> {
                var t = store.get(user,"task",key);
                if (!"QUEUED".equals(str(t,"state"))) return false;
                t.put("state","RUNNING").put("startedAt",store.now().toString());
                t.putObject("progress").put("completed",0).putNull("total").put("stage",switch(str(t,"type")) {
                    case "TUTOR" -> "MODEL";
                    case "EXERCISE_EXTRACT" -> "EXTRACT";
                    case "TRACE" -> "TRACE";
                    case "COUNTEREXAMPLE" -> "SEARCH";
                    default -> "COMPILE";
                });
                store.update(user,"task",key,t);
                return true;
            });
            if (!start) return;
            var product = run.work().run(run.deadline());
            if (!store.now().isBefore(run.deadline())) { timeout(key,run); return; }
            store.locked(user,() -> finish(user,key,product,"SUCCEEDED",null,null,"CLEANED"));
        } catch (Exception ex) {
            if (Thread.currentThread().isInterrupted()) return;
            String code = ex instanceof ApiException api ? api.code() : "SERVICE_UNAVAILABLE";
            String message = ex instanceof ApiException api ? api.getMessage() : "任务未完成，请稍后重试";
            boolean cleaned = run.work().cleanup();
            boolean retryable = !(ex instanceof ApiException api) || api.retryable();
            store.locked(user,() -> finish(user,key,null,"FAILED",code,message,cleaned ? "CLEANED" : "FAILED",retryable));
        }
    }

    private boolean finish(String user, String key, Product result, String state, String code, String message, String cleanup) {
        return finish(user,key,result,state,code,message,cleanup,true);
    }
    private boolean finish(String user, String key, Product result, String state, String code, String message,
                           String cleanup, boolean retryable) {
        var t = store.get(user,"task",key);
        if (!t.path("finishedAt").isNull()) return false;
        if (result!=null) {
            Run run = running.get(key);
            if (run==null || !store.now().isBefore(run.deadline()))
                return finish(user,key,null,"TIMED_OUT","TASK_TIMEOUT","任务已超时","PENDING");
            result.publish().run();
            t.putObject("resultRef").put("kind",result.kind()).put("id",result.id());
        }
        if (code!=null) t.putObject("error").put("code",code).put("message",message)
                .put("retryable",retryable);
        t.put("state",state).put("finishedAt",store.now().toString()).put("cleanupState",cleanup);
        t.putObject("progress").put("stage","FINISHED").put("completed",result==null ? 0 : 1).put("total",1);
        store.update(user,"task",key,t);
        db.update("DELETE FROM workspace_record WHERE owner_id=? AND kind='active' AND record_id=?",user,"a-"+key);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                var run = running.remove(key);
                var future = futures.remove(key);
                if (run==null || !"PENDING".equals(cleanup)) return;
                if (future!=null) future.cancel(true);
                pool.execute(() -> {
                    boolean cleaned = run.work().cleanup();
                    store.locked(user,() -> {
                        var latest = store.get(user,"task",key);
                        latest.put("cleanupState",cleaned ? "CLEANED" : "FAILED");
                        store.update(user,"task",key,latest);
                        return null;
                    });
                });
            }
        });
        return true;
    }
    private void timeout(String key, Run run) {
        if (running.containsKey(key)) store.locked(run.owner(),() ->
                finish(run.owner(),key,null,"TIMED_OUT","TASK_TIMEOUT","任务已超时","PENDING"));
    }
    public ObjectNode cancel(String user, String key) {
        boolean changed = finish(user,key,null,"CANCELLED",null,null,"PENDING");
        return select(store.get(user,"task",key),"taskId state cleanupState").put("cancelApplied",changed);
    }
}
