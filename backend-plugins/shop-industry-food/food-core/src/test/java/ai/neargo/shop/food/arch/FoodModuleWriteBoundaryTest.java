package ai.neargo.shop.food.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 餐饮点餐主链（TDD-餐饮点餐主链 §2 M0）：一个类只写（或加行锁）一个模块的表。
 *
 * <p>用户 2026-12-21 定：除了资金，模块之间用状态加补偿，不用跨模块事务。落到代码上就是
 * 「预点单服务不直接写占台表」「别的服务里没有购物车的 Mapper」这类完成标志。
 * 这里按类统计它写或锁了哪几个模块的表：现有的越界记在基线里，只准变少；
 * 每做完一个模块，把基线里对应的行删掉。
 *
 * <p>扫描面：餐饮各模块主代码里对 Mapper 的直接调用（通用写方法、带 SQL 注解的方法、
 * 用 JDBC 写 SQL 的 Mapper 类）。经别的服务转一手的写不算越界 —— 那正是要的写法。
 * 读不算；只统计下面 {@link #MODULE_OF_TABLE} 列出的主链表。
 */
class FoodModuleWriteBoundaryTest {
    private static final Path BASELINE = Path.of("src/test/resources/arch/module-write-boundary.txt");
    private static final Map<String, String> MODULE_OF_TABLE = modules();
    private static final Set<String> GENERIC_WRITES = Set.of("insert", "insertOrUpdate", "updateById", "update",
            "delete", "deleteById", "deleteByIds", "deleteBatchIds", "deleteByMap");
    private static final Set<String> NOT_A_METHOD =
            Set.of("if", "for", "while", "switch", "catch", "synchronized", "try", "return", "new");

    private static final Pattern ENTITY = Pattern.compile("@TableName\\(\\s*(?:value\\s*=\\s*)?\"(\\w+)\"[^)]*\\)"
            + "(?:\\s*@\\w+(?:\\([^)]*\\))?)*\\s*(?:public\\s+)?(?:static\\s+)?(?:final\\s+)?class\\s+(\\w+)");
    private static final Pattern MAPPER_TYPE = Pattern.compile("\\b(?:interface|class)\\s+(\\w*Mapper)\\b([^{;]*)\\{");
    private static final Pattern MAPPER_ENTITY = Pattern.compile("Mapper\\s*<\\s*(?:\\w+\\.)*(\\w+)\\s*>");
    private static final Pattern SQL_ANNOTATION = Pattern.compile("@(?:Select|Update|Insert|Delete)\\s*\\(");
    private static final Pattern CALL_HEAD = Pattern.compile("(@?)(\\w+)\\s*\\(");
    private static final Pattern BODY_METHOD =
            Pattern.compile("\\b(\\w+)\\s*\\([^(){};]*\\)\\s*(?:throws\\s+[\\w.,\\s]+)?\\{");
    private static final Pattern STRING_LITERAL = Pattern.compile("\"((?:[^\"\\\\\\n]|\\\\.)*)\"");
    private static final Pattern WRITTEN = Pattern.compile(
            "(?i)\\b(?:INSERT\\s+(?:IGNORE\\s+)?INTO|REPLACE\\s+INTO|UPDATE|DELETE\\s+FROM)\\s+`?((?:fnb|ind)_\\w+)");
    private static final Pattern READ = Pattern.compile("(?i)\\b(?:FROM|JOIN)\\s+`?((?:fnb|ind)_\\w+)");
    private static final Pattern ROW_LOCK = Pattern.compile("(?i)\\bFOR\\s+UPDATE\\b");
    private static final Pattern DECLARATION = Pattern.compile("\\b(?:\\w+\\.)*(\\w+)\\s+(\\w+)\\s*(?=[;,)=])");
    private static final Pattern MAPPER_CALL = Pattern.compile("\\b(\\w+)\\s*(?:\\.|::)\\s*(\\w+)");

    /** 一个 Mapper：通用写方法落在哪张表，自己写了 SQL 的方法各写或锁了哪些表。 */
    private static final class Access {
        private String entityTable;
        private final Map<String, Set<String>> tablesOfMethod = new HashMap<>();
    }

    @Test
    void aClassWritesOrLocksTablesOfOneModule() throws IOException {
        Map<Path, String> sources = new LinkedHashMap<>();
        for (Path file : FoodSources.mainJavaFiles()) {
            sources.put(file, Files.readString(file));
        }
        Map<String, Access> mappers = mappers(sources);
        var actual = new TreeSet<String>();
        tablesOfClass(sources, mappers).forEach((type, tables) -> {
            var touched = new TreeSet<String>();
            tables.forEach(table -> {
                String module = MODULE_OF_TABLE.get(table);
                if (module != null) {
                    touched.add(module);
                }
            });
            if (touched.size() > 1) {
                touched.forEach(module -> actual.add(type + " " + module));
            }
        });
        if (Boolean.getBoolean("food.guard.update")) {
            Files.write(BASELINE, baselineText(actual));
        }
        var baseline = new TreeSet<String>();
        try (Stream<String> lines = Files.lines(BASELINE)) {
            lines.map(String::trim).filter(line -> !line.isEmpty() && !line.startsWith("#")).forEach(baseline::add);
        }
        assertThat(actual.stream().filter(line -> !baseline.contains(line)).toList())
                .as("新增的跨模块写：改成调那个模块的服务，或发事件")
                .isEmpty();
        assertThat(baseline.stream().filter(line -> !actual.contains(line)).toList())
                .as("基线里已经不成立的行：从 %s 删掉", BASELINE)
                .isEmpty();
    }

    private static Map<String, Access> mappers(Map<Path, String> sources) {
        Map<String, String> tableOfEntity = new HashMap<>();
        sources.values().forEach(text -> {
            Matcher entity = ENTITY.matcher(text);
            while (entity.find()) {
                tableOfEntity.put(entity.group(2), entity.group(1));
            }
        });
        Map<String, Access> mappers = new HashMap<>();
        sources.values().forEach(text -> {
            Matcher type = MAPPER_TYPE.matcher(text);
            while (type.find()) {
                Access access = mappers.computeIfAbsent(type.group(1), name -> new Access());
                Matcher entity = MAPPER_ENTITY.matcher(type.group(2));
                if (entity.find() && tableOfEntity.containsKey(entity.group(1))) {
                    access.entityTable = tableOfEntity.get(entity.group(1));
                }
                int open = type.end() - 1;
                String body = text.substring(open, closing(text, open, '{', '}') + 1);
                annotatedMethods(body, access);
                bodyMethods(body, access);
            }
        });
        return mappers;
    }

    /** 接口上的 {@code @Select/@Update/@Insert/@Delete}：SQL 在注解里，方法名在注解后面。 */
    private static void annotatedMethods(String body, Access access) {
        Matcher annotation = SQL_ANNOTATION.matcher(body);
        while (annotation.find()) {
            int close = closing(body, annotation.end() - 1, '(', ')');
            Set<String> tables = touched(literals(body.substring(annotation.end(), close)));
            Matcher head = CALL_HEAD.matcher(body);
            int from = close;
            while (head.find(from)) {
                if (head.group(1).isEmpty()) {
                    access.tablesOfMethod.computeIfAbsent(head.group(2), name -> new TreeSet<>()).addAll(tables);
                    break;
                }
                from = closing(body, head.end() - 1, '(', ')');
            }
        }
    }

    /** 用 JDBC 写 SQL 的 Mapper 类：SQL 在方法体里。 */
    private static void bodyMethods(String body, Access access) {
        Matcher method = BODY_METHOD.matcher(body);
        while (method.find()) {
            if (NOT_A_METHOD.contains(method.group(1))) {
                continue;
            }
            int open = method.end() - 1;
            Set<String> tables = touched(literals(body.substring(open, closing(body, open, '{', '}') + 1)));
            if (!tables.isEmpty()) {
                access.tablesOfMethod.computeIfAbsent(method.group(1), name -> new TreeSet<>()).addAll(tables);
            }
        }
    }

    private static Map<String, Set<String>> tablesOfClass(Map<Path, String> sources, Map<String, Access> mappers) {
        Map<String, Set<String>> tables = new TreeMap<>();
        mappers.forEach((name, access) -> access.tablesOfMethod.values()
                .forEach(written -> tables.computeIfAbsent(name, type -> new TreeSet<>()).addAll(written)));
        sources.forEach((file, text) -> {
            Map<String, Access> variables = new HashMap<>();
            Matcher declaration = DECLARATION.matcher(text);
            while (declaration.find()) {
                Access access = mappers.get(declaration.group(1));
                if (access != null) {
                    variables.put(declaration.group(2), access);
                }
            }
            if (variables.isEmpty()) {
                return;
            }
            String type = file.getFileName().toString().replace(".java", "");
            Matcher call = MAPPER_CALL.matcher(text);
            while (call.find()) {
                Access access = variables.get(call.group(1));
                if (access == null) {
                    continue;
                }
                Set<String> written = new TreeSet<>(access.tablesOfMethod.getOrDefault(call.group(2), Set.of()));
                boolean generic = !access.tablesOfMethod.containsKey(call.group(2));
                if (generic && access.entityTable != null && (GENERIC_WRITES.contains(call.group(2))
                        || ROW_LOCK.matcher(statement(text, call.end())).find())) {
                    written.add(access.entityTable);
                }
                if (!written.isEmpty()) {
                    tables.computeIfAbsent(type, name -> new TreeSet<>()).addAll(written);
                }
            }
        });
        return tables;
    }

    /** 写的表；带行锁的查询，它读的表也算（锁别的模块的行，和写一样把两个模块绑进一个事务）。 */
    private static Set<String> touched(String sql) {
        var tables = new TreeSet<String>();
        Matcher written = WRITTEN.matcher(sql);
        while (written.find()) {
            tables.add(written.group(1).toLowerCase());
        }
        if (ROW_LOCK.matcher(sql).find()) {
            Matcher read = READ.matcher(sql);
            while (read.find()) {
                tables.add(read.group(1).toLowerCase());
            }
        }
        return tables;
    }

    private static String literals(String code) {
        var sql = new StringBuilder();
        Matcher literal = STRING_LITERAL.matcher(code);
        while (literal.find()) {
            sql.append(literal.group(1)).append(' ');
        }
        return sql.toString();
    }

    private static String statement(String text, int from) {
        int end = text.indexOf(';', from);
        return text.substring(from, end < 0 ? text.length() : end);
    }

    /** 配对的右括号；字符串里的括号不算（SQL 里有 {@code #{x}} 与函数调用）。 */
    private static int closing(String text, int open, char left, char right) {
        int depth = 0;
        boolean quoted = false;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    quoted = false;
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == '\'' && i + 2 < text.length() && text.charAt(i + 2) == '\'') {
                i += 2;
            } else if (c == left) {
                depth++;
            } else if (c == right && --depth == 0) {
                return i;
            }
        }
        return text.length() - 1;
    }

    private static List<String> baselineText(Set<String> offenders) {
        var lines = new ArrayList<String>();
        lines.add("# 餐饮点餐主链：现在一个类写（或锁）了不止一个模块的表。只准变少。");
        lines.add("# 每行「类名 模块」；一个类至少两行。做完一个模块，删掉对应的行；"
                + "FoodModuleWriteBoundaryTest 会指出哪些行已经不成立。");
        lines.add("# 模块：TABLE 桌台 · CHECK 预点单 · ENTRY 入桌 · CART 购物车 · ORDER 下单 · KITCHEN 出品"
                + " · RETURN 改单 · CHECKOUT 结帐 · QUOTA 限量");
        lines.addAll(offenders);
        return lines;
    }

    private static Map<String, String> modules() {
        Map<String, String> modules = new HashMap<>();
        module(modules, "TABLE", "fnb_table", "fnb_table_area", "fnb_table_occupancy", "fnb_table_operation");
        module(modules, "CHECK", "fnb_check", "fnb_seat", "fnb_check_freeze", "fnb_check_batch_membership",
                "fnb_check_line_membership");
        module(modules, "ENTRY", "fnb_guest_session", "fnb_table_token", "fnb_dining_device",
                "fnb_identity_authorization", "fnb_identity_operation");
        module(modules, "CART", "fnb_check_cart", "fnb_check_cart_item", "fnb_cart_delivery");
        module(modules, "ORDER", "fnb_order_batch", "fnb_order_line", "fnb_order_modifier", "fnb_order_component",
                "fnb_core_order_binding", "fnb_core_line_allocation", "fnb_channel_order_source",
                "fnb_channel_import_guard", "fnb_channel_party");
        module(modules, "KITCHEN", "fnb_kitchen_task", "fnb_kitchen_ticket", "fnb_kitchen_event", "fnb_course",
                "fnb_station", "fnb_station_runtime");
        module(modules, "RETURN", "fnb_return", "fnb_return_item", "fnb_return_amendment");
        module(modules, "CHECKOUT", "fnb_settlement", "fnb_settlement_item", "fnb_charge_intent");
        module(modules, "QUOTA", "fnb_sales_restriction", "fnb_sales_quota_claim");
        return modules;
    }

    private static void module(Map<String, String> modules, String module, String... tables) {
        for (String table : tables) {
            modules.put(table, module);
        }
    }
}
