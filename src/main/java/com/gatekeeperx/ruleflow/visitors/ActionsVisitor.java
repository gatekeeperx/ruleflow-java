package com.gatekeeperx.ruleflow.visitors;

import com.gatekeeperx.ruleflow.RuleFlowLanguageParser;
import com.gatekeeperx.ruleflow.utils.Pair;
import com.gatekeeperx.ruleflow.errors.ActionParameterResolutionException;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public class ActionsVisitor {

    private final Visitor visitor;

    public ActionsVisitor(Visitor visitor) {
        this.visitor = visitor;
    }

    public List<Pair<String, Map<String, String>>> visit(RuleFlowLanguageParser.ActionsContext context) {
        return context.action().stream()
            .map(action -> {
            String name;
            if (action.K_ACTION() != null) {
                name = action.param_value.getText().replace("'", "");
            } else if ("manual_review".equals(action.action_id.getText())) {
                name = action.action_id.getText().replace("'", "");
            } else if ("apply_restriction".equals(action.action_id.getText())) {
                name = action.action_id.getText().replace("'", "");
            } else if (action.action_id.getText() != null) {
                name = action.action_id.getText().replace("'", "");
            } else {
                throw new IllegalArgumentException("Cannot find action name or identifier in " + action.getText());
            }
            return new Pair<>(name, new ActionVisitor(visitor, name).visit(action));
        })
        .collect(Collectors.toList());
    }
}

class ActionVisitor {

    /** The only parameter rendered as HTML: the body of send_email. Its interpolated values are HTML-escaped. */
    private static final String SEND_EMAIL = "send_email";
    private static final String SEND_EMAIL_HTML_PARAM = "content";

    private final Visitor visitor;
    private final boolean isSendEmail;

    public ActionVisitor(Visitor visitor, String actionName) {
        this.visitor = visitor;
        this.isSendEmail = SEND_EMAIL.equals(actionName);
    }

    public Map<String, String> visit(RuleFlowLanguageParser.ActionContext action) {
        if (action.action_params() != null) {
            return action.action_params().param_pairs().param_pair().stream()
                .collect(Collectors.toMap(
                    a -> a.field_name.getText().replace("'", ""),
                    a -> evaluateActionParamValue(a.field_name.getText().replace("'", ""), a.field_value)
            ));
        } else {
            return Map.of();
        }
    }

    private String evaluateActionParamValue(String fieldName, RuleFlowLanguageParser.ActionParamValueContext fieldValue) {
        if (fieldValue.validValue() != null) {
            RuleFlowLanguageParser.ValidValueContext validValue = fieldValue.validValue();
            String raw = validValue.getText();
            if (validValue.string != null && ActionParamInterpolator.hasPlaceholder(raw)) {
                // String literal with {{path}} placeholders: unescape it, then replace them with event values
                boolean escapeHtml = isSendEmail && SEND_EMAIL_HTML_PARAM.equals(fieldName);
                String text = ActionParamInterpolator.unescapeStringLiteral(raw);
                return ActionParamInterpolator.interpolate(text, visitor.getData(), escapeHtml);
            }
            // Numbers, booleans, null, current date and string literals without placeholders: unchanged since 0.19.3
            return raw.replace("'", "");
        } else if (fieldValue.validProperty() != null) {
            // Handle property references - resolve the actual value from the request data
            try {
                Object resolvedValue = visitor.visit(fieldValue.validProperty());
                return resolvedValue != null ? resolvedValue.toString() : "null";
            } catch (Exception e) {
                // If property resolution fails, throw a specific exception
                throw new ActionParameterResolutionException(
                    "Failed to resolve property '" + fieldValue.validProperty().getText() + "' in action parameter: " + e.getMessage()
                );
            }
        } else {
            throw new IllegalArgumentException("Unsupported action parameter value type: " + fieldValue.getText());
        }
    }
}