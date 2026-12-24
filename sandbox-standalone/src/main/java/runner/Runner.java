package runner;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Task B - isolated code execution worker.
 *
 * Contract summary (interface doc chapter 8):
 *   POST /internal/runner/jobs          accept a job, answer 202 QUEUED
 *   GET  /internal/runner/jobs/{jobId}  poll a job snapshot
 *   GET  /internal/runner/health        liveness probe
 *
 * Everything below the accept layer is deterministic and does not call a
 * model: hash check, idempotency, compile, execute, exact compare.
 *
 * Local modes for the team and for the integration tests:
 *   java runner.Runner --serve [--port 8091]
 *   java runner.Runner --once  samples/sample_search.json
 */
public final class Runner {

    // ---- 执行器对外结论：字段与取值一律对齐后端 RunResults.java ----
    // 后端 FAILURES 白名单（api.md 第2章 ExecutionStatus）：命中即按该状态判负。
    static final java.util.Set<String> FAILURES = new java.util.HashSet<String>(
        java.util.Arrays.asList("RUNTIME_ERROR", "TIME_LIMIT", "OUTPUT_LIMIT", "MEMORY_LIMIT"));
    static final String STATUS_OUTPUT_LIMIT = "OUTPUT_LIMIT";
    // 判定值不再有 PASS/FAIL；后端用每例 matched 布尔 + 聚合 verdict 表达。
    static final String V_NOT_APPLICABLE = "NOT_APPLICABLE";
    static final String V_WRONG_ANSWER = "WRONG_ANSWER";
    static final String V_EXPECTED_MISMATCH = "EXPECTED_MISMATCH";
    static final String V_PASSED_TESTS = "PASSED_TESTS";
    static final String V_PASSED_USER_TESTS = "PASSED_USER_TESTS";
    static final String V_INCOMPLETE = "INCOMPLETE";

    private static final int PORT_DEFAULT = 8091;
    private static final int QUEUE_CAPACITY = 16;
    private static final int OUTPUT_LIMIT_DEFAULT = 64 * 1024;
    private static final int CASE_LIMIT = 20;
    private static final long RUN_TIMEOUT_DEFAULT_MS = 3000L;
    private static final long COMPILE_TIMEOUT_DEFAULT_MS = 10000L;
    private static final Pattern PUBLIC_CLASS =
        Pattern.compile("public\\s+(?:final\\s+|abstract\\s+)?class\\s+([A-Za-z_$][\\w$]*)");

    private final Path workRoot;
    private final ThreadPoolExecutor pool;
    private final Map<String, Map<String, Object>> jobs = new ConcurrentHashMap<String, Map<String, Object>>();
    private final Map<String, String> fingerprints = new ConcurrentHashMap<String, String>();
    private final AtomicLong threadSeq = new AtomicLong();

