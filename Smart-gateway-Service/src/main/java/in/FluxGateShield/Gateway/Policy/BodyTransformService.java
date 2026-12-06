package in.FluxGateShield.Gateway.Policy;

import in.FluxGateShield.Gateway.DTOs.RoutePolicies;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * NEW - policies.requestTransform / policies.responseTransform: change the BODY on the way through.
 * <pre>
 *   ADD_FIELD     {"action":"ADD_FIELD","field":"meta.source","value":"gateway"}   creates "meta" if missing
 *   REMOVE_FIELD  {"action":"REMOVE_FIELD","field":"internal.debug"}
 *   RENAME_FIELD  {"action":"RENAME_FIELD","field":"user_name","newName":"userName"}
 *   REPLACE_TEXT  {"action":"REPLACE_TEXT","pattern":"http://old-host","replacement":"https://new-host"}  (any text body)
 * </pre>
 * Field rules only work on JSON bodies; for a JSON array they are applied to every object in it.
 * Compressed bodies (Content-Encoding: gzip ...) are left untouched.
 * Rules run in the order they are listed. A body that cannot be parsed is passed on unchanged (logged).
 */
@Slf4j
@Service
public class BodyTransformService {

    private final ObjectMapper objectMapper;

    public BodyTransformService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public byte[] apply(List<RoutePolicies.TransformRule> rules, byte[] body, HttpHeaders headers, String routeId) {
        if (rules == null || rules.isEmpty() || body == null || body.length == 0) {
            return body;
        }
        if (headers.getFirst(HttpHeaders.CONTENT_ENCODING) != null) {
            log.debug("Route {}: body is compressed, transforms skipped", routeId);
            return body;
        }
        boolean json = isJson(headers, body);
        try {
            JsonNode tree = null;
            String text = null;
            for (RoutePolicies.TransformRule rule : rules) {
                if ("REPLACE_TEXT".equals(rule.getAction())) {
                    if (text == null) {
                        text = tree != null ? objectMapper.writeValueAsString(tree) : new String(body, StandardCharsets.UTF_8);
                        tree = null;
                    }
                    text = text.replaceAll(rule.getPattern(), rule.getReplacement() == null ? "" : rule.getReplacement());
                    continue;
                }
                if (!json) {
                    continue;   // field rules need JSON
                }
                if (tree == null) {
                    tree = objectMapper.readTree(text != null ? text.getBytes(StandardCharsets.UTF_8) : body);
                    text = null;
                }
                applyFieldRule(tree, rule);
            }
            if (tree != null) {
                return objectMapper.writeValueAsBytes(tree);
            }
            return text != null ? text.getBytes(StandardCharsets.UTF_8) : body;
        } catch (RuntimeException exception) {
            log.warn("Route {}: body transform failed, body passed on unchanged: {}", routeId, exception.getMessage());
            return body;
        }
    }

    private void applyFieldRule(JsonNode tree, RoutePolicies.TransformRule rule) {
        if (tree instanceof ArrayNode array) {
            for (int i = 0; i < array.size(); i++) {
                applyFieldRule(array.get(i), rule);
            }
            return;
        }
        if (!(tree instanceof ObjectNode root)) {
            return;
        }
        String[] path = rule.getField().split("\\.");
        ObjectNode parent = parentOf(root, path, "ADD_FIELD".equals(rule.getAction()));
        if (parent == null) {
            return;   // path does not exist -> nothing to remove / rename
        }
        String name = path[path.length - 1];
        switch (rule.getAction()) {
            case "ADD_FIELD" -> parent.set(name, objectMapper.valueToTree(rule.getValue()));
            case "REMOVE_FIELD" -> parent.remove(name);
            case "RENAME_FIELD" -> {
                JsonNode value = parent.remove(name);
                if (value != null) {
                    parent.set(rule.getNewName(), value);
                }
            }
            default -> { }
        }
    }

    /** Walks "a.b.c" to the object that holds "c". create=true makes missing objects (for ADD_FIELD). */
    private static ObjectNode parentOf(ObjectNode root, String[] path, boolean create) {
        ObjectNode current = root;
        for (int i = 0; i < path.length - 1; i++) {
            JsonNode next = current.get(path[i]);
            if (next instanceof ObjectNode object) {
                current = object;
            } else if (create) {
                current = current.putObject(path[i]);
            } else {
                return null;
            }
        }
        return current;
    }

    private static boolean isJson(HttpHeaders headers, byte[] body) {
        String type = headers.getFirst(HttpHeaders.CONTENT_TYPE);
        if (type != null) {
            return type.toLowerCase(Locale.ROOT).contains("json");
        }
        for (byte b : body) {                      // no Content-Type: guess from the first character
            if (!Character.isWhitespace(b)) {
                return b == '{' || b == '[';
            }
        }
        return false;
    }
}
