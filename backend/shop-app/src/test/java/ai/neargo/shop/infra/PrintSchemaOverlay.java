package ai.neargo.shop.infra;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.json.JsonMapper;

/**
 * 打印表以设计 DDL 为准，不是迁移重放的旧结构：对账前把「迁移视图」里的这几张表换成设计的列，去掉已退役的旧表。
 *
 * <p>表清单与生成器共用 {@code backend/scripts/print-test-schema.json}；列直接从设计 DDL 读，
 * 所以测试库里的打印表仍然逐列受检，不是被跳过。
 */
public record PrintSchemaOverlay(Map<String, Set<String>> design, Set<String> retired) {

    public static PrintSchemaOverlay load(Path repository) throws IOException {
        var config = JsonMapper.shared().readTree(
                Files.readString(repository.resolve("backend/scripts/print-test-schema.json")));
        Path ddlDir = repository.resolve(config.path("ddlDir").asString());
        Map<String, Set<String>> design = new LinkedHashMap<>();
        for (var entry : config.path("design").properties()) {
            String table = entry.getKey();
            Matcher block = Pattern.compile("CREATE TABLE `" + table + "` \\(.*?\\n\\) ENGINE[^;]*;", Pattern.DOTALL)
                    .matcher(Files.readString(ddlDir.resolve(entry.getValue().path("ddl").asString())));
            if (!block.find()) throw new IllegalStateException("设计 DDL 里没有 " + table);
            design.put(table, SchemaDdl.createColumns(block.group().replace("`", "")).get(table));
        }
        Set<String> retired = new LinkedHashSet<>();
        config.path("retired").forEach(name -> retired.add(name.asString()));
        return new PrintSchemaOverlay(design, retired);
    }

    void applyTo(Map<String, Set<String>> tables) {
        tables.keySet().removeAll(retired);
        tables.putAll(design);
    }

    public void applyTables(Set<String> tables) {
        tables.removeAll(retired);
        tables.addAll(design.keySet());
    }
}