    public Runner(Path workRoot) {
        this.workRoot = workRoot;
        this.pool = new ThreadPoolExecutor(2, 2, 60L, TimeUnit.SECONDS,
            new LinkedBlockingQueue<Runnable>(QUEUE_CAPACITY),
            new java.util.concurrent.ThreadFactory() {
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "runner-worker-" + threadSeq.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                }
            });
        this.pool.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
    }

    // ---------------------------------------------------------------- main

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : "--serve";
        Path workRoot = Paths.get(System.getProperty("runner.work",
            System.getProperty("java.io.tmpdir") + "/runner-work"));
        Files.createDirectories(workRoot);
        Runner runner = new Runner(workRoot);

        if ("--once".equals(mode)) {
            if (args.length < 2) {
                System.err.println("usage: Runner --once <request.json>");
                System.exit(64);
                return;
            }
            String body = new String(Files.readAllBytes(Paths.get(args[1])), StandardCharsets.UTF_8);
            int[] status = new int[1];
            String out = runner.handleAccept(body, status);
            Map<String, Object> accepted = Json.parseObject(out);
            String jobId = Json.getString(accepted, "jobId", "?");
            if (status[0] == 202) {
                runner.awaitTerminal(jobId, 120L);
                out = runner.snapshotText(jobId);
            }
            System.out.println(Json.writePretty(Json.parseObject(out)));
            return;
        }

        int port = PORT_DEFAULT;
        for (int i = 1; i < args.length - 1; i++) {
            if ("--port".equals(args[i])) {
                port = Integer.parseInt(args[i + 1]);
            }
        }
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/internal/runner/health", new Handler(runner) {
            @Override void handle0(HttpExchange ex, String body, int[] status) throws Exception {
                respond(ex, 200, Json.write(Json.map("ok", Boolean.TRUE,
                    "service", "runner-java",
                    "busy", Integer.valueOf(runner.pool.getActiveCount()),
                    "queued", Integer.valueOf(runner.pool.getQueue().size()))));
            }
        });
        server.createContext("/internal/runner/jobs", new Handler(runner) {
            @Override void handle0(HttpExchange ex, String body, int[] status) throws Exception {
                String path = ex.getRequestURI().getPath();
                if ("POST".equals(ex.getRequestMethod()) && path.endsWith("/jobs")) {
                    String out = runner.handleAccept(body, status);
                    respond(ex, status[0], out);
                    return;
                }
                if ("GET".equals(ex.getRequestMethod())) {
                    String jobId = path.substring(path.lastIndexOf('/') + 1);
                    Map<String, Object> snap = runner.jobs.get(jobId);
                    if (snap == null) {
                        respond(ex, 404, error("JOB_NOT_FOUND", "no job with id " + jobId));
                    } else {
                        respond(ex, 200, Json.write(snap));
                    }
                    return;
                }
                respond(ex, 405, error("METHOD_NOT_ALLOWED", "use POST to accept or GET to poll"));
            }
        });
        server.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(4));
        server.start();
        System.out.println("runner-java listening on port " + port + "  work=" + workRoot);
    }

    private abstract static class Handler implements com.sun.net.httpserver.HttpHandler {
        final Runner runner;

        Handler(Runner runner) {
            this.runner = runner;
        }

        public void handle(HttpExchange ex) throws java.io.IOException {
            String body = readAll(ex.getRequestBody());
            int[] status = new int[1];
            try {
                handle0(ex, body, status);
            } catch (Exception e) {
                respond(ex, 500, error("INTERNAL_ERROR", String.valueOf(e.getMessage())));
            }
        }

        abstract void handle0(HttpExchange ex, String body, int[] status) throws Exception;
    }

    // ------------------------------------------------------- accept layer

    /** Synchronous part: validate, check hash, deduplicate, then enqueue. */
    String handleAccept(String body, int[] status) {
        Map<String, Object> req;
        try {
            req = Json.parseObject(body);
        } catch (RuntimeException e) {
            status[0] = 400;
            return error("INVALID_JSON", "request body is not a json object: " + e.getMessage());
        }

        String jobId = Json.getString(req, "jobId", null);
        String attemptId = Json.getString(req, "attemptId", "attempt-1");
        String mode = Json.getString(req, "mode", null);
        String codeHash = Json.getString(req, "codeHash", null);
        if (jobId == null || jobId.isEmpty()) {
            status[0] = 400;
            return error("VALIDATION_ERROR", "jobId is required");
        }
        if (mode == null) {
            status[0] = 400;
            return error("VALIDATION_ERROR", "mode is required (COMPILE|RUN|TEST|TRACE)");
        }

        // Capability boundary: TRACE and refutation search are not part of this
        // build. We refuse loudly instead of pretending to support them.
        if ("TRACE".equals(mode) || "REFUTE".equals(mode)) {
            status[0] = 422;
            return error("CAPABILITY_UNSUPPORTED",
                mode + " is not implemented in this build; see README roadmap step 5/6");
        }
        if (!"COMPILE".equals(mode) && !"RUN".equals(mode) && !"TEST".equals(mode)) {
            status[0] = 400;
            return error("VALIDATION_ERROR", "unsupported mode " + mode);
        }

        List<Map<String, Object>> sources;
        try {
            sources = readSources(req);
        } catch (RuntimeException e) {
            status[0] = 400;
            return error("VALIDATION_ERROR", e.getMessage());
        }

        // Deterministic integrity gate, before anything is executed.
        String actualHash = hashOfSources(sources);
        if (codeHash == null) {
            status[0] = 400;
            return error("VALIDATION_ERROR", "codeHash is required");
        }
        if (!actualHash.equalsIgnoreCase(codeHash)) {
            status[0] = 409;
            return error("HASH_MISMATCH", "codeHash does not match the submitted source"
                + " (expected " + actualHash + ")");
        }

        Map<String, Object> entrySpec;
        try {
            entrySpec = Json.object(req.get("entrySpec"));
        } catch (RuntimeException e) {
            status[0] = 400;
            return error("VALIDATION_ERROR", "entrySpec is required and must be an object");
        }
        String entryMode = Json.getString(entrySpec, "mode", "JAVA_METHOD");
        if ("EXPLAIN_ONLY".equals(entryMode)) {
            status[0] = 422;
            return error("CAPABILITY_UNSUPPORTED", "EXPLAIN_ONLY entries must never be executed");
        }

        List<Map<String, Object>> cases = null;
        if ("TEST".equals(mode)) {
            try {
                cases = readAndValidateSuite(req);
            } catch (RuntimeException e) {
                status[0] = 400;
                return error("VALIDATION_ERROR", "testSuite rejected: " + e.getMessage());
            }
        }

        String jobSuiteSource = null;
        long jobSuiteVersion = 0L;
        String fingerprint = fingerprintOf(jobId, attemptId, mode, actualHash, body);
        String previous = fingerprints.get(jobId);
        if (previous != null) {
            if (previous.equals(fingerprint)) {
                status[0] = 200;                       // replay of the same request
                return Json.write(jobs.get(jobId));
            }
            status[0] = 409;
            return error("IDEMPOTENCY_CONFLICT",
                "jobId " + jobId + " was already accepted with a different body");
        }

        if (cases != null) {
            Map<String, Object> suiteMeta = Json.object(req.get("testSuite"));
            jobSuiteSource = Json.getString(suiteMeta, "suiteSource",
                Json.getString(suiteMeta, "suiteId", "UNTAGGED"));
            jobSuiteVersion = Json.getLong(suiteMeta, "suiteVersion", 0L);
        }

        Map<String, Object> profile = req.get("resourceProfile") instanceof Map<?, ?>
            ? Json.object(req.get("resourceProfile")) : new LinkedHashMap<String, Object>();
        long deadlineAt = Json.getLong(req, "deadlineAt", 0L);

        Map<String, Object> snapshot = new LinkedHashMap<String, Object>();
        snapshot.put("jobId", jobId);
        snapshot.put("attemptId", attemptId);
        snapshot.put("mode", mode);
        snapshot.put("testScope", Json.getString(req, "testScope", null));
        snapshot.put("inputRef", req.get("inputRef"));
        snapshot.put("status", "QUEUED");
        snapshot.put("codeHash", actualHash);
        snapshot.put("acceptedAt", Long.valueOf(System.currentTimeMillis()));
        snapshot.put("resourceProfile", profile);
        if (jobSuiteSource != null) {
            snapshot.put("suiteSource", jobSuiteSource);
            snapshot.put("suiteVersion", Long.valueOf(jobSuiteVersion));
        }
        jobs.put(jobId, snapshot);
        fingerprints.put(jobId, fingerprint);

        if (deadlineAt > 0 && System.currentTimeMillis() > deadlineAt) {
            finish(snapshot, "REJECTED", "DEADLINE_EXCEEDED",
                "deadlineAt is already in the past", null);
            status[0] = 202;
            return acceptedBody(jobId, attemptId, "QUEUED");
        }

        if (pool.getQueue().size() >= QUEUE_CAPACITY) {
            jobs.remove(jobId);
            fingerprints.remove(jobId);
            status[0] = 503;
            return error("QUEUE_FULL", "runner is saturated, retry later");
        }

        final Map<String, Object> job = snapshot;
        final List<Map<String, Object>> finalSources = sources;
        final Map<String, Object> spec = entrySpec;
        final List<Map<String, Object>> suite = cases;
        final String suiteSourceFinal = jobSuiteSource;
        final String inputText = req.get("input") == null ? null : Json.write(req.get("input"));
        try {
            pool.execute(new Runnable() {
                public void run() {
                    try {
                        execute(job, finalSources, spec, mode, suite, inputText);
                    } catch (Exception e) {
                        synchronized (job) {
                            finish(job, "FAILED", "INTERNAL_ERROR", String.valueOf(e.getMessage()), null);
                        }
                    }
                }
            });
        } catch (RejectedExecutionException e) {
            finish(snapshot, "REJECTED", "QUEUE_FULL", "runner queue is full", null);
        }
        status[0] = 202;
        return acceptedBody(jobId, attemptId, "QUEUED");
    }

    private String acceptedBody(String jobId, String attemptId, String status) {
        return Json.write(Json.map("jobId", jobId, "attemptId", attemptId,
            "status", status, "pollUrl", "/internal/runner/jobs/" + jobId));
    }

    // ------------------------------------------------------------- execute

    private void execute(Map<String, Object> job, List<Map<String, Object>> sources,
                         Map<String, Object> entrySpec, String mode,
                         List<Map<String, Object>> suite, String inputText) throws Exception {
        long started = System.currentTimeMillis();
        synchronized (job) {
            job.put("status", "RUNNING");
            job.put("startedAt", Long.valueOf(started));
        }

        Path dir = Files.createTempDirectory(workRoot, "job-");
        try {
            List<Path> files = new ArrayList<Path>();
            for (Map<String, Object> s : sources) {
                Path p = dir.resolve(Json.getString(s, "name", "Solution.java"));
                Files.write(p, Json.getString(s, "content", "").getBytes(StandardCharsets.UTF_8));
                files.add(p);
            }
            Path classes = dir.resolve("classes");
            Files.createDirectories(classes);

            Map<String, Object> profile = Json.object(job.get("resourceProfile"));
            long compileTimeout = Json.getLong(profile, "compileTimeoutMillis",
                COMPILE_TIMEOUT_DEFAULT_MS);
            long runTimeout = Json.getLong(profile, "runTimeoutMillis", RUN_TIMEOUT_DEFAULT_MS);
            int outputLimit = (int) Json.getLong(profile, "outputLimitBytes", OUTPUT_LIMIT_DEFAULT);
            String heap = Json.getString(profile, "studentHeap", "256m");

            CompileResult cr = compile(files, classes, compileTimeout);
            if (!cr.ok) {
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("diagnostics", parseDiagnostics(cr.diagnostics, dir));
                Map<String, Object> extra = new LinkedHashMap<String, Object>();
                extra.put("executionStatus", "COMPILE_ERROR");
                extra.put("verdict", "COMPILE_ERROR");
                extra.put("result", result);
                extra.put("elapsedMillis", Long.valueOf(System.currentTimeMillis() - started));
                finish(job, "SUCCEEDED", "COMPILE_ERROR", null, extra);
                return;
            }

            if ("COMPILE".equals(mode)) {
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("diagnostics", new ArrayList<Object>());
                Map<String, Object> extra = new LinkedHashMap<String, Object>();
                extra.put("executionStatus", "COMPLETED");
                extra.put("verdict", V_NOT_APPLICABLE);
                extra.put("result", result);
                extra.put("compiledFiles", Integer.valueOf(files.size()));
                extra.put("elapsedMillis", Long.valueOf(System.currentTimeMillis() - started));
                finish(job, "SUCCEEDED", "COMPILED", null, extra);
                return;
            }

            if ("RUN".equals(mode)) {
                Map<String, Object> spec = Json.map(
                    "mode", Json.getString(entrySpec, "mode", "JAVA_METHOD"),
                    "className", Json.getString(entrySpec, "className", "Solution"),
                    "methodName", entrySpec.get("methodName"),
                    "parameters", entrySpec.get("parameters"),
                    "returnType", entrySpec.getOrDefault("returnType", "void"),
                    "input", inputText == null ? Json.map() : Json.parseObject(inputText),
                    "stdin", Json.getString(entrySpec, "stdin", ""),
                    "args", entrySpec.getOrDefault("args", Json.list()),
                    "outputLimitBytes", Integer.valueOf(outputLimit));
                RunOutcome out = invoke(dir, classes, spec, heap, runTimeout, outputLimit);
                // 按 api.md 8.3：响应为 {executionStatus, verdict, result:{diagnostics, run}}。
                Map<String, Object> run = new LinkedHashMap<String, Object>();
                run.put("inputRef", job.get("inputRef"));
                run.put("stdout", out.stdout == null ? "" : out.stdout);
                run.put("stderr", out.message == null ? "" : out.message);
                run.put("durationMs", Long.valueOf(out.elapsedMillis));
                run.put("outputTruncated", Boolean.valueOf(out.truncated));
                if ("COMPLETED".equals(out.executionStatus)) {
                    run.put("returnValue", out.value);
                }
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("diagnostics", new ArrayList<Object>());
                result.put("run", run);
                String runVerdict = "COMPLETED".equals(out.executionStatus)
                    ? V_NOT_APPLICABLE : out.executionStatus;
                Map<String, Object> extra = new LinkedHashMap<String, Object>();
                extra.put("executionStatus", out.executionStatus);
                extra.put("verdict", runVerdict);
                extra.put("result", result);
                extra.put("elapsedMillis", Long.valueOf(System.currentTimeMillis() - started));
                finish(job, "SUCCEEDED",
                    "TIME_LIMIT".equals(out.executionStatus) ? "TIME_LIMIT" : null, null, extra);
                return;
            }

            // TEST mode: one isolated process per case, exact compare only.
            // 响应结构严格对齐后端 RunResults.map()：{executionStatus, verdict,
            // result:{diagnostics, tests:{scope, caseResults[], total/executed/compared/
            // matched/passed/comparisonTotal/observationTotal/complete, stdout, stderr,
            // durationMs, outputTruncated}}}. 每例回显计划用例的身份字段 + matched 布尔，
            // 聚合计数须与后端逐条核对，否则后端 throw unavailable()。
            String entryMode = Json.getString(entrySpec, "mode", "JAVA_METHOD");
            String testScope = Json.getString(job, "testScope", "ALL");
            boolean custom = "USER_TESTS".equals(testScope);
            List<Object> rows = new ArrayList<Object>();
            String overallStatus = "COMPLETED";
            String verdict = V_NOT_APPLICABLE;
            int executed = 0, compared = 0, matchedN = 0, eligible = 0;
            int totalCases = suite.size();
            String aggStdout = "", aggStderr = "";
            boolean anyTruncated = false, anyHidden = false;
            long durationMs = 0L;
            for (Map<String, Object> c : suite) {
                String caseId = Json.getString(c, "caseId", "case");
                String visibility = Json.getString(c, "visibility", "PUBLIC");
                boolean visible = "PUBLIC".equals(visibility);
                if (!visible) {
                    anyHidden = true;
                }
                String comparator = Json.getString(c, "comparator", "EXACT_JSON");
                boolean compareEligible = Json.getBoolean(c, "comparisonEligible", true);
                if (compareEligible) {
                    eligible++;
                }
                Map<String, Object> spec = Json.map(
                    "mode", entryMode,
                    "className", Json.getString(entrySpec, "className", "Solution"),
                    "methodName", entrySpec.get("methodName"),
                    "parameters", entrySpec.get("parameters"),
                    "returnType", entrySpec.getOrDefault("returnType", "void"),
                    "input", c.get("input"),
                    "stdin", c.get("stdin"),
                    "args", entrySpec.getOrDefault("args", Json.list()),
                    "outputLimitBytes", Integer.valueOf(outputLimit));
                RunOutcome out = invoke(dir, classes, spec, heap, runTimeout, outputLimit);
                durationMs += out.elapsedMillis;
                if (out.truncated) {
                    anyTruncated = true;
                }
                String caseStatus = out.executionStatus;
                if ("COMPLETED".equals(overallStatus) && !"COMPLETED".equals(caseStatus)) {
                    overallStatus = caseStatus;
                }
                if (visible && out.stdout != null && aggStdout.isEmpty()) {
                    aggStdout = out.stdout;
                }
                Object actualValue = out.value != null ? out.value : out.stdout;
                Object matched = null;
                Map<String, Object> actualObj = null;
                if ("COMPLETED".equals(caseStatus) && compareEligible) {
                    boolean m = exactMatch(actualValue, c.get("expected"), comparator);
                    matched = Boolean.valueOf(m);
                    compared++;
                    if (m) {
                        matchedN++;
                    }
                }
                String itemVerdict = V_NOT_APPLICABLE;
                if (FAILURES.contains(caseStatus)) {
                    itemVerdict = caseStatus;
                } else if (!"COMPLETED".equals(caseStatus)) {
                    itemVerdict = caseStatus;
                } else if (compareEligible && matched instanceof Boolean
                    && !((Boolean) matched).booleanValue()) {
                    itemVerdict = custom ? V_EXPECTED_MISMATCH : V_WRONG_ANSWER;
                }
                if (V_NOT_APPLICABLE.equals(verdict)) {
                    verdict = itemVerdict;
                }
                Object expectedProvided = c.get("expectedProvided") != null
                    ? c.get("expectedProvided") : Boolean.valueOf(c.containsKey("expected"));
                Map<String, Object> row = new LinkedHashMap<String, Object>();
                row.put("caseId", caseId);
                row.put("visibility", visibility);
                row.put("inputRef", c.get("inputRef"));
                row.put("comparisonEligible", Boolean.valueOf(compareEligible));
                row.put("expectedProvided", expectedProvided);
                row.put("expectedSource", c.get("expectedSource"));
                row.put("verificationStatus", c.getOrDefault("verificationStatus", "UNVERIFIED"));
                row.put("executionStatus", caseStatus);
                row.put("matched", matched);
                if (visible && actualObj == null && "COMPLETED".equals(caseStatus) && compareEligible) {
                    actualObj = Json.map("executionStatus", "COMPLETED",
                        "value", actualValue, "stderr", "");
                }
                row.put("actual", actualObj);
                rows.add(row);
                executed++;
            }
            boolean complete = executed == totalCases;
            if (!complete && (custom || V_NOT_APPLICABLE.equals(verdict))) {
                verdict = V_INCOMPLETE;
            } else if (V_NOT_APPLICABLE.equals(verdict) && eligible > 0
                && matchedN == eligible && complete) {
                if (custom) {
                    verdict = V_PASSED_USER_TESTS;
                } else if ("ALL".equals(testScope)) {
                    verdict = V_PASSED_TESTS;
                }
            }
            Map<String, Object> tests = new LinkedHashMap<String, Object>();
            tests.put("scope", testScope);
            tests.put("stdout", anyHidden ? "" : aggStdout);
            tests.put("stderr", anyHidden ? "" : aggStderr);
            tests.put("durationMs", Long.valueOf(durationMs));
            tests.put("outputTruncated", Boolean.valueOf(anyTruncated));
            tests.put("total", Integer.valueOf(totalCases));
            tests.put("executed", Integer.valueOf(executed));
            tests.put("compared", Integer.valueOf(compared));
            tests.put("matched", Integer.valueOf(matchedN));
            tests.put("passed", Integer.valueOf(matchedN));
            tests.put("comparisonTotal", Integer.valueOf(eligible));
            tests.put("observationTotal", Integer.valueOf(totalCases - eligible));
            tests.put("complete", Boolean.valueOf(complete));
            tests.put("caseResults", rows);
            Map<String, Object> result = new LinkedHashMap<String, Object>();
            result.put("diagnostics", new ArrayList<Object>());
            result.put("tests", tests);
            Map<String, Object> extra = new LinkedHashMap<String, Object>();
            extra.put("executionStatus", overallStatus);
            extra.put("verdict", verdict);
            extra.put("result", result);
            extra.put("elapsedMillis", Long.valueOf(System.currentTimeMillis() - started));
            finish(job, "SUCCEEDED", null, null, extra);
        } finally {
            deleteTree(dir);
        }
    }

    private static boolean curatedSource(List<Map<String, Object>> suite) {
        for (Map<String, Object> c : suite) {
            String source = Json.getString(c, "source", "");
            if ("CURATED".equals(source) || "PERSONAL_CURATED".equals(source)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------ compile

    private static final class CompileResult {
        boolean ok;
        String diagnostics = "";
    }

    private CompileResult compile(List<Path> files, Path classes, long timeoutMs) throws Exception {
        List<String> cmd = new ArrayList<String>();
        cmd.add(toolBin("javac"));
        cmd.add("-g");
        cmd.add("-J-Duser.language=en");
        cmd.add("-J-Duser.country=US");
        cmd.add("-J-Dfile.encoding=UTF-8");
        cmd.add("-proc:none");
        cmd.add("-encoding");
        cmd.add("UTF-8");
        cmd.add("-d");
        cmd.add(classes.toString());
        cmd.add("-classpath");
        cmd.add(classes.toString());
        for (Path f : files) {
            cmd.add(f.toString());
        }
        ProcessResult pr = launch(cmd, classes.getParent(), timeoutMs, OUTPUT_LIMIT_DEFAULT);
        CompileResult cr = new CompileResult();
        cr.ok = pr.exitCode == 0;
        cr.diagnostics = scrubDiagnostics(pr.combined(), classes.getParent().toString());
        return cr;
    }

    /**
     * Keep the student-facing file name and real line numbers, drop temp paths.
     * The old version only stripped a forward-slash prefix, so on Windows the
     * back-slash temp path (C:\Users\...) leaked straight through. Both
     * separators and any leftover ANSI colour are removed here.
     */
    private static String scrubDiagnostics(String text, String workDir) {
        String fwd = workDir.replace('\\', '/') + "/";
        String back = workDir + java.io.File.separator;
        StringBuilder sb = new StringBuilder();
        for (String line : stripAnsi(text).split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (trimmed.startsWith("\u6ce8:")) {   // legacy Chinese javac note line
                continue;
            }
            String clean = trimmed.replace(fwd, "").replace(back, "");
            // absolute temp path may still appear with the opposite separator form
            clean = stripAbsTempPath(clean);
            sb.append(clean).append('\n');
        }
        return sb.toString().trim();
    }

    /** Remove an ANSI ESC[...m sequence anywhere in the line. */
    private static String stripAnsi(String text) {
        if (text == null || text.indexOf(0x1b) < 0) {
            return text == null ? "" : text;
        }
        return text.replaceAll("\u001b\\[[0-9;?]*[a-zA-Z]", "");
    }

    /** Drop any remaining absolute-ish prefix up to the last path separator. */
    private static String stripAbsTempPath(String line) {
        // javac prints "<abs path>File.java:LINE:COL: level: msg"; keep from the file name
        int colonFile = line.indexOf(".java");
        if (colonFile > 0) {
            int sep = Math.max(line.lastIndexOf('/', colonFile), line.lastIndexOf('\\', colonFile));
            if (sep >= 0) {
                line = line.substring(sep + 1);
            }
        }
        return line;
    }

    /**
     * Turn sanitised javac text into the structured diagnostics[] the backend
     * expects. Each entry keeps only the bare file name, the real line/column
     * and the level, never a host path.
     */
    static java.util.List<Object> parseDiagnostics(String scrubbed, Path jobDir) {
        java.util.List<Object> out = new java.util.ArrayList<Object>();
        Pattern diag = Pattern.compile("^(.*\\.java):(\\d+)(?::(\\d+))?:\\s*(error|warning|note):\\s*(.*)$");
        for (String line : scrubbed.split("\n")) {
            Matcher m = diag.matcher(line.trim());
            if (!m.matches()) {
                continue;
            }
            String file = m.group(1);
            int dot = Math.max(file.lastIndexOf('/'), file.lastIndexOf('\\'));
            if (dot >= 0) {
                file = file.substring(dot + 1);
            }
            // 后端只接受 Solution.java / Main.java 两个学生入口文件，
            // 且字段名为 severity/code/message/source/line/column。
            if (!"Solution.java".equals(file) && !"Main.java".equals(file)) {
                continue;
            }
            String col = m.group(3);
            out.add(Json.map(
                "severity", "error".equals(m.group(4)) ? "ERROR" : "WARNING",
                "code", null,
                "message", m.group(5).trim(),
                "source", file,
                "line", Integer.valueOf(Integer.parseInt(m.group(2))),
                "column", col == null ? null : Integer.valueOf(Integer.parseInt(col))));
        }
        return out;
    }

    // -------------------------------------------------------------- invoke

    private static final class RunOutcome {
        String executionStatus = "COMPLETED";
        Object value;
        String stdout;
        String exceptionClass;
        String message;
        boolean truncated;
        long elapsedMillis;
    }

    private RunOutcome invoke(Path dir, Path classes, Map<String, Object> spec, String heap,
                              long runTimeout, int outputLimit) throws Exception {
        Path specFile = Files.createTempFile(dir, "spec", ".json");
        Path resultFile = Files.createTempFile(dir, "result", ".json");
        Files.write(specFile, Json.write(spec).getBytes(StandardCharsets.UTF_8));

        List<String> cmd = new ArrayList<String>();
        cmd.add(javaBin());
        cmd.add("-Xmx" + heap);
        cmd.add("-XX:+UseSerialGC");
        cmd.add("-Dfile.encoding=UTF-8");
        cmd.add("-cp");
        cmd.add(new java.io.File(System.getProperty("java.class.path")).getAbsolutePath() + java.io.File.pathSeparator + classes.toString());
        cmd.add("runner.Wrapper");
        cmd.add(specFile.toString());
        cmd.add(resultFile.toString());

        long t0 = System.nanoTime();
        ProcessResult pr = launch(cmd, dir, runTimeout, outputLimit);
        RunOutcome out = new RunOutcome();
        out.elapsedMillis = (System.nanoTime() - t0) / 1000000L;
        out.truncated = pr.truncated;

        if (pr.timedOut) {
            out.executionStatus = "TIME_LIMIT";
            return out;
        }
        if (!Files.exists(resultFile) || Files.size(resultFile) == 0L) {
            // the wrapper itself never reported: keep its stderr visible
            out.executionStatus = "RUNTIME_ERROR";
            out.exceptionClass = "PROCESS_DIED";
            out.message = pr.combined();
            return out;
        }
        if (Files.size(resultFile) > 4L * 1024L * 1024L) {
            out.executionStatus = "OUTPUT_LIMIT";
            out.truncated = true;
            return out;
        }
        Map<String, Object> result = Json.parseObject(
            new String(Files.readAllBytes(resultFile), StandardCharsets.UTF_8));
        String status = Json.getString(result, "status", "SPEC_ERROR");
        if ("SPEC_ERROR".equals(status) || "NO_SUCH_METHOD".equals(status)
            || "CAPABILITY_UNSUPPORTED".equals(status)) {
            out.executionStatus = "VALIDATION_ERROR";
            out.message = Json.getString(result, "message", status);
            return out;
        }
        if ("EXCEPTION".equals(status)) {
            out.executionStatus = "RUNTIME_ERROR";
            out.exceptionClass = Json.getString(result, "exceptionClass", "java.lang.Exception");
            out.message = Json.getString(result, "message", "");
            out.stdout = Json.getString(result, "stdout", null);
            return out;
        }
        if (pr.truncated) {
            out.executionStatus = "OUTPUT_LIMIT";
            return out;
        }
        // the child stopped collecting once the byte budget was reached, so the
        // captured text is only a prefix: that is a limit, not a normal answer
        if (Json.getBoolean(result, "outputTruncated", false)) {
            out.stdout = Json.getString(result, "value", "");
            out.value = out.stdout;
            out.executionStatus = "OUTPUT_LIMIT";
            out.truncated = true;
            return out;
        }
        if ("STDOUT".equals(Json.getString(result, "kind", "VALUE"))) {
            out.stdout = Json.getString(result, "value", "");
            out.value = out.stdout;
        } else {
            out.value = result.get("value");
        }
        out.executionStatus = "COMPLETED";
        return out;
    }

    // ------------------------------------------------------------ compare

    /**
     * Only two comparators are supported, and both are exact:
     * EXACT_JSON compares the parsed structures, EXACT_TEXT compares the text
     * after line-ending normalisation. No float tolerance, no model judging.
     */
    static boolean exactMatch(Object actualRaw, Object expectedRaw, String comparator) {
        if ("EXACT_TEXT".equals(comparator)) {
            String a = normalizeText(String.valueOf(actualRaw == null ? "" : actualRaw));
            String b = normalizeText(String.valueOf(expectedRaw == null ? "" : expectedRaw));
            return a.equals(b) || stripTrailingNewline(a).equals(stripTrailingNewline(b));
        }
        Object expected = expectedRaw instanceof String ? tryParse((String) expectedRaw) : expectedRaw;
        Object actual = actualRaw instanceof String ? tryParse((String) actualRaw) : actualRaw;
        return deepEquals(normalizeNumbers(actual), normalizeNumbers(expected));
    }

    private static Object tryParse(String text) {
        try {
            return Json.parse(text);
        } catch (RuntimeException e) {
            return text;
        }
    }

    private static String normalizeText(String s) {
        return s.replace("\r\n", "\n").replace('\r', '\n');
    }

    private static String stripTrailingNewline(String s) {
        return s.endsWith("\n") ? s.substring(0, s.length() - 1) : s;
    }

    private static Object normalizeNumbers(Object value) {
        if (value instanceof Double) {
            double d = (Double) value;
            if (d == Math.floor(d) && Math.abs(d) < 1e15) {
                return Long.valueOf((long) d);
            }
        }
        if (value instanceof List) {
            List<Object> out = new ArrayList<Object>();
            for (Object o : (List<?>) value) {
                out.add(normalizeNumbers(o));
            }
            return out;
        }
        if (value instanceof Map) {
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            for (Map.Entry<?, ?> e : ((Map<?, ?>) value).entrySet()) {
                out.put(String.valueOf(e.getKey()), normalizeNumbers(e.getValue()));
            }
            return out;
        }
        return value;
    }

    private static boolean deepEquals(Object a, Object b) {
        if (a == null || b == null) {
            return a == b;
        }
        if (a instanceof List && b instanceof List) {
            List<?> la = (List<?>) a;
            List<?> lb = (List<?>) b;
            if (la.size() != lb.size()) {
                return false;
            }
            for (int i = 0; i < la.size(); i++) {
                if (!deepEquals(la.get(i), lb.get(i))) {
                    return false;
                }
            }
            return true;
        }
        if (a instanceof Map && b instanceof Map) {
            Map<?, ?> ma = (Map<?, ?>) a;
            Map<?, ?> mb = (Map<?, ?>) b;
            if (ma.size() != mb.size()) {
                return false;
            }
            for (Map.Entry<?, ?> e : ma.entrySet()) {
                if (!mb.containsKey(e.getKey())) {
                    return false;
                }
                if (!deepEquals(e.getValue(), mb.get(e.getKey()))) {
                    return false;
                }
            }
            return true;
        }
        if (a instanceof Number && b instanceof Number) {
            return ((Number) a).doubleValue() == ((Number) b).doubleValue();
        }
        return a.equals(b);
    }

    // -------------------------------------------------------- job helpers

    private void finish(Map<String, Object> job, String status, String failureCode,
                        String failureMessage, Map<String, Object> extra) {
        job.put("status", status);
        job.put("finishedAt", Long.valueOf(System.currentTimeMillis()));
        if (failureCode != null) {
            job.put("failureReasonCode", failureCode);
        }
        if (failureMessage != null) {
            job.put("failureMessage", failureMessage);
        }
        if (extra != null) {
            job.putAll(extra);
        }
    }

    private String snapshotText(String jobId) {
        Map<String, Object> snap = jobs.get(jobId);
        return snap == null ? error("JOB_NOT_FOUND", jobId) : Json.write(snap);
    }

    private void awaitTerminal(String jobId, long seconds) {
        long until = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < until) {
            Map<String, Object> snap = jobs.get(jobId);
            if (snap != null) {
                String status = Json.getString(snap, "status", "");
                synchronized (snap) {
                    if (!"QUEUED".equals(status) && !"RUNNING".equals(status)) {
                        return;
                    }
                }
            }
            try {
                Thread.sleep(50L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    // ------------------------------------------------------ request parts

    private static List<Map<String, Object>> readSources(Map<String, Object> req) {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        if (req.get("sources") instanceof List) {
            for (Object o : Json.array(req.get("sources"))) {
                Map<String, Object> m = Json.object(o);
                String name = Json.getString(m, "name", null);
                String content = Json.getString(m, "content", null);
                if (name == null || content == null) {
                    throw new IllegalArgumentException("each source needs name and content");
                }
                assertSafeName(name);
                out.add(m);
            }
            if (out.isEmpty()) {
                throw new IllegalArgumentException("sources must not be empty");
            }
            return out;
        }
        String source = Json.getString(req, "source", null);
        if (source == null) {
            throw new IllegalArgumentException("either source or sources is required");
        }
        out.add(Json.map("name", suggestedFileName(source), "content", source));
        return out;
    }

    private static void assertSafeName(String name) {
        if (name.contains("/") || name.contains("\\") || name.contains("..")) {
            throw new IllegalArgumentException("unsafe source file name " + name);
        }
        if (!name.endsWith(".java")) {
            throw new IllegalArgumentException("source file name must end with .java");
        }
    }

    static String suggestedFileName(String source) {
        Matcher m = PUBLIC_CLASS.matcher(source);
        return m.find() ? m.group(1) + ".java" : "Solution.java";
    }

    /** Line endings are normalised to LF before hashing, or every later line
     *  number reported back to the student would be off. */
    static String hashOfSources(List<Map<String, Object>> sources) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (Map<String, Object> s : sources) {
                String content = Json.getString(s, "content", "")
                    .replace("\r\n", "\n").replace('\r', '\n');
                digest.update(Json.getString(s, "name", "Solution.java").getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
                digest.update(content.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : digest.digest()) {
                sb.append(String.format("%02x", Integer.valueOf(b & 0xff)));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String fingerprintOf(String jobId, String attemptId, String mode,
                                        String codeHash, String body) {
        Map<String, Object> trimmed = new LinkedHashMap<String, Object>(Json.parseObject(body));
        trimmed.remove("deadlineAt");
        trimmed.remove("requestId");
        List<Map<String, Object>> fingerprintSource = new ArrayList<Map<String, Object>>();
        fingerprintSource.add(Json.map("name", "body.json", "content", Json.write(trimmed)));
        return jobId + "|" + attemptId + "|" + mode + "|" + codeHash + "|"
            + hashOfSources(fingerprintSource);
    }

    /** The executor never trusts the backend: the suite is revalidated here. */
    private static List<Map<String, Object>> readAndValidateSuite(Map<String, Object> req) {
        Object suiteRaw = req.get("testSuite");
        if (suiteRaw == null) {
            throw new IllegalArgumentException("testSuite is required for TEST");
        }
        Map<String, Object> suite = Json.object(suiteRaw);
        String suiteId = Json.getString(suite, "suiteId", null);
        if (suiteId == null) {
            throw new IllegalArgumentException("testSuite.suiteId is required");
        }
        if (!(suite.get("cases") instanceof List)) {
            throw new IllegalArgumentException("testSuite.cases must be an array");
        }
        List<Object> rawCases = Json.array(suite.get("cases"));
        if (rawCases.isEmpty()) {
            throw new IllegalArgumentException("testSuite.cases must not be empty");
        }
        if (rawCases.size() > CASE_LIMIT) {
            throw new IllegalArgumentException("testSuite.cases exceeds the limit of " + CASE_LIMIT);
        }
        long bytes = 0;
        java.util.Set<String> seen = new java.util.HashSet<String>();
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        for (Object o : rawCases) {
            Map<String, Object> c = Json.object(o);
            String caseId = Json.getString(c, "caseId", null);
            if (caseId == null) {
                throw new IllegalArgumentException("every case needs a caseId");
            }
            if (!seen.add(caseId)) {
                throw new IllegalArgumentException("duplicate caseId " + caseId);
            }
            if (!c.containsKey("input")) {
                throw new IllegalArgumentException("case " + caseId + " has no input");
            }
            String comparator = Json.getString(c, "comparator", "EXACT_JSON");
            if (!"EXACT_JSON".equals(comparator) && !"EXACT_TEXT".equals(comparator)) {
                throw new IllegalArgumentException("case " + caseId + " uses unknown comparator "
                    + comparator);
            }
            String visibility = Json.getString(c, "visibility", "PUBLIC");
            if (!"PUBLIC".equals(visibility) && !"HIDDEN".equals(visibility)) {
                throw new IllegalArgumentException("case " + caseId + " has illegal visibility "
                    + visibility);
            }
            bytes += Json.write(c).length();
            if (!c.containsKey("expected") && !"HIDDEN".equals(visibility)) {
                throw new IllegalArgumentException("case " + caseId + " has no expected value");
            }
            out.add(c);
        }
        if (bytes > 256 * 1024) {
            throw new IllegalArgumentException("testSuite is too large (" + bytes + " bytes)");
        }
        return out;
    }

    // ------------------------------------------------------- process utils

    private static final class ProcessResult {
        int exitCode;
        boolean timedOut;
        boolean truncated;
        String stdout = "";
        String stderr = "";

        String combined() {
            return stdout.isEmpty() ? stderr : (stderr.isEmpty() ? stdout : stdout + "\n" + stderr);
        }
    }

    private ProcessResult launch(List<String> cmd, Path cwd, long timeoutMs, int outputLimit)
        throws Exception {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(cwd.toFile());
        pb.redirectErrorStream(false);
        // The student process gets no environment beyond the JVM defaults, so a
        // reference solution or a service credential can never leak into it.
        pb.environment().clear();
        pb.environment().put("LANG", "C.UTF-8");
        Process process = pb.start();
        try {
            process.getOutputStream().close();

            InputStreamGobbler out = new InputStreamGobbler(process.getInputStream(), outputLimit);
            InputStreamGobbler err = new InputStreamGobbler(process.getErrorStream(), outputLimit);
            out.start();
            err.start();

            ProcessResult result = new ProcessResult();
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                try {
                    result.exitCode = process.waitFor(200L, TimeUnit.MILLISECONDS)
                        ? process.exitValue() : result.exitCode;
                    if (!process.isAlive()) {
                        break;
                    }
                    continue;
                } catch (IllegalThreadStateException e) {
                    // still alive, keep waiting until the deadline
                }
            }
            if (process.isAlive()) {
                result.timedOut = true;
                process.destroyForcibly();
                process.waitFor(3, TimeUnit.SECONDS);
                if (process.isAlive()) {
                    // belt and braces on hosts where destroyForcibly is ignored
                    Runtime.getRuntime().exec(new String[]{"kill", "-9", String.valueOf(pidOf(process))});
                    process.waitFor(2, TimeUnit.SECONDS);
                }
            }
            out.join(2000L);
            err.join(2000L);
            result.stdout = out.text();
            result.stderr = err.text();
            result.truncated = out.truncated || err.truncated;
            if (!result.timedOut && !process.isAlive()) {
                try {
                    result.exitCode = process.exitValue();
                } catch (IllegalThreadStateException ignored) {
                    result.exitCode = -1;
                }
            }
            return result;
        } finally {
            process.destroy();
        }
    }

    private static long pidOf(Process process) {
        try {
            java.lang.reflect.Method m = Process.class.getMethod("pid");
            return ((Long) m.invoke(process)).longValue();
        } catch (Exception e) {
            return -1L;
        }
    }

    private static final class InputStreamGobbler extends Thread {
        private final InputStream stream;
        private final int limit;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private boolean truncated;

        InputStreamGobbler(InputStream stream, int limit) {
            this.stream = stream;
            this.limit = limit;
            setDaemon(true);
        }

        @Override public void run() {
            byte[] chunk = new byte[4096];
            try {
                int n;
                while ((n = stream.read(chunk)) > 0) {
                    int room = limit - buffer.size();
                    if (room > 0) {
                        buffer.write(chunk, 0, Math.min(n, room));
                    }
                    if (n > room) {
                        truncated = true;
                    }
                }
            } catch (Exception ignored) {
                // stream closed when the child died, that is fine
            }
        }

        String text() {
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String javaBin() {
        return toolBin("java");
    }

    /** javac lives next to the running JVM in a JDK; refuse early otherwise. */
    private static String toolBin(String tool) {
        String home = System.getProperty("java.home");
        java.io.File direct = new java.io.File(home + java.io.File.separator + "bin"
            + java.io.File.separator + tool);
        if (direct.exists()) {
            return direct.getAbsolutePath();
        }
        // java.home may point at a jre sub directory of the JDK
        java.io.File parent = new java.io.File(home).getParentFile();
        if (parent != null) {
            java.io.File up = new java.io.File(parent, "bin" + java.io.File.separator + tool);
            if (up.exists()) {
                return up.getAbsolutePath();
            }
        }
        return tool;
    }

    private static String readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int n;
        while ((n = in.read(chunk)) > 0) {
            bos.write(chunk, 0, n);
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void respond(HttpExchange ex, int status, String body) throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String error(String code, String message) {
        return Json.write(Json.map("error", Json.map("code", code, "message", message)));
    }

    private static void deleteTree(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try {
            List<Path> all = new ArrayList<Path>();
            Files.walk(dir).sorted(java.util.Comparator.<Path>reverseOrder()).forEach(all::add);
            for (Path p : all) {
                try {
                    Files.deleteIfExists(p);
                } catch (Exception ignored) {
                    // best effort clean-up, never fail the job over it
                }
            }
        } catch (Exception ignored) {
            // best effort
        }
    }

    static final class BuildLocations {
        private BuildLocations() {
        }

        /**
         * The -cp entry that makes runner.Wrapper reachable in the child JVM.
         * getCodeSource already points at the classpath root (or the jar), so
         * it must be used as is - only the trailing separator is dropped.
         */
        static String classpath() {
            String location = Runner.class.getProtectionDomain().getCodeSource()
                .getLocation().getPath();
            while (location.length() > 1 && location.endsWith("/")) {
                location = location.substring(0, location.length() - 1);
            }
            return location;
        }
    }
}
