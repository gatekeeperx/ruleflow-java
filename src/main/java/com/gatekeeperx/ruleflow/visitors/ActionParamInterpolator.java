package com.gatekeeperx.ruleflow.visitors;

import com.gatekeeperx.ruleflow.utils.MapUtils;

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

    /**
     * A placeholder is {@code {{path}}}, where the path is one or more grammar {@code ID} segments joined by dots,
     * optionally padded with whitespace. Anything else, such as {@code {{1}}}, {@code {{ }}} or {@code {{a-b}}},
     * is left as literal text.
     */
    static final Pattern PLACEHOLDER = Pattern.compile(
        "\\{\\{[ \\t\\n\\x0B\\f\\r]*([a-zA-Z_][a-zA-Z_0-9]*(?:\\.[a-zA-Z_][a-zA-Z_0-9]*)*)[ \\t\\n\\x0B\\f\\r]*\\}\\}");

    private ActionParamInterpolator() {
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
     *   <li>Values are written with {@link String#valueOf(Object)}.</li>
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

    @SuppressWarnings("unchecked")
    private static String resolve(String path, Map<String, ?> data) {
        try {
            Object current = data;
            for (String segment : path.split("\\.")) {
                if (!(current instanceof Map<?, ?> map)) {
                    return "";
                }
                Map<String, ?> currentMap = (Map<String, ?>) map;
                if (!MapUtils.containsKeyIgnoreCase(currentMap, segment)) {
                    return "";
                }
                current = MapUtils.getIgnoreCase(currentMap, segment);
            }
            return current == null ? "" : String.valueOf(current);
        } catch (RuntimeException e) {
            return "";
        }
    }
}
