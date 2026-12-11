package com.gatekeeperx.ruleflow.visitors;

import com.gatekeeperx.ruleflow.utils.MapUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Iterator;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Text helpers for string literal action parameters.
 *
 * <p>{@link #unescapeStringLiteral(String)} turns a {@code string_literal} token into its text value and
 * {@link #interpolate(String, Map)} replaces {@code {{path}}} placeholders with values from the event data.
 * The TypeScript port lives in ruleflow-ts ({@code packages/dsl-core/src/utils/interpolateActionParam.ts})
 * and must keep the same behavior.</p>
 */
public final class ActionParamInterpolator {

    private static final Logger log = LoggerFactory.getLogger(ActionParamInterpolator.class);

    /**
     * A placeholder is {@code {{path}}}, where the path is one or more grammar {@code ID} segments joined by dots,
     * optionally padded with whitespace. Anything else, such as {@code {{1}}}, {@code {{ }}} or {@code {{a-b}}},
     * is left as literal text.
     */
    static final Pattern PLACEHOLDER = Pattern.compile(
        "\\{\\{[ \\t\\n\\x0B\\f\\r]*([a-zA-Z_][a-zA-Z_0-9]*(?:\\.[a-zA-Z_][a-zA-Z_0-9]*)*)[ \\t\\n\\x0B\\f\\r]*\\}\\}");

    /** Sentinel for a path that does not exist in the event data. */
    private static final Object MISSING = new Object();

    private ActionParamInterpolator() {
    }

    /** True when {@code text} contains at least one valid {@code {{path}}} placeholder. */
    public static boolean hasPlaceholder(String text) {
        return text != null && text.contains("{{") && PLACEHOLDER.matcher(text).find();
    }

    /**
     * Removes the outer quotes of a {@code string_literal} token and unescapes {@code \'} and {@code ''}
     * as defined by the {@code SQUOTA_STRING} lexer rule. Any other backslash sequence is kept as written.
     * A token without inner apostrophes keeps its content unchanged.
     */
    public static String unescapeStringLiteral(String token) {
        if (token == null || token.length() < 2 || token.charAt(0) != '\'' || token.charAt(token.length() - 1) != '\'') {
            return token;
        }
        String content = token.substring(1, token.length() - 1);
        if (content.indexOf('\'') < 0) {
            return content;
        }
        StringBuilder out = new StringBuilder(content.length());
        int i = 0;
        while (i < content.length()) {
            char c = content.charAt(i);
            boolean hasNext = i + 1 < content.length();
            if (c == '\\' && hasNext) {
                char next = content.charAt(i + 1);
                if (next == '\'') {
                    out.append('\'');
                } else {
                    out.append(c).append(next);
                }
                i += 2;
            } else if (c == '\'' && hasNext && content.charAt(i + 1) == '\'') {
                out.append('\'');
                i += 2;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    /**
     * Replaces every {@code {{path}}} placeholder with the value found at that path in {@code data}.
     *
     * <ul>
     *   <li>Keys are matched like property references in expressions: exact key first, then ignoring case.</li>
     *   <li>A missing path, a null value or a path that walks through a non-map value becomes an empty string.</li>
     *   <li>Values are written with {@link #formatValue(Object)}.</li>
     *   <li>One single pass: placeholders inside inserted values are not interpolated again.</li>
     *   <li>Never throws.</li>
     * </ul>
     */
    public static String interpolate(String text, Map<String, ?> data) {
        return interpolate(text, data, false);
    }

    /**
     * Same as {@link #interpolate(String, Map)}. When {@code escapeHtml} is true, each inserted value is
     * HTML-escaped with {@link #escapeHtml(String)}; the text around the placeholders is never changed.
     */
    public static String interpolate(String text, Map<String, ?> data, boolean escapeHtml) {
        if (text == null || !text.contains("{{")) {
            return text;
        }
        Matcher matcher = PLACEHOLDER.matcher(text);
        StringBuilder out = new StringBuilder(text.length());
        while (matcher.find()) {
            String value = resolve(matcher.group(1), data);
            if (escapeHtml) {
                value = escapeHtml(value);
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /** Escapes {@code & < > " '} as HTML entities. */
    public static String escapeHtml(String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    /**
     * Writes a resolved value as text, with the same output as ruleflow-ts {@code formatValue}:
     *
     * <ul>
     *   <li>null: empty string.</li>
     *   <li>Floating point numbers: like JavaScript {@code String(number)}, so {@code 10.0} is {@code 10}
     *       and {@code 1.0E-7} is {@code 1e-7}. {@link BigDecimal}: plain notation without trailing zeros.</li>
     *   <li>Lists, arrays and maps: JSON, like JavaScript {@code JSON.stringify}.</li>
     *   <li>Anything else: {@link String#valueOf(Object)}.</li>
     * </ul>
     */
    public static String formatValue(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof Double || value instanceof Float) {
            return formatDouble(((Number) value).doubleValue());
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.signum() == 0 ? "0" : decimal.stripTrailingZeros().toPlainString();
        }
        if (value instanceof Map<?, ?> || value instanceof Collection<?> || value instanceof Object[]) {
            StringBuilder out = new StringBuilder();
            writeJson(value, out);
            return out.toString();
        }
        return String.valueOf(value);
    }

    /** JavaScript {@code Number.prototype.toString()} for a double. */
    static String formatDouble(double d) {
        if (Double.isNaN(d)) {
            return "NaN";
        }
        if (Double.isInfinite(d)) {
            return d > 0 ? "Infinity" : "-Infinity";
        }
        if (d == 0) {
            return "0";
        }
        // Double.toString gives the shortest digits that round-trip (JDK 19+), the same digits JavaScript uses
        BigDecimal decimal = new BigDecimal(Double.toString(d)).stripTrailingZeros();
        double abs = Math.abs(d);
        if (abs >= 1e-6 && abs < 1e21) {
            return decimal.toPlainString();
        }
        String digits = decimal.unscaledValue().abs().toString();
        int exponent = digits.length() - 1 - decimal.scale();
        StringBuilder out = new StringBuilder();
        if (d < 0) {
            out.append('-');
        }
        out.append(digits.charAt(0));
        if (digits.length() > 1) {
            out.append('.').append(digits, 1, digits.length());
        }
        out.append('e').append(exponent >= 0 ? '+' : '-').append(Math.abs(exponent));
        return out.toString();
    }

    private static void writeJson(Object value, StringBuilder out) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof String text) {
            writeJsonString(text, out);
        } else if (value instanceof Boolean) {
            out.append(value);
        } else if (value instanceof Double || value instanceof Float) {
            double d = ((Number) value).doubleValue();
            out.append(Double.isNaN(d) || Double.isInfinite(d) ? "null" : formatDouble(d));
        } else if (value instanceof Number) {
            out.append(formatValue(value));
        } else if (value instanceof Map<?, ?> map) {
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                writeJsonString(String.valueOf(entry.getKey()), out);
                out.append(':');
                writeJson(entry.getValue(), out);
            }
            out.append('}');
        } else if (value instanceof Collection<?> || value instanceof Object[]) {
            Iterator<?> items = value instanceof Collection<?> collection
                ? collection.iterator()
                : java.util.Arrays.asList((Object[]) value).iterator();
            out.append('[');
            boolean first = true;
            while (items.hasNext()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                writeJson(items.next(), out);
            }
            out.append(']');
        } else {
            writeJsonString(String.valueOf(value), out);
        }
    }

    /** JSON string with the escapes of JavaScript {@code JSON.stringify}. */
    private static void writeJsonString(String text, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else if (Character.isHighSurrogate(c) && i + 1 < text.length()
                        && Character.isLowSurrogate(text.charAt(i + 1))) {
                        out.append(c).append(text.charAt(i + 1));
                        i++;
                    } else if (Character.isSurrogate(c)) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }

    @SuppressWarnings("unchecked")
    private static String resolve(String path, Map<String, ?> data) {
        try {
            Object current = data;
            for (String segment : path.split("\\.")) {
                if (!(current instanceof Map<?, ?> map)) {
                    current = MISSING;
                    break;
                }
                Map<String, ?> currentMap = (Map<String, ?>) map;
                if (!MapUtils.containsKeyIgnoreCase(currentMap, segment)) {
                    current = MISSING;
                    break;
                }
                current = MapUtils.getIgnoreCase(currentMap, segment);
            }
            if (current == MISSING) {
                log.debug("Action param placeholder {{{}}} not found in the event, replaced with an empty string", path);
                return "";
            }
            return formatValue(current);
        } catch (RuntimeException e) {
            log.debug("Action param placeholder {{{}}} could not be resolved, replaced with an empty string", path, e);
            return "";
        }
    }
}
