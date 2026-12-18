package runner;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Zero-dependency JSON reader/writer used by the runner.
 * Design notes that matter for the task-B contract:
 *  - integer literals are parsed as Long, never Double, so a long value keeps
 *    its exact digits end to end (see interface doc section on long handling);
 *  - writer never emits a trailing ".0" for integral values;
 *  - parsing is strict enough to reject malformed payloads, which the accept
 *    layer turns into VALIDATION_ERROR before any student code is executed.
 */
public final class Json {

    private Json() {
    }

    public static Object parse(String text) {
        if (text == null) {
            throw new IllegalArgumentException('n' + "ull json");
        }
        Parser p = new Parser(text);
        p.skipWs();
        Object value = p.readValue();
        p.skipWs();
        if (!p.atEnd()) {
            throw new IllegalArgumentException("trailing characters at offset " + p.pos);
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String text) {
        Object value = parse(text);
        if (!(value instanceof Map)) {
            throw new IllegalArgumentException("expected a json object at top level");
        }
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> object(Object value) {
        if (value instanceof Map) {
            return (Map<String, Object>) value;
        }
        throw new IllegalArgumentException("expected a json object, got " + typeName(value));
    }

    @SuppressWarnings("unchecked")
    public static List<Object> array(Object value) {
        if (value instanceof List) {
            return (List<Object>) value;
        }
        throw new IllegalArgumentException("expected a json array, got " + typeName(value));
    }

    public static String typeName(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Map) {
            return "object";
        }
        if (value instanceof List) {
            return "array";
        }
        if (value instanceof String) {
            return "string";
        }
        if (value instanceof Boolean) {
            return "boolean";
        }
        if (value instanceof Long || value instanceof Integer) {
            return "integer";
        }
        if (value instanceof Double) {
            return "number";
        }
        return value.getClass().getSimpleName();
    }

    public static String write(Object value) {
        StringBuilder sb = new StringBuilder();
        emit(value, sb, 0, false);
        return sb.toString();
    }

    public static String writePretty(Object value) {
        StringBuilder sb = new StringBuilder();
        emit(value, sb, 0, true);
        return sb.toString();
    }

    public static String quote(String s) {
        StringBuilder sb = new StringBuilder();
        emitString(s, sb);
        return sb.toString();
    }

    /** Helper used all over the runner: string field with a default. */
    public static String getString(Map<String, Object> obj, String key, String fallback) {
        Object v = obj.get(key);
        return v instanceof String ? (String) v : fallback;
    }

    public static long getLong(Map<String, Object> obj, String key, long fallback) {
        Object v = obj.get(key);
        if (v instanceof Long) {
            return (Long) v;
        }
        if (v instanceof Integer) {
            return ((Integer) v).longValue();
        }
        if (v instanceof Double) {
            return ((Double) v).longValue();
        }
        if (v instanceof String) {
            try {
                return Long.parseLong(((String) v).trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    public static boolean getBoolean(Map<String, Object> obj, String key, boolean fallback) {
        Object v = obj.get(key);
        return v instanceof Boolean ? (Boolean) v : fallback;
    }

    public static Map<String, Object> map(Object... pairs) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            m.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return m;
    }

    public static List<Object> list(Object... items) {
        List<Object> l = new ArrayList<Object>();
        for (Object o : items) {
            l.add(o);
        }
        return l;
    }

    private static void emit(Object value, StringBuilder sb, int depth, boolean pretty) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof String) {
            emitString((String) value, sb);
        } else if (value instanceof Boolean) {
            sb.append(value.toString());
        } else if (value instanceof Long || value instanceof Integer) {
            sb.append(value.toString());
        } else if (value instanceof Double) {
            double d = (Double) value;
            if (d == Math.floor(d) && !Double.isInfinite(d) && Math.abs(d) < 1e15) {
                sb.append(Long.valueOf((long) d).toString());
            } else {
                sb.append(Double.toString(d));
            }
        } else if (value instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) value;
            indent(sb, "{", depth, pretty);
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) {
                    sb.append(',');
                    newline(sb, depth, pretty);
                }
                first = false;
                emitString(String.valueOf(e.getKey()), sb);
                sb.append(':');
                if (pretty) {
                    sb.append(' ');
                }
                emit(e.getValue(), sb, depth + 1, pretty);
            }
            if (m.isEmpty()) {
                newline(sb, depth, pretty);
            }
            indent(sb, "}", depth, pretty);
        } else if (value instanceof List) {
            List<?> l = (List<?>) value;
            indent(sb, "[", depth, pretty);
            for (int i = 0; i < l.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                    newline(sb, depth, pretty);
                }
                emit(l.get(i), sb, depth + 1, pretty);
            }
            if (l.isEmpty()) {
                newline(sb, depth, pretty);
            }
            indent(sb, "]", depth, pretty);
        } else {
            emitString(String.valueOf(value), sb);
        }
    }

    private static void indent(StringBuilder sb, String brace, int depth, boolean pretty) {
        sb.append(brace);
        if (pretty) {
            newline(sb, depth, true);
        }
    }

    private static void newline(StringBuilder sb, int depth, boolean pretty) {
        if (!pretty) {
            return;
        }
        sb.append('\n');
        for (int i = 0; i <= depth; i++) {
            sb.append("  ");
        }
    }

    private static void emitString(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", Integer.valueOf(c)));
                    } else {
                        sb.append(c);
                    }
                    break;
            }
        }
        sb.append('"');
    }

    private static final class Parser {
        private final String s;
        private int pos;

        Parser(String s) {
            this.s = s;
            this.pos = 0;
        }

        boolean atEnd() {
            return pos >= s.length();
        }

        void skipWs() {
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        Object readValue() {
            skipWs();
            if (atEnd()) {
                throw new IllegalArgumentException("unexpected end of json at offset " + pos);
            }
            char c = s.charAt(pos);
            switch (c) {
                case '{':
                    return readObject();
                case '[':
                    return readArray();
                case '"':
                    return readString();
                case 't':
                    expect("true");
                    return Boolean.TRUE;
                case 'f':
                    expect("false");
                    return Boolean.FALSE;
                case 'n':
                    expect("null");
                    return null;
                default:
                    return readNumber();
            }
        }

        Map<String, Object> readObject() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            pos++;
            skipWs();
            if (!atEnd() && s.charAt(pos) == '}') {
                pos++;
                return m;
            }
            while (true) {
                skipWs();
                if (atEnd() || s.charAt(pos) != '"') {
                    throw new IllegalArgumentException("expected a quoted key at offset " + pos);
                }
                String key = readString();
                skipWs();
                if (atEnd() || s.charAt(pos) != ':') {
                    throw new IllegalArgumentException("expected ':' after key at offset " + pos);
                }
                pos++;
                m.put(key, readValue());
                skipWs();
                if (atEnd()) {
                    throw new IllegalArgumentException("unterminated object");
                }
                char c = s.charAt(pos);
                if (c == ',') {
                    pos++;
                    continue;
                }
                if (c == '}') {
                    pos++;
                    return m;
                }
                throw new IllegalArgumentException("expected ',' or '}' at offset " + pos);
            }
        }

        List<Object> readArray() {
            List<Object> l = new ArrayList<Object>();
            pos++;
            skipWs();
            if (!atEnd() && s.charAt(pos) == ']') {
                pos++;
                return l;
            }
            while (true) {
                l.add(readValue());
                skipWs();
                if (atEnd()) {
                    throw new IllegalArgumentException("unterminated array");
                }
                char c = s.charAt(pos);
                if (c == ',') {
                    pos++;
                    continue;
                }
                if (c == ']') {
                    pos++;
                    return l;
                }
                throw new IllegalArgumentException("expected ',' or ']' at offset " + pos);
            }
        }

        String readString() {
            StringBuilder sb = new StringBuilder();
            pos++;
            while (true) {
                if (atEnd()) {
                    throw new IllegalArgumentException("unterminated string");
                }
                char c = s.charAt(pos++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c != '\\') {
                    sb.append(c);
                    continue;
                }
                if (atEnd()) {
                    throw new IllegalArgumentException("unterminated escape");
                }
                char e = s.charAt(pos++);
                switch (e) {
                    case '"':
                        sb.append('"');
                        break;
                    case '\\':
                        sb.append('\\');
                        break;
                    case '/':
                        sb.append('/');
                        break;
                    case 'b':
                        sb.append('\b');
                        break;
                    case 'f':
                        sb.append('\f');
                        break;
                    case 'n':
                        sb.append('\n');
                        break;
                    case 'r':
                        sb.append('\r');
                        break;
                    case 't':
                        sb.append('\t');
                        break;
                    case 'u':
                        if (pos + 4 > s.length()) {
                            throw new IllegalArgumentException("bad unicode escape");
                        }
                        sb.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
                        pos += 4;
                        break;
                    default:
                        throw new IllegalArgumentException("bad escape character " + e);
                }
            }
        }

        Object readNumber() {
            int start = pos;
            if (!atEnd() && (s.charAt(pos) == '-' || s.charAt(pos) == '+')) {
                pos++;
            }
            boolean floating = false;
            while (!atEnd()) {
                char c = s.charAt(pos);
                if (c >= '0' && c <= '9') {
                    pos++;
                } else if (c == '.' || c == 'e' || c == 'E' || c == '-' || c == '+') {
                    floating = floating || c == '.' || c == 'e' || c == 'E';
                    pos++;
                } else {
                    break;
                }
            }
            String text = s.substring(start, pos);
            if (text.isEmpty()) {
                throw new IllegalArgumentException("unexpected character '" + s.charAt(start)
                        + "' at offset " + start);
            }
            if (floating) {
                return Double.valueOf(text);
            }
            return Long.valueOf(text);
        }

        void expect(String literal) {
            if (!s.startsWith(literal, pos)) {
                throw new IllegalArgumentException("expected '" + literal + "' at offset " + pos);
            }
            pos += literal.length();
        }
    }
}
