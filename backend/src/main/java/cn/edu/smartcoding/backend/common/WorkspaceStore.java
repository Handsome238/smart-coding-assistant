package cn.edu.smartcoding.backend.common;

import static cn.edu.smartcoding.backend.common.Fields.*;
import cn.edu.smartcoding.backend.config.AppProperties;
import cn.edu.smartcoding.backend.exercise.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
public class WorkspaceStore {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final AppProperties config;
    private final ExerciseCursor cursors;
    private record RequestKey(String user,String route,String key) {}
    private final Set<RequestKey> active = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public WorkspaceStore(JdbcTemplate db, ObjectMapper json, TransactionTemplate transactions,
                          Clock clock, AppProperties config, ExerciseCursor cursors) {
        this.db = db;
        this.json = json;
        this.transactions = transactions;
        this.clock = clock;
        this.config = config;
        this.cursors = cursors;
    }

    private Instant lastTime = Instant.EPOCH;

    /** Keep sequential saves and messages ordered on clocks with coarse resolution. */
    public synchronized Instant now() {
        Instant current = clock.instant().truncatedTo(ChronoUnit.MICROS);
        lastTime = current.isAfter(lastTime) ? current : lastTime.plus(1,ChronoUnit.MICROS);
        return lastTime;
    }
    public ObjectNode parse(String s) {
        try { return json.readValue(s, ObjectNode.class); }
        catch (java.io.IOException e) { throw new IllegalStateException("Invalid stored record", e); }
    }
    public ObjectNode get(String user, String kind, String key) {
        return find(user, kind, key).orElseThrow(Fields::missing);
    }
    public Optional<ObjectNode> find(String user, String kind, String key) {
        return db.query("SELECT payload FROM workspace_record WHERE owner_id=? AND kind=? AND record_id=?",
                (rs,i) -> parse(rs.getString(1)), user, kind, id(key)).stream().findFirst();
    }
    public void insert(String user, String kind, String key, String group, String category, ObjectNode data) {
        String time = data.path("createdAt").asText(now().toString());
        db.update("INSERT INTO workspace_record(record_id,owner_id,kind,group_id,category,sort_at,payload) VALUES(?,?,?,?,?,?,?)",
                key, user, kind, group, category, Instant.parse(time).atOffset(ZoneOffset.UTC), data.toString());
    }
    public void update(String user, String kind, String key, ObjectNode data) {
        Instant sort = Instant.parse(data.path("updatedAt").asText(data.path("createdAt").asText(now().toString())));
        if (db.update("UPDATE workspace_record SET payload=?,sort_at=? WHERE owner_id=? AND kind=? AND record_id=?",
                data.toString(), sort.atOffset(ZoneOffset.UTC), user, kind, key) != 1) throw missing();
    }
    public <T> T locked(String user, Supplier<T> work) {
        return transactions.execute(tx -> {
            db.queryForObject("SELECT learner_id FROM learner_session WHERE learner_id=? FOR UPDATE", String.class,user);
            return work.get();
        });
    }
    public ObjectNode post(HttpServletRequest req, ObjectNode body, Supplier<ObjectNode> create) {
        query(req, "");
        String key = req.getHeader("Idempotency-Key");
        if (key == null || !key.matches("[a-zA-Z0-9-]{8,64}")) throw bad("Idempotency-Key");
        String route = req.getServletPath().isEmpty() ? req.getRequestURI() : req.getServletPath();
        if (route.length() > 200) throw bad("path");
        String user = owner(req);
        var request = new RequestKey(user,route,key);
        if (!active.add(request)) throw new ApiException(409,"REQUEST_IN_PROGRESS","请求正在处理",true,List.of());
        try {
            return accept(user,route,key,ConfirmationRequestHash.of(json, body),create);
        } finally {
            active.remove(request);
        }
    }
    private ObjectNode accept(String user,String route,String key,String digest,Supplier<ObjectNode> create) {
        return locked(user, () -> {
            var time = now().atOffset(ZoneOffset.UTC);
            db.update("DELETE FROM workspace_request WHERE owner_id=? AND expires_at<=?", user,time);
            var replay = db.query("SELECT digest,response_json FROM workspace_request WHERE owner_id=? AND route=? AND request_key=?",
                    (rs,i) -> {
                        if (!digest.equals(rs.getString(1))) throw new ApiException(409,"IDEMPOTENCY_CONFLICT","请为新操作使用新键");
                        return parse(rs.getString(2));
                    }, user,route,key);
            if (!replay.isEmpty()) return replay.getFirst();
            ObjectNode result = create.get();
            db.update("INSERT INTO workspace_request VALUES(?,?,?,?,?,?)", user,route,key,digest,
                    result.toString(),time.plus(config.security().idempotencyTtl()));
            return result;
        });
    }

