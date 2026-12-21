package ai.neargo.shop.beauty.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * 「任务未结」只有一个定义（TDD-美业结账改走零售门店订单 R6，用户原则「一处改动一处改」）：当前绑定版本上没有绑定行，
 * 由 {@link TaskBindingState#unbound} 回答。零售门店订单取消后任务停在一个没有绑定行的新版本上，
 * 再用 {@code binding_revision == 0} 判断就会把它当成已结。这里扫描主代码，出现这种写法就失败。
 */
class TaskBindingStateBoundaryTest {
    private static final List<Path> SOURCES = Stream.of("src/main/java", "../beauty-web/src/main/java",
                    "../beauty-channel/src/main/java", "../beauty-server/src/main/java")
            .map(Path::of).filter(Files::isDirectory).toList();
    /** Java：实体的绑定版本与 0 比较判断未结；SQL：binding_revision = 0 或 &lt;= 0。 */
    static final List<Pattern> UNBOUND_BY_ZERO = List.of(
            Pattern.compile("getBindingRevision\\(\\)\\s*(==|<=)\\s*0(?![.\\dLl])"),
            Pattern.compile("\\b0L?\\s*==\\s*\\w+\\.getBindingRevision\\(\\)"),
            Pattern.compile("\\bbindingRevision\\s*(==|<=)\\s*0(?![.\\dLl])"),
            Pattern.compile("binding_revision\\s*(<=|(?<![<>!])=)\\s*0(?![.\\d])", Pattern.CASE_INSENSITIVE));

    @Test
    void onlyTaskBindingStateDecidesUnbound() throws IOException {
        List<String> violations = new ArrayList<>();
        for (Path root : SOURCES) {
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                    if (file.getFileName().toString().equals("TaskBindingState.java")) continue;
                    String source = Files.readString(file, StandardCharsets.UTF_8);
                    for (Pattern pattern : UNBOUND_BY_ZERO) {
                        var match = pattern.matcher(source);
                        while (match.find()) {
                            int line = source.substring(0, match.start()).split("\n", -1).length;
                            violations.add(file.getFileName() + ":" + line + " " + match.group());
                        }
                    }
                }
            }
        }
        assertThat(violations).as("未结只能经 TaskBindingState.unbound 判断").isEmpty();
    }

    @Test
    void theScanSeesItsTargets() throws IOException {
        // 防止扫描本身失效：路径还在、写法变了也能认出来
        assertThat(SOURCES).contains(Path.of("src/main/java"));
        for (String sample : List.of("task.getBindingRevision() == 0", "row.getBindingRevision()<=0",
                "AND t.binding_revision=0", "OR t.binding_revision <= 0", "0 == task.getBindingRevision()"))
            assertThat(UNBOUND_BY_ZERO.stream().anyMatch(p -> p.matcher(sample).find())).as(sample).isTrue();
        for (String allowed : List.of("binding_revision>=0", "#{expectedBindingRevision}>0",
                "row.setBindingRevision(0L)", "binding_revision=#{newBindingRevision}", "binding_revision=10"))
            assertThat(UNBOUND_BY_ZERO.stream().noneMatch(p -> p.matcher(allowed).find())).as(allowed).isTrue();
        String query = Files.readString(Path.of("src/main/java/ai/neargo/shop/beauty/service/impl/WorkOrderQuery.java"),
                StandardCharsets.UTF_8);
        assertThat(query).contains("TaskBindingState.unbound(");
    }
}
