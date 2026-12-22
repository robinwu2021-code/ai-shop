package ai.neargo.shop.support;

import java.util.HashSet;
import org.h2.util.json.JSONArray;
import org.h2.util.json.JSONObject;
import org.h2.util.json.JSONStringSource;
import org.h2.util.json.JSONValueTarget;

/** Single-argument MySQL JSON_LENGTH semantics for the generated H2 fixture. */
public final class H2JsonFunctions {
    private H2JsonFunctions() {}

    public static Integer length(String document) {
        if (document == null) return null;
        var value = JSONStringSource.parse(document, new JSONValueTarget());
        if (value instanceof JSONArray array) return array.length();
        if (value instanceof JSONObject object) {
            // MySQL normalizes duplicate object keys before evaluating JSON_LENGTH.
            var keys = new HashSet<String>();
            for (var member : object.getMembers()) keys.add(member.getKey());
            return keys.size();
        }
        return 1;
    }

    /** MySQL 的 JSON_VALUE，只支持取顶层字段（{@code $.name}） */
    public static String value(String json, String path) {
        if (json == null) {
            return null;
        }
        var node = new tools.jackson.databind.ObjectMapper().readTree(json).get(path.substring(2));
        return node == null || node.isNull() ? null : node.asString();
    }

    /** MySQL 的 JSON_SET，只支持把顶层字段写成整数 */
    public static String set(String json, String path, Integer value) {
        if (json == null) {
            return null;
        }
        var root = (tools.jackson.databind.node.ObjectNode) new tools.jackson.databind.ObjectMapper().readTree(json);
        return root.put(path.substring(2), value).toString();
    }
}
