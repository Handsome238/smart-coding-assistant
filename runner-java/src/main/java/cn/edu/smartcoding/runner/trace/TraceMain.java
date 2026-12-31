package cn.edu.smartcoding.runner.trace;

import cn.edu.smartcoding.runner.execution.MethodMain;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.sun.jdi.*;
import com.sun.jdi.event.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** JDI and its target share the same network-disabled container, never a host debug port. */
public final class TraceMain {
    private static final ObjectMapper JSON=new ObjectMapper();
    private final ObjectNode spec;
    private final String type;
    private final int limit,depthLimit,arrayLimit;
    private final ArrayNode events=JSON.createArrayNode();
    private final Map<Integer,String> ids=new HashMap<>();
    private final Map<String,ObjectNode> previous=new HashMap<>();
    private int frame,bytes;
    private final AtomicInteger remaining=new AtomicInteger(65536);
    private final long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(14);

    private TraceMain(ObjectNode spec) {
        this.spec=spec;
        type=spec.at("/entrySpec/className").asText();
        limit=spec.at("/traceOptions/maxEvents").asInt();
        depthLimit=spec.at("/traceOptions/maxStackDepth").asInt();
        arrayLimit=spec.at("/traceOptions/maxArrayElements").asInt();
    }
    public static void main(String[] args) throws Exception {
        TraceMain tracer=new TraceMain(JSON.readValue(System.in,ObjectNode.class));
        String status=tracer.run();
        var output=JSON.createObjectNode().put("executionStatus",status);
        output.set("events",tracer.events);
        JSON.writeValue(System.out,output);
    }
    private void drain(InputStream from) {
        Thread.startVirtualThread(()->{
            try (from) {
                byte[] b=new byte[4096];
                for (int n;(n=from.read(b))!=-1;) if (remaining.addAndGet(-n)<0) break;
            } catch(IOException closed) { /* target exited */ }
        });
    }
    private String run() throws Exception {
        boolean main=type.equals("Main");
        var connector=Bootstrap.virtualMachineManager().defaultConnector();
        var args=connector.defaultArguments();
        args.get("main").setValue(main?type:MethodMain.class.getName());
        args.get("options").setValue("-Xmx256m -XX:ActiveProcessorCount=1 -cp \""+System.getProperty("java.class.path")+"\"");
        var vm=connector.launch(args);
        var child=vm.process();
        try {
            drain(child.getInputStream());
            drain(child.getErrorStream());
            byte[] input=main ? spec.at("/input/stdin").asText().getBytes(StandardCharsets.UTF_8)
                    : JSON.writeValueAsBytes(spec.deepCopy().retain("entrySpec","input"));
            Thread.startVirtualThread(()->{
                try(var stream=child.getOutputStream()) { stream.write(input); }
                catch(IOException closed) { /* target exited */ }
            });
            var requests=vm.eventRequestManager();
            var prepare=requests.createClassPrepareRequest();
            prepare.addClassFilter(type);
            prepare.enable();
            var enter=requests.createMethodEntryRequest();
            enter.addClassFilter(type);
            var exit=requests.createMethodExitRequest();
            exit.addClassFilter(type);
            var exceptions=requests.createExceptionRequest(null,true,true);
            loop: while (true) {
                if (System.nanoTime()>=end || remaining.get()<0) {
                    truncate(remaining.get()<0?"VALUE_LIMIT":"TRACE_DEADLINE");
                    return remaining.get()<0?"OUTPUT_LIMIT":"NOT_RUN";
                }
                EventSet set=vm.eventQueue().remove(100);
                if (set==null) continue;
                for (Event event:set) {
                    if (event instanceof VMDeathEvent || event instanceof VMDisconnectEvent) break loop;
                    if (event instanceof ClassPrepareEvent ready) {
                        // Instrument only after the wrapper has parsed input and loaded the student class.
                        enter.enable();
                        exit.enable();
                        exceptions.enable();
                        for (var location:ready.referenceType().allLineLocations())
                            requests.createBreakpointRequest(location).enable();
                    } else if (event instanceof LocatableEvent point) {
                        if (!capture(point)) return "NOT_RUN";
                        if (point instanceof MethodExitEvent && ids.isEmpty() && !point.location().method().name().startsWith("<")) {
                            enter.disable();
                            exit.disable();
                            exceptions.disable();
                        }
                    }
                }
                set.resume();
            }
            // VMDeath can arrive before the OS reports the child's exit. Use the
            // remaining trace budget and keep timeout separate from program errors.
            if (!child.waitFor(Math.max(0,end-System.nanoTime()),TimeUnit.NANOSECONDS)) {
                truncate("TRACE_DEADLINE");
                return "NOT_RUN";
            }
            return child.exitValue()==0?"COMPLETED":"RUNTIME_ERROR";
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }
    private ObjectNode base(String kind,String phase) {
        var row=JSON.createObjectNode().put("eventId",events.size()+1)
                .put("traceId",spec.at("/traceOptions/traceId").asText())
                .put("submissionId",spec.path("submissionId").asText()).put("inputRef",spec.path("inputRef").asText())
                .put("kind",kind).put("phase",phase).putNull("source").putNull("line").putNull("method")
                .put("depth",0).putNull("frameId").putNull("returnValue").putNull("exception")
                .put("truncated",false).putNull("truncationReason");
        row.putObject("variableMeta");
        row.putObject("locals");
        row.putObject("arrays");
        row.putArray("stack");
        row.putArray("changed");
        return row;
    }
    private void truncate(String reason) {
        events.add(base("TRUNCATION","NOT_APPLICABLE").put("truncated",true).put("truncationReason",reason));
    }
    private String id(int depth) { return ids.computeIfAbsent(depth,k->"f-"+(++frame)); }
    private boolean capture(LocatableEvent event) throws Exception {
        var frames=event.thread().frames().stream().filter(f->type.equals(f.location().declaringType().name())).toList();
        if (frames.isEmpty()) return true;
        if (events.size()>=limit-1 || bytes>2200000) {
            truncate(events.size()>=limit-1?"EVENT_LIMIT":"VALUE_LIMIT");
            return false;
        }
        int depth=frames.size();
        ids.keySet().removeIf(d->d>depth);
        var top=frames.getFirst();
        if (event instanceof MethodEntryEvent) ids.remove(depth);
        String key=id(depth);
        ObjectNode row;
        if (event instanceof MethodEntryEvent) row=base("METHOD_ENTER","NOT_APPLICABLE");
        else if (event instanceof MethodExitEvent exit) {
            row=base("METHOD_EXIT","AFTER_RETURN");
            if (event.virtualMachine().canGetMethodReturnValues()) row.set("returnValue",scalar(exit.returnValue()));
        } else if (event instanceof ExceptionEvent exception) {
            row=base("EXCEPTION","ON_EXCEPTION");
            var thrown=exception.exception();
            var detail=thrown.referenceType().fieldByName("detailMessage");
            row.putObject("exception").put("type",thrown.referenceType().name())
                    .put("message",detail==null?"":scalar(thrown.getValue(detail)).asText(""))
                    .put("caught",exception.catchLocation()!=null && type.equals(exception.catchLocation().declaringType().name()));
        } else row=base("LOCATION","BEFORE_LOCATION");
        row.put("frameId",key).put("depth",depth).put("method",type+"."+top.location().method().name())
                .put("source",type+".java");
        if (top.location().lineNumber()>0) row.put("line",top.location().lineNumber());
        if (depth>depthLimit) row.put("truncated",true).put("truncationReason","STACK_LIMIT");
        for (int i=0;i<Math.min(depth,depthLimit);i++) {
            var location=frames.get(i).location();
            var item=row.withArray("stack").addObject().put("frameId",id(depth-i))
                    .put("method",type+"."+location.method().name()).putNull("line");
            if (location.lineNumber()>0) item.put("line",location.lineNumber());
        }
        if (event instanceof BreakpointEvent || event instanceof ExceptionEvent) variables(row,top,key);
        if (event instanceof MethodExitEvent) { ids.remove(depth); previous.remove(key); }
        int size=JSON.writeValueAsBytes(row).length;
        if (size>30000) { truncate("VALUE_LIMIT"); return false; }
        events.add(row);
        bytes+=size;
        return true;
    }
    private JsonNode scalar(Value value) {
        if (value instanceof IntegerValue n) return JSON.valueToTree(n.value());
        if (value instanceof BooleanValue b) return JSON.valueToTree(b.value());
        if (value instanceof StringReference s) return new TextNode(s.value().substring(0,Math.min(512,s.value().length())));
        if (value instanceof PrimitiveValue v) return new TextNode(v.toString());
        if (value instanceof ObjectReference ref) {
            // JDI identity only. Never invoke methods or read fields of student objects.
            return JSON.createObjectNode().put("objectId","o-"+ref.uniqueID())
                    .put("type",ref.referenceType().name()).put("displayStatus","UNSUPPORTED");
        }
        return NullNode.instance;
    }
    private void variables(ObjectNode row,StackFrame top,String key) throws Exception {
        ObjectNode current=JSON.createObjectNode();
        try {
            for (var v:top.visibleVariables()) {
                Value val=top.getValue(v);
                boolean array=v.typeName().endsWith("[]");
                if (v.typeName().endsWith("[][]")) continue;
                var meta=row.withObject("/variableMeta").putObject(v.name())
                        .put("scopeId",key).put("type",v.typeName()).put("truncated",false);
                JsonNode data;
                if (val instanceof ArrayReference a) {
                    int size=Math.min(arrayLimit,a.length());
                    meta.put("totalLength",a.length()).put("capturedLength",size).put("truncated",size!=a.length());
                    var values=JSON.createArrayNode();
                    for (Value elem:a.getValues(0,size)) {
                        if (elem instanceof StringReference s && s.value().length()>512) meta.put("truncated",true);
                        values.add(scalar(elem));
                    }
                    data=values;
                } else {
                    if (val instanceof StringReference s && s.value().length()>512) meta.put("truncated",true);
                    data=scalar(val);
                }
                if (meta.path("truncated").asBoolean()) row.put("truncated",true).put("truncationReason","VALUE_LIMIT");
                row.withObject(array?"/arrays":"/locals").set(v.name(),data);
                current.set(v.name(),data);
            }
        } catch (AbsentInformationException unavailable) { return; }
        var prior=previous.put(key,current);
        if (prior==null) return;
        var names=new TreeSet<String>();
        prior.fieldNames().forEachRemaining(names::add);
        current.fieldNames().forEachRemaining(names::add);
        for (var name:names) {
            var a=prior.get(name);
            var b=current.get(name);
            if (Objects.equals(a,b)) continue;
            if (a!=null && b!=null && a.isArray() && b.isArray() && a.size()==b.size()) {
                for (int i=0;i<a.size();i++) if (!a.get(i).equals(b.get(i)))
                    change(row,key,name,a.get(i),b.get(i)).add(i);
            } else change(row,key,name,a,b);
        }
    }
    private ArrayNode change(ObjectNode row,String key,String name,JsonNode a,JsonNode b) {
        var item=row.withArray("changed").addObject().put("frameId",key).put("scopeId",key).put("name",name)
                .put("changeType",a==null?"ADDED":b==null?"REMOVED":"UPDATED");
        item.set("before",a);
        item.set("after",b);
        return item.putArray("path");
    }
}
