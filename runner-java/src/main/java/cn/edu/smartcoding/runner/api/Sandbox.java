package cn.edu.smartcoding.runner.api;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/** Production uses a fresh container for javac and for each individual input. */
@Component
class Sandbox {
    static final class CleanupFailed extends IOException {}
    record Output(String status, String stdout, String stderr, int exitCode, long millis) {}
    static final String BRIDGE="cn.edu.smartcoding.runner.execution.MethodMain";
    static final String TRACER="cn.edu.smartcoding.runner.trace.TraceMain";
    static final String IMAGE="smart-coding-jdk:21";

    Path workspace(String filename,String source) throws IOException {
        // Private parent keeps the writable bind mount inaccessible to other host users.
        var parent=Files.createTempDirectory("coding-");
        var dir=parent.resolve("work");
        try {
            Files.createDirectory(dir);
            if (Files.getFileStore(dir).supportsFileAttributeView("posix"))
                Files.setPosixFilePermissions(dir,PosixFilePermissions.fromString("rwxrwxrwx"));
            var file=Files.writeString(dir.resolve(filename),source);
            if (Files.getFileStore(dir).supportsFileAttributeView("posix"))
                Files.setPosixFilePermissions(file,PosixFilePermissions.fromString("rw-r--r--"));
            return dir;
        } catch (IOException failure) {
            remove(dir);
            throw failure;
        }
    }
    void remove(Path dir) throws CleanupFailed {
        boolean interrupted=Thread.interrupted();
        try {
            for (int attempt=0;attempt<5;attempt++) {
                if (attempt>0) sleepUninterruptibly(100L * attempt);
                try {
                    if (!Files.exists(dir.getParent())) return;
                    try (var paths=Files.walk(dir.getParent())) {
                        for (var path:paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
                    }
                    return;
                } catch (IOException retry) {
                    if (attempt==4) throw new CleanupFailed();
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }
    List<String> command(String name,Path dir,boolean compile,List<String> args) {
        var cmd=new ArrayList<>(List.of("docker","run","--pull=never","--rm","-i","--name",name,
                "--network=none","--read-only","--user=65534:65534","--cap-drop=ALL","--security-opt=no-new-privileges",
                "--pids-limit=128","--cpus=1","--memory=768m","--memory-swap=768m",
                "--tmpfs=/tmp:rw,nosuid,nodev,size=32m","--workdir=/work","--mount",
                "type=bind,source="+dir.toAbsolutePath()+",target=/work"+(compile?"":",readonly"),IMAGE));
        cmd.addAll(args);
        return cmd;
    }
    String classpath(Path dir) { return "/opt/worker/classes:/opt/worker/lib/*:/work"; }

    void terminate(Process process,String name) throws Exception {
        boolean interrupted=Thread.interrupted();
        try {
            process.destroyForcibly();
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            while (true) {
                long left=end-System.nanoTime();
                if (left<=0) throw new CleanupFailed();
                try {
                    if (process.waitFor(left,TimeUnit.NANOSECONDS)) break;
                    throw new CleanupFailed();
                } catch (InterruptedException e) {
                    interrupted=true;
                }
            }
            ensureRemoved(name);
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    // --rm may already be disposing the container when the output limit or timeout is hit.
    // Confirm removal uninterruptibly so cancellation cannot falsely trip fail-closed health.
    void ensureRemoved(String name) throws Exception {
        boolean interrupted=Thread.interrupted();
        try {
            long[] delays={0, 100, 200, 400, 600, 800};
            for (int attempt=0;attempt<delays.length;attempt++) {
                if (delays[attempt]>0 && sleepUninterruptibly(delays[attempt])) interrupted=true;
                if (removeContainer(name) || containerAbsent(name)) return;
            }
            throw new CleanupFailed();
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    boolean removeContainer(String name) throws Exception {
        return dockerCleanup("rm","-f",name);
    }

    boolean containerAbsent(String name) throws Exception {
        return dockerCleanup("container","ls","--all","--quiet","--filter","name=^/"+name+"$");
    }

    private boolean dockerCleanup(String... arguments) throws Exception {
        var cmd=new ArrayList<>(List.of("docker"));
        cmd.addAll(List.of(arguments));
        var cleanup=new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        boolean interrupted=Thread.interrupted();
        try {
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
            while (true) {
                long left=end-System.nanoTime();
                if (left<=0) throw new CleanupFailed();
                try {
                    if (!cleanup.waitFor(left,TimeUnit.NANOSECONDS)) throw new CleanupFailed();
                    break;
                } catch (InterruptedException e) {
                    interrupted=true;
                }
            }
            return cleanup.exitValue()==0 && ("rm".equals(arguments[0]) || cleanup.getInputStream().read()==-1);
        } finally {
            if (cleanup.isAlive()) cleanup.destroyForcibly();
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private static boolean sleepUninterruptibly(long millis) {
        boolean interrupted=false;
        long end=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(millis);
        while (true) {
            long left=TimeUnit.NANOSECONDS.toMillis(end-System.nanoTime());
            if (left<=0) return interrupted;
            try { Thread.sleep(left); return interrupted; }
            catch (InterruptedException e) { interrupted=true; }
        }
    }

    private static byte[] read(InputStream in,AtomicInteger budget) throws IOException {
        var buffer=new ByteArrayOutputStream();
        byte[] block=new byte[4096];
        for (int n;(n=in.read(block))!=-1;) {
            int left=budget.getAndAdd(-n);
            buffer.write(block,0,Math.min(n,Math.max(0,left)));
            if (left<n) break;
        }
        return buffer.toByteArray();
    }
    Output invoke(Path dir,String target,byte[] input,Instant deadline) throws Exception {
        boolean compile=target.endsWith(".java"), trace=target.equals(TRACER);
        var args=compile?List.of("javac","-J-Xmx256m","-proc:none","-g","-encoding","UTF-8","--release","21",target)
                :List.of("java","-Xmx256m","-XX:ActiveProcessorCount=1","-cp",classpath(dir),target);
        String name="coding-"+UUID.randomUUID();
        long start=System.nanoTime();
        long timeout=Math.min(compile?10000:trace?20000:3000,Duration.between(Instant.now(),deadline).toMillis());
        if (Thread.interrupted() || timeout<=0) throw new InterruptedException();
        var process=new ProcessBuilder(command(name,dir,compile,args)).directory(dir.toFile()).start();
        var budget=new AtomicInteger(trace?3*1024*1024:65536);
        var out=new FutureTask<>(()->read(process.getInputStream(),budget));
        var err=new FutureTask<>(()->read(process.getErrorStream(),budget));
        Thread.startVirtualThread(out);
        Thread.startVirtualThread(err);
        Thread.startVirtualThread(()->{
            try (var stream=process.getOutputStream()) { stream.write(input); }
            catch(IOException closed) { /* The program may exit before consuming all stdin. */ }
        });
        boolean stopped=false, timedOut=false;
        try {
            while (!process.waitFor(20,TimeUnit.MILLISECONDS)) {
                timedOut=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start)>=timeout;
                if (timedOut || budget.get()<0) break;
            }
        } finally {
            if (process.isAlive()) {
                stopped=true;
                try { terminate(process,name); }
                catch (Exception e) { throw new CleanupFailed(); }
            }
        }
        long duration=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
        if (stopped) return new Output(timedOut?"TIME_LIMIT":"OUTPUT_LIMIT","","",-1,duration);
        String stdout=new String(out.get(2,TimeUnit.SECONDS),StandardCharsets.UTF_8);
        String stderr=new String(err.get(2,TimeUnit.SECONDS),StandardCharsets.UTF_8);
        int exit=process.exitValue();
        if (exit>=125 && exit<=127 && (stderr.startsWith("docker:") || stderr.contains("Docker daemon"))) throw new IOException("Container failed");
        String status=budget.get()<0?"OUTPUT_LIMIT":exit==0?"COMPLETED":
                exit==137 || stderr.contains("java.lang.OutOfMemoryError")?"MEMORY_LIMIT":"RUNTIME_ERROR";
        return new Output(status,stdout,stderr,exit,duration);
    }
}
