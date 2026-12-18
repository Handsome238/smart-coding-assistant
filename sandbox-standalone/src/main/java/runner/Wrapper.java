package runner;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

/**
 * Trusted wrapper. It is compiled by the runner project (never by the student)
 * and launched in its own JVM together with the compiled student classes.
 *
 * Responsibilities, per the interface contract:
 *  - JAVA_METHOD mode: read the declared parameter list, turn the named JSON
 *    arguments into real Java arguments and invoke the student static method.
 *  - JAVA_MAIN mode: hand stdin over to Main.main(String[]) and keep whatever
 *    the program printed as the actual value.
 *  - long / long[] arrive as decimal strings so no precision is lost in JSON;
 *    converting them back is this class' job.
 *  - the outcome is written to a result file, never to stdout, so student
 *    stdout can be captured verbatim without any marker parsing.
 */
public final class Wrapper {

    private Wrapper() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("usage: Wrapper <spec.json> <result.json>");
            System.exit(64);
            return;
        }
        String specText = new String(Files.readAllBytes(Paths.get(args[0])), StandardCharsets.UTF_8);
        Path resultFile = Paths.get(args[1]);
        Map<String, Object> spec;
        try {
            spec = Json.parseObject(specText);
        } catch (RuntimeException e) {
            writeResult(resultFile, Json.map("status", "SPEC_ERROR",
                    "message", String.valueOf(e.getMessage())));
            System.exit(65);
            return;
        }

        String mode = Json.getString(spec, "mode", "JAVA_METHOD");
        if ("JAVA_MAIN".equals(mode)) {
            runMain(spec, resultFile);
        } else if ("JAVA_METHOD".equals(mode)) {
            runMethod(spec, resultFile);
        } else {
            writeResult(resultFile, Json.map("status", "CAPABILITY_UNSUPPORTED",
                    "message", "unsupported entry mode " + mode));
            System.exit(66);
        }
    }

    private static void runMethod(Map<String, Object> spec, Path resultFile) throws Exception {
        String className = Json.getString(spec, "className", "Solution");
        String methodName = Json.getString(spec, "methodName", null);
        String returnType = Json.getString(spec, "returnType", "void");
        if (methodName == null) {
            writeResult(resultFile, Json.map("status", "SPEC_ERROR",
                    "message", "methodName is required for JAVA_METHOD"));
            System.exit(65);
            return;
        }
        Map<String, Object> input = Json.object(spec.get("input"));

        Class<?> clazz = Class.forName(className);
        List<Object> declared = Json.array(spec.get("parameters"));
        Class<?>[] paramTypes = new Class<?>[declared.size()];
        Object[] callArgs = new Object[declared.size()];
        for (int i = 0; i < declared.size(); i++) {
            Map<String, Object> p = Json.object(declared.get(i));
            String name = Json.getString(p, "name", null);
            String type = Json.getString(p, "type", null);
            if (name == null || type == null) {
                writeResult(resultFile, Json.map("status", "SPEC_ERROR",
                        "message", "every parameter needs name and type"));
                System.exit(65);
                return;
            }
            if (!input.containsKey(name)) {
                writeResult(resultFile, Json.map("status", "SPEC_ERROR",
                        "message", "input is missing declared parameter " + name));
                System.exit(65);
                return;
            }
            paramTypes[i] = toClass(type);
            callArgs[i] = convert(input.get(name), type, name);
        }

        Method method;
        try {
            method = clazz.getMethod(methodName, paramTypes);
        } catch (NoSuchMethodException e) {
            writeResult(resultFile, Json.map("status", "NO_SUCH_METHOD",
                    "message", "public static method not found: " + className + "." + methodName
                            + signature(paramTypes)));
            System.exit(67);
            return;
        }
        method.setAccessible(true);

        long started = System.nanoTime();
        Object returned;
        try {
            returned = method.invoke(null, callArgs);
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            writeResult(resultFile, Json.map(
                    "status", "EXCEPTION",
                    "exceptionClass", cause.getClass().getName(),
                    "message", String.valueOf(cause.getMessage()),
                    "elapsedMillis", Long.valueOf((System.nanoTime() - started) / 1000000L)));
            System.exit(42);
            return;
        }

        long elapsed = (System.nanoTime() - started) / 1000000L;
        Map<String, Object> result = Json.map(
                "status", "OK",
                "kind", "VALUE",
                "valueType", returnType,
                "value", toJsonValue(returned, returnType),
                "elapsedMillis", Long.valueOf(elapsed));
        writeResult(resultFile, result);
    }

    private static void runMain(Map<String, Object> spec, Path resultFile) throws Exception {
        String className = Json.getString(spec, "className", "Main");
        String stdin = Json.getString(spec, "stdin", "");
        List<Object> argList = Json.array(spec.get("args"));
        String[] argv = new String[argList.size()];
        for (int i = 0; i < argv.length; i++) {
            argv[i] = String.valueOf(argList.get(i));
        }

        Class<?> clazz = Class.forName(className);
        Method method = clazz.getMethod("main", String[].class);
        method.setAccessible(true);

        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;
        InputStream originalIn = System.in;
        final int limit = (int) Json.getLong(spec, "outputLimitBytes", 65536L);
        BoundedCapture captured = new BoundedCapture(limit);
        String charset = System.getProperty("stdout.encoding", "UTF-8");
        long started = System.nanoTime();
        try {
            System.setIn(new java.io.ByteArrayInputStream(stdin.getBytes(StandardCharsets.UTF_8)));
            PrintStream tap = new PrintStream(captured, true, charset);
            System.setOut(tap);
            System.setErr(tap);
            method.invoke(null, (Object) argv);
            System.out.flush();
            System.err.flush();
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            System.setOut(originalOut);
            System.setErr(originalErr);
            System.setIn(originalIn);
            writeResult(resultFile, Json.map(
                    "status", "EXCEPTION",
                    "exceptionClass", cause.getClass().getName(),
                    "message", String.valueOf(cause.getMessage()),
                    "stdout", captured.toString(charset),
                    "outputTruncated", Boolean.valueOf(captured.truncated),
                    "elapsedMillis", Long.valueOf((System.nanoTime() - started) / 1000000L)));
            System.exit(42);
            return;
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
            System.setIn(originalIn);
        }

        long elapsed = (System.nanoTime() - started) / 1000000L;
        writeResult(resultFile, Json.map(
                "status", "OK",
                "kind", "STDOUT",
                "valueType", "string",
                "value", captured.toString(charset),
                "outputTruncated", Boolean.valueOf(captured.truncated),
                "elapsedMillis", Long.valueOf(elapsed)));
    }

    private static String signature(Class<?>[] types) {
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < types.length; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(types[i].getSimpleName());
        }
        return sb.append(')').toString();
    }

    private static Class<?> toClass(String type) {
        switch (type) {
            case "int":
                return int.class;
            case "long":
                return long.class;
            case "boolean":
                return boolean.class;
            case "double":
                return double.class;
            case "float":
                return float.class;
            case "String":
                return String.class;
            case "int[]":
                return int[].class;
            case "long[]":
                return long[].class;
            case "double[]":
                return double[].class;
            case "String[]":
                return String[].class;
            default:
                throw new IllegalArgumentException("unsupported parameter type " + type);
        }
    }

    private static Object convert(Object raw, String type, String name) {
        switch (type) {
            case "int":
                return Integer.valueOf((int) asLong(raw, type, name));
            case "long":
                return Long.valueOf(asLong(raw, type, name));
            case "boolean":
                if (raw instanceof Boolean) {
                    return raw;
                }
                throw new IllegalArgumentException("parameter " + name + " expects a boolean");
            case "double":
                return Double.valueOf(asDouble(raw, name));
            case "float":
                return Float.valueOf((float) asDouble(raw, name));
            case "String":
                if (raw instanceof String) {
                    return raw;
                }
                throw new IllegalArgumentException("parameter " + name + " expects a string");
            case "int[]": {
                List<Object> items = Json.array(raw);
                int[] arr = new int[items.size()];
                for (int i = 0; i < arr.length; i++) {
                    arr[i] = (int) asLong(items.get(i), type, name);
                }
                return arr;
            }
            case "long[]": {
                List<Object> items = Json.array(raw);
                long[] arr = new long[items.size()];
                for (int i = 0; i < arr.length; i++) {
                    arr[i] = asLong(items.get(i), type, name);
                }
                return arr;
            }
            case "double[]": {
                List<Object> items = Json.array(raw);
                double[] arr = new double[items.size()];
                for (int i = 0; i < arr.length; i++) {
                    arr[i] = asDouble(items.get(i), name);
                }
                return arr;
            }
            case "String[]": {
                List<Object> items = Json.array(raw);
                String[] arr = new String[items.size()];
                for (int i = 0; i < arr.length; i++) {
                    arr[i] = String.valueOf(items.get(i));
                }
                return arr;
            }
            default:
                throw new IllegalArgumentException("unsupported parameter type " + type);
        }
    }

    /**
     * long and long[] are carried as decimal strings inside JSON so a value
     * beyond the 2^53 safe integer range survives transport untouched.
     */
    private static long asLong(Object raw, String type, String name) {
        if (raw instanceof Long || raw instanceof Integer) {
            return ((Number) raw).longValue();
        }
        if (raw instanceof String) {
            try {
                return Long.parseLong(((String) raw).trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("parameter " + name + " of type " + type
                        + " is not a valid decimal integer: " + raw);
            }
        }
        throw new IllegalArgumentException("parameter " + name + " of type " + type
                + " expects a string or integer, got " + Json.typeName(raw));
    }

    private static double asDouble(Object raw, String name) {
        if (raw instanceof Number) {
            return ((Number) raw).doubleValue();
        }
        if (raw instanceof String) {
            return Double.parseDouble(((String) raw).trim());
        }
        throw new IllegalArgumentException("parameter " + name + " expects a number");
    }

    /**
     * Return values keep their declared type on the way out: a long becomes a
     * decimal string, arrays become JSON arrays, void becomes an explicit null.
     */
    private static Object toJsonValue(Object returned, String returnType) {
        if (returned == null) {
            return null;
        }
        if ("long".equals(returnType)) {
            return String.valueOf(((Long) returned).longValue());
        }
        if (returned.getClass().isArray()) {
            int len = Array.getLength(returned);
            List<Object> out = new java.util.ArrayList<Object>(len);
            boolean asText = "long[]".equals(returnType);
            for (int i = 0; i < len; i++) {
                Object item = Array.get(returned, i);
                out.add(asText && item instanceof Long ? String.valueOf(item) : item);
            }
            return out;
        }
        return returned;
    }

    /** Collects at most limit bytes and then reports that the rest was cut. */
    private static final class BoundedCapture extends java.io.OutputStream {
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private final int limit;
        boolean truncated;

        BoundedCapture(int limit) {
            this.limit = limit;
        }

        @Override public void write(int b) {
            if (buffer.size() < limit) {
                buffer.write(b);
            } else {
                truncated = true;
            }
        }

        @Override public void write(byte[] b, int off, int len) {
            int room = limit - buffer.size();
            if (room <= 0) {
                if (len > 0) {
                    truncated = true;
                }
                return;
            }
            int take = Math.min(room, len);
            buffer.write(b, off, take);
            if (take < len) {
                truncated = true;
            }
        }

        @Override public void flush() {
        }

        String toString(String charset) throws java.io.UnsupportedEncodingException {
            return buffer.toString(charset);
        }
    }

    private static void writeResult(Path file, Map<String, Object> result) throws Exception {
        String text = Json.write(result);
        Files.write(file, text.getBytes(StandardCharsets.UTF_8));
    }
}
