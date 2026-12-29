package cn.edu.smartcoding.runner.execution;

import com.fasterxml.jackson.databind.*;
import java.lang.reflect.*;
import java.util.*;

/** Inside the child only. No credentials, reference solution, or expected answer is supplied. */
public final class MethodMain {
    private static final Map<String,Class<?>> TYPES=Map.of("int",int.class,"long",long.class,
            "boolean",boolean.class,"String",String.class,"int[]",int[].class,"long[]",long[].class,"String[]",String[].class);
    public static void main(String[] args) throws Exception {
        ObjectMapper mapper=new ObjectMapper();
        var payload=mapper.readTree(System.in);
        var entry=payload.get("entrySpec");
        var params=entry.get("parameters");
        Class<?>[] types=new Class<?>[params.size()];
        Object[] values=new Object[params.size()];
        for (int i=0;i<types.length;i++) {
            var p=params.get(i);
            types[i]=TYPES.get(p.get("type").asText());
            values[i]=mapper.convertValue(payload.path("input").get(p.get("name").asText()),types[i]);
        }
        var stream=System.out;
        var method=Class.forName("Solution").getMethod(entry.get("methodName").asText(),types);
        if (!Modifier.isStatic(method.getModifiers()) || method.getReturnType()!=TYPES.get(entry.get("returnType").asText()))
            throw new IllegalArgumentException("Solution method signature mismatch");
        Object result=method.invoke(null,values);
        if (result instanceof Long n) result=n.toString();
        if (result instanceof long[] a) result=Arrays.stream(a).mapToObj(Long::toString).toArray();
        // A compact JSON value cannot contain an unescaped line break.
        stream.print("\n"+mapper.writeValueAsString(result));
        stream.flush();
    }
}
