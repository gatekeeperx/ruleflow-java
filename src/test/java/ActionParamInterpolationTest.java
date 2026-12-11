import com.gatekeeperx.ruleflow.RuleFlowLanguageLexer;
import com.gatekeeperx.ruleflow.RuleFlowLanguageParser;
import com.gatekeeperx.ruleflow.Workflow;
import com.gatekeeperx.ruleflow.utils.Pair;
import com.gatekeeperx.ruleflow.visitors.ActionParamInterpolator;
import com.gatekeeperx.ruleflow.visitors.ActionsVisitor;
import com.gatekeeperx.ruleflow.visitors.Visitor;
import com.gatekeeperx.ruleflow.vo.Action;
import com.gatekeeperx.ruleflow.vo.WorkflowResult;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.ToNumberPolicy;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.tree.ParseTree;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

class ActionParamInterpolationTest {

    private static final Gson GSON = new GsonBuilder()
        .setObjectToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE)
        .serializeNulls()
        .create();

    private static String workflowWithParams(String actionName, String params) {
        return "workflow 'test'\n"
            + "    ruleset 'dummy'\n"
            + "        'rule_a' user_id = 15 return block with action('" + actionName + "', {" + params + "})\n"
            + "    default allow\n"
            + "end\n";
    }

    private static Map<String, String> evaluateParams(String params, Map<String, Object> event) {
        return evaluateParams("send_email", params, event);
    }

    private static Map<String, String> evaluateParams(String actionName, String params, Map<String, Object> event) {
        Map<String, Object> request = new HashMap<>(event);
        request.put("user_id", 15);
        WorkflowResult result = new Workflow(workflowWithParams(actionName, params)).evaluate(request);
        Assertions.assertEquals("block", result.getResult(), "rule must match; warnings: " + result.getWarnings());
        List<Action> calls = result.getActionCalls();
        Assertions.assertEquals(1, calls.size());
        Assertions.assertEquals(actionName, calls.get(0).getName());
        return calls.get(0).getParams();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> toMap(JsonElement json) {
        return GSON.fromJson(json, LinkedHashMap.class);
    }

    // ---------------------------------------------------------------------------------------------
    // Shared table (same file and same expected outputs as ruleflow-ts)
    // ---------------------------------------------------------------------------------------------

    @TestFactory
    Stream<DynamicTest> shared_cases_produce_the_expected_content() throws Exception {
        JsonArray cases;
        try (Reader reader = new InputStreamReader(
            ActionParamInterpolationTest.class.getResourceAsStream("/action-interpolation-cases.json"),
            StandardCharsets.UTF_8)) {
            cases = GSON.fromJson(reader, JsonObject.class).getAsJsonArray("cases");
        }
        List<DynamicTest> tests = new ArrayList<>();
        for (JsonElement element : cases) {
            JsonObject testCase = element.getAsJsonObject();
            String name = testCase.get("name").getAsString();
            String param = testCase.get("param").getAsString();
            Map<String, Object> event = toMap(testCase.get("event"));
            String expected = testCase.get("expected").getAsString();
            String action = testCase.has("action") ? testCase.get("action").getAsString() : "send_email";
            String field = testCase.has("field") ? testCase.get("field").getAsString() : "content";
            tests.add(DynamicTest.dynamicTest(name, () ->
                Assertions.assertEquals(expected, evaluateParams(action, "'" + field + "': " + param, event).get(field))));
        }
        Assertions.assertFalse(tests.isEmpty());
        return tests.stream();
    }

    /**
     * The fixture is duplicated in ruleflow-ts (packages/dsl-tests/tests/fixtures). Both repos pin the same hash,
     * so a change in one copy fails here until the other copy and both constants are updated together.
     */
    private static final String SHARED_FIXTURE_SHA256 = "11a5467ec316f64bfec7f410f8449b3a6a7e47af527ffcea0de517087e8eeb37";

    @Test
    void shared_fixture_matches_the_ruleflow_ts_copy() throws Exception {
        byte[] bytes;
        try (InputStream in = ActionParamInterpolationTest.class.getResourceAsStream("/action-interpolation-cases.json")) {
            bytes = in.readAllBytes();
        }
        String sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        Assertions.assertEquals(SHARED_FIXTURE_SHA256, sha256,
            "action-interpolation-cases.json changed: copy it to ruleflow-ts and update the hash in both repos");
    }

    // ---------------------------------------------------------------------------------------------
    // Java specific behavior
    // ---------------------------------------------------------------------------------------------

    @Test
    void subject_and_content_are_interpolated_together() {
        Map<String, String> params = evaluateParams(
            "'to': 'ops@example.com', 'subject': 'Alerta {{customer.name}}', 'content': 'Cliente {{customer.name}} con monto {{amount}}'",
            Map.of("customer", Map.of("name", "Ana"), "amount", 250));
        Assertions.assertEquals(Map.of(
            "to", "ops@example.com",
            "subject", "Alerta Ana",
            "content", "Cliente Ana con monto 250"), params);
    }

    @Test
    void java_values_are_written_like_ruleflow_ts() {
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("k", "v");
        nested.put("z", null);
        nested.put("d", 3.0d);
        nested.put("arr", new Object[] {1, 2L});
        Map<String, Object> event = new HashMap<>();
        event.put("decimal", 10.5d);
        event.put("whole", 10.0d);
        event.put("float", 2.5f);
        event.put("big", new BigDecimal("10.50"));
        event.put("long", 123456789012345L);
        event.put("list", List.of("a", "b"));
        event.put("map", nested);
        Map<String, String> params = evaluateParams("notify",
            "'d': '{{decimal}}', 'w': '{{whole}}', 'f': '{{float}}', 'b': '{{big}}', 'n': '{{long}}', 'l': '{{list}}', 'm': '{{map}}'",
            event);
        Assertions.assertEquals("10.5", params.get("d"));
        Assertions.assertEquals("10", params.get("w"));
        Assertions.assertEquals("2.5", params.get("f"));
        Assertions.assertEquals("10.5", params.get("b"));
        Assertions.assertEquals("123456789012345", params.get("n"));
        Assertions.assertEquals("[\"a\",\"b\"]", params.get("l"));
        Assertions.assertEquals("{\"k\":\"v\",\"z\":null,\"d\":3,\"arr\":[1,2]}", params.get("m"));
    }

    @Test
    void doubles_are_written_like_javascript_numbers() {
        Assertions.assertEquals("0", ActionParamInterpolator.formatValue(0.0d));
        Assertions.assertEquals("0", ActionParamInterpolator.formatValue(-0.0d));
        Assertions.assertEquals("0.1", ActionParamInterpolator.formatValue(0.1d));
        Assertions.assertEquals("0.000001", ActionParamInterpolator.formatValue(1e-6d));
        Assertions.assertEquals("1e-7", ActionParamInterpolator.formatValue(1e-7d));
        Assertions.assertEquals("1.5e-7", ActionParamInterpolator.formatValue(1.5e-7d));
        Assertions.assertEquals("100000000000000000000", ActionParamInterpolator.formatValue(1e20d));
        Assertions.assertEquals("1e+21", ActionParamInterpolator.formatValue(1e21d));
        Assertions.assertEquals("-1.25e+22", ActionParamInterpolator.formatValue(-1.25e22d));
        Assertions.assertEquals("NaN", ActionParamInterpolator.formatValue(Double.NaN));
        Assertions.assertEquals("Infinity", ActionParamInterpolator.formatValue(Double.POSITIVE_INFINITY));
        Assertions.assertEquals("-Infinity", ActionParamInterpolator.formatValue(Double.NEGATIVE_INFINITY));
        Assertions.assertEquals("", ActionParamInterpolator.formatValue(null));
        Assertions.assertEquals("[null,null]", ActionParamInterpolator.formatValue(Arrays.asList(Double.NaN, null)));
    }

    @Test
    void literals_without_placeholders_keep_the_0_19_3_apostrophe_handling() {
        Map<String, String> params = evaluateParams(
            "'a': 'it''s', 'b': 'O\\'Brien', 'c': 'Code {{1}} it''s', 'd': 'it''s {{customer.name}}'",
            Map.of("customer", Map.of("name", "Ana")));
        Assertions.assertEquals("its", params.get("a"));
        Assertions.assertEquals("O\\Brien", params.get("b"));
        Assertions.assertEquals("Code {{1}} its", params.get("c"));
        Assertions.assertEquals("it's Ana", params.get("d"));
    }

    @Test
    void only_the_send_email_content_is_html_escaped() {
        Map<String, Object> event = Map.of("v", "<b>&'\"");
        Map<String, String> email = evaluateParams(
            "'to': '{{v}}', 'subject': '{{v}}', 'content': '{{v}}', 'other': '{{v}}'", event);
        Assertions.assertEquals("<b>&'\"", email.get("to"));
        Assertions.assertEquals("<b>&'\"", email.get("subject"));
        Assertions.assertEquals("<b>&'\"", email.get("other"));
        Assertions.assertEquals("&lt;b&gt;&amp;&#39;&quot;", email.get("content"));
        Assertions.assertEquals("<b>&'\"", evaluateParams("notify", "'content': '{{v}}'", event).get("content"));
    }

    @Test
    void interpolate_never_throws() {
        Map<String, Object> broken = new HashMap<>() {
            @Override
            public Object get(Object key) {
                throw new IllegalStateException("boom");
            }
        };
        broken.put("customer", "x");
        Assertions.assertEquals("Hola !", ActionParamInterpolator.interpolate("Hola {{customer}}!", broken));
        Assertions.assertEquals("Hola !", ActionParamInterpolator.interpolate("Hola {{customer}}!", null));
        Assertions.assertNull(ActionParamInterpolator.interpolate(null, Map.of()));
    }

    @Test
    void text_without_braces_is_returned_as_the_same_instance() {
        String text = "nothing to do";
        Assertions.assertSame(text, ActionParamInterpolator.interpolate(text, Map.of("a", 1)));
    }

    @Test
    void unescape_only_touches_string_literal_tokens() {
        Assertions.assertEquals("abc", ActionParamInterpolator.unescapeStringLiteral("'abc'"));
        Assertions.assertEquals("it's", ActionParamInterpolator.unescapeStringLiteral("'it\\'s'"));
        Assertions.assertEquals("it's", ActionParamInterpolator.unescapeStringLiteral("'it''s'"));
        Assertions.assertEquals("", ActionParamInterpolator.unescapeStringLiteral("''"));
        Assertions.assertEquals("15", ActionParamInterpolator.unescapeStringLiteral("15"));
        Assertions.assertNull(ActionParamInterpolator.unescapeStringLiteral(null));
    }

    @Test
    void numbers_booleans_null_and_properties_keep_their_current_behavior() {
        Map<String, String> params = evaluateParams(
            "'n': 10, 'd': 2.5, 'b': true, 'z': null, 'p': customer.name, 'q': amount",
            Map.of("customer", Map.of("name", "Ana {{x}}"), "amount", 7));
        Assertions.assertEquals("10", params.get("n"));
        Assertions.assertEquals("2.5", params.get("d"));
        Assertions.assertEquals("true", params.get("b"));
        Assertions.assertEquals("null", params.get("z"));
        // Unquoted property references are resolved as before and are not interpolated
        Assertions.assertEquals("Ana {{x}}", params.get("p"));
        Assertions.assertEquals("7", params.get("q"));
    }

    @Test
    void set_variables_and_decision_are_not_affected() {
        String workflow = """
            workflow 'test'
                ruleset 'dummy'
                    'rule_a' amount > 100 set $score = amount * 2 return block with action('send_email', {'content': 'Monto {{amount}}'})
                default allow
            end
        """;
        WorkflowResult result = new Workflow(workflow).evaluate(Map.of("amount", 150));
        Assertions.assertEquals("block", result.getResult());
        Assertions.assertEquals("Monto 150", result.getActionCalls().get(0).getParams().get("content"));
        Assertions.assertEquals(300, ((Number) result.getVariables().get("score")).intValue());
    }

    // ---------------------------------------------------------------------------------------------
    // Guarantee 1: byte for byte compatibility with 0.19.3
    // ---------------------------------------------------------------------------------------------

    /** Parameters in use today: none contains {{, \' or ''. */
    private static final List<String> CURRENT_PARAMS = List.of(
        "'ops@example.com'",
        "'fraud-team@gatekeeperx.com,risk@gatekeeperx.com'",
        "'Transaccion sospechosa'",
        "'Se detecto una transaccion de alto riesgo. Revisar en la consola.'",
        "'high_risk'",
        "'tag-1'",
        "'vip,blocked,review'",
        "'__b64__PGgxPkFsZXJ0YTwvaDE+PHA+UmV2aXNhciBsYSB0cmFuc2FjY2lvbjwvcD4='",
        "'https://hooks.example.com/notify?source=ruleflow&level=2'",
        "'Monto > 1000 & pais = CO'",
        "'{curly} [brackets] (parens) $dollar #hash %percent'",
        "'linea1\\nlinea2'",
        "'C:\\\\ruta\\\\archivo'",
        "'Acentos: acción, información, niño'",
        "'  spaces around  '",
        "''",
        "'{MONITOR_NAME}'",
        "'single { brace and } brace'",
        "15",
        "0",
        "2.75",
        "true",
        "false",
        "null"
    );

    private static String legacyLiteral(String token) {
        return token.replace("'", "");
    }

    @Test
    void current_parameters_produce_exactly_the_same_output_as_0_19_3() {
        Map<String, Object> event = Map.of("customer", Map.of("name", "Ana", "email", "ana@example.com"), "amount", 120);
        StringBuilder params = new StringBuilder();
        for (int i = 0; i < CURRENT_PARAMS.size(); i++) {
            if (i > 0) params.append(", ");
            params.append("'p").append(i).append("': ").append(CURRENT_PARAMS.get(i));
        }
        params.append(", 'prop_simple': amount, 'prop_nested': customer.email");
        Map<String, String> actual = evaluateParams(params.toString(), event);

        for (int i = 0; i < CURRENT_PARAMS.size(); i++) {
            Assertions.assertEquals(legacyLiteral(CURRENT_PARAMS.get(i)), actual.get("p" + i), "param " + CURRENT_PARAMS.get(i));
        }
        Assertions.assertEquals("120", actual.get("prop_simple"));
        Assertions.assertEquals("ana@example.com", actual.get("prop_nested"));
    }

    // ---------------------------------------------------------------------------------------------
    // Guarantee 4: differential, legacy ActionsVisitor (0.19.3) against the new one
    // ---------------------------------------------------------------------------------------------

    /** Copy of the 0.19.3 parameter evaluation, kept here only to compare against. */
    private static Map<String, String> legacyParams(RuleFlowLanguageParser.ActionContext action, Visitor visitor) {
        Map<String, String> out = new HashMap<>();
        if (action.action_params() == null) {
            return out;
        }
        for (RuleFlowLanguageParser.Param_pairContext pair : action.action_params().param_pairs().param_pair()) {
            String key = pair.field_name.getText().replace("'", "");
            RuleFlowLanguageParser.ActionParamValueContext value = pair.field_value;
            String resolved;
            if (value.validValue() != null) {
                resolved = value.validValue().getText().replace("'", "");
            } else {
                Object property = visitor.visit(value.validProperty());
                resolved = property != null ? property.toString() : "null";
            }
            out.put(key, resolved);
        }
        return out;
    }

    private static void collectActions(ParseTree node, List<RuleFlowLanguageParser.ActionsContext> found) {
        if (node instanceof RuleFlowLanguageParser.ActionsContext actions) {
            found.add(actions);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            collectActions(node.getChild(i), found);
        }
    }

    private static boolean mayDiffer(String rawParamText) {
        return ActionParamInterpolator.hasPlaceholder(rawParamText);
    }

    private static final String DIFFERENTIAL_WORKFLOW = """
        workflow 'differential'
            ruleset 'emails'
                'r1' amount > 100 return block with action('send_email', {'to': 'ops@example.com', 'subject': 'Alerta {{customer.name}}', 'content': '__b64__SGVsbG8='})
                'r2' amount > 50 return review with manual_review({'queue': 'high_risk', 'reason': 'It''s a review for {{customer.email}}'}) AND apply_restriction({'type': 'block_card', 'card': card.last4})
                'r3' amount > 10 return allow with action('tag', {'tags': 'vip,blocked', 'score': 15, 'enabled': true, 'note': 'O\\'Brien', 'empty': '', 'twilio': 'Code {{1}}'})
                'r4' amount > 0 return allow with action('webhook', {'url': 'https://hooks.example.com/x?a=1&b=2', 'customer': customer.name, 'raw': '{MONITOR_NAME}'})
            default allow
        end
        """;

    @Test
    void only_parameters_with_placeholders_differ_from_0_19_3() {
        RuleFlowLanguageLexer lexer = new RuleFlowLanguageLexer(CharStreams.fromString(DIFFERENTIAL_WORKFLOW));
        RuleFlowLanguageParser parser = new RuleFlowLanguageParser(new CommonTokenStream(lexer));
        ParseTree tree = parser.parse();
        Assertions.assertEquals(0, parser.getNumberOfSyntaxErrors());

        List<RuleFlowLanguageParser.ActionsContext> allActions = new ArrayList<>();
        collectActions(tree, allActions);
        Assertions.assertEquals(4, allActions.size());

        List<Map<String, Object>> events = List.of(
            Map.of("amount", 150, "customer", Map.of("name", "Ana", "email", "ana@example.com"), "card", Map.of("last4", "4242")),
            Map.of("amount", 60, "customer", Map.of("name", "{{customer.email}}"), "card", Map.of("last4", "0000")),
            Map.of("amount", 20, "customer", Map.of("name", "Luis"), "card", Map.of("last4", "1111")));

        int differing = 0;
        int identical = 0;
        for (Map<String, Object> event : events) {
            Visitor visitor = new Visitor(event, Map.of(), event);
            for (RuleFlowLanguageParser.ActionsContext actionsCtx : allActions) {
                List<Pair<String, Map<String, String>>> current = new ActionsVisitor(visitor).visit(actionsCtx);
                List<RuleFlowLanguageParser.ActionContext> actionCtxs = actionsCtx.action();
                Assertions.assertEquals(actionCtxs.size(), current.size());
                for (int i = 0; i < actionCtxs.size(); i++) {
                    RuleFlowLanguageParser.ActionContext actionCtx = actionCtxs.get(i);
                    Map<String, String> legacy = legacyParams(actionCtx, visitor);
                    Map<String, String> now = current.get(i).getValue();
                    Assertions.assertEquals(legacy.keySet(), now.keySet());
                    for (RuleFlowLanguageParser.Param_pairContext pair : actionCtx.action_params().param_pairs().param_pair()) {
                        String key = pair.field_name.getText().replace("'", "");
                        String raw = pair.field_value.getText();
                        if (mayDiffer(raw)) {
                            differing++;
                        } else {
                            identical++;
                            Assertions.assertEquals(legacy.get(key), now.get(key), "param " + key + " = " + raw);
                        }
                    }
                }
            }
        }
        Assertions.assertTrue(identical > 0);
        Assertions.assertTrue(differing > 0);
    }

    @Test
    void differing_parameters_change_only_as_intended() {
        Map<String, Object> event = Map.of("amount", 150, "customer", Map.of("name", "Ana", "email", "ana@example.com"), "card", Map.of("last4", "4242"));
        Visitor visitor = new Visitor(event, Map.of(), event);
        RuleFlowLanguageParser parser = new RuleFlowLanguageParser(new CommonTokenStream(
            new RuleFlowLanguageLexer(CharStreams.fromString(DIFFERENTIAL_WORKFLOW))));
        List<RuleFlowLanguageParser.ActionsContext> allActions = new ArrayList<>();
        collectActions(parser.parse(), allActions);

        Map<String, String> r1 = new ActionsVisitor(visitor).visit(allActions.get(0)).get(0).getValue();
        Map<String, String> r2 = new ActionsVisitor(visitor).visit(allActions.get(1)).get(0).getValue();
        Map<String, String> r3 = new ActionsVisitor(visitor).visit(allActions.get(2)).get(0).getValue();

        Assertions.assertEquals("Alerta Ana", r1.get("subject"));
        Assertions.assertEquals("It's a review for ana@example.com", r2.get("reason"));
        // No valid placeholder: same output as 0.19.3
        Assertions.assertEquals("O\\Brien", r3.get("note"));
        Assertions.assertEquals("Code {{1}}", r3.get("twilio"));

        Assertions.assertEquals("Alerta {{customer.name}}", legacyParams(allActions.get(0).action(0), visitor).get("subject"));
        Assertions.assertEquals("Its a review for {{customer.email}}", legacyParams(allActions.get(1).action(0), visitor).get("reason"));
        Assertions.assertEquals("O\\Brien", legacyParams(allActions.get(2).action(0), visitor).get("note"));
    }
}