    public List<ObjectNode> recent(String user,String kind,String group,int count) {
        return db.query("SELECT payload FROM workspace_record WHERE owner_id=? AND kind=? AND group_id=? " +
                "ORDER BY sort_at DESC,record_id DESC LIMIT ?",(rs,i) -> parse(rs.getString(1)),user,kind,group,count);
    }

    // Older extraction tasks had a null group because they have no submission.
    public ObjectNode extractionState(String user, String exercise, long revision) {
        var state=json.createObjectNode().put("exerciseId",exercise).put("draftRevision",revision)
                .putNull("task").putNull("latestExtractionId");
        return db.query("""
                SELECT payload FROM workspace_record
                WHERE owner_id=? AND kind='task' AND category='EXERCISE_EXTRACT'
                  AND (group_id=? OR group_id IS NULL)
                ORDER BY sort_at DESC,record_id DESC
                """, rs -> {
            while (rs.next()) {
                var task=parse(rs.getString(1));
                if (!exercise.equals(task.path("exerciseId").asText()) ||
                        revision!=task.path("sourceDraftRevision").asLong()) continue;
                if (state.get("task").isNull()) state.set("task",task);
                if ("SUCCEEDED".equals(task.path("state").asText())) {
                    state.set("latestExtractionId",task.at("/resultRef/id"));
                    break;
                }
            }
            return state;
        },user,exercise+":"+revision);
    }

    public int limit(HttpServletRequest req, int fallback) {
        long limit = req.getParameter("limit") == null ? fallback : decimal(req.getParameter("limit"),"limit");
        if (limit < 1 || limit > 100) throw bad("limit");
        return (int)limit;
    }
    public ExerciseQuery.ListQuery pageQuery(HttpServletRequest req, String kind) {
        var filters = new TreeMap<String,String>();
        req.getParameterMap().forEach((k,v) -> { if (!k.equals("cursor")) filters.put(k,v[0]); });
        String cursor = req.getParameter("cursor");
        if (cursor != null && cursor.length() > 2048) throw bad("cursor");
        return new ExerciseQuery.ListQuery(cursor,limit(req,20),kind,ConfirmationRequestHash.of(json,filters));
    }

    public ObjectNode page(HttpServletRequest req, String kind, String group, String category) {
        String user = owner(req);
        var q = pageQuery(req,kind);
        var anchor = cursors.decode(user,q);
        var sql = new StringBuilder("SELECT record_id,sort_at,payload FROM workspace_record WHERE owner_id=? AND kind=?");
        var args = new ArrayList<Object>(List.of(user,kind));
        if (group != null) { sql.append(" AND group_id=?"); args.add(group); }
        if (category != null) { sql.append(" AND category=?"); args.add(category); }
        if (anchor != null) {
            sql.append(" AND (sort_at<? OR (sort_at=? AND record_id<?))");
            var time = anchor.updatedAt().atOffset(ZoneOffset.UTC);
            args.addAll(List.of(time,time,anchor.exerciseId()));
        }
        sql.append(" ORDER BY sort_at DESC,record_id DESC LIMIT ?");
        args.add(q.limit()+1);
        record Row(ExerciseCursor.Anchor anchor, ObjectNode data) {}
        var rows = db.query(sql.toString(), (rs,i) -> new Row(new ExerciseCursor.Anchor(null,
                rs.getTimestamp(2).toInstant(),rs.getString(1)),parse(rs.getString(3))),args.toArray());
        boolean more = rows.size() > q.limit();
        var result = json.createObjectNode().put("hasMore",more).put("nextCursor",
                more ? cursors.encode(user,q,rows.get(q.limit()-1).anchor()) : null);
        var items = result.putArray("items");
        rows.stream().limit(q.limit()).forEach(row -> items.add(row.data()));
        return result;
    }
}
