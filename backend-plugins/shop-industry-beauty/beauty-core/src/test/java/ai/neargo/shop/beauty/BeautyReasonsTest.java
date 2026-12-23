package ai.neargo.shop.beauty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** 新增明细码没补词条就红（TDD-美业旧柜台单收尾与明细码词条 AC7、AC9）。 */
class BeautyReasonsTest {
    private static final Path PLUGIN = Path.of(System.getProperty("user.dir")).toAbsolutePath().getParent();
    private static final Path REPO = PLUGIN.getParent().getParent();
    /** 词条文件里的一条：行首的大写码加冒号。 */
    private static final Pattern ENTRY = Pattern.compile("^ {2}([A-Z][A-Z0-9_]+):", Pattern.MULTILINE);
    /** 绕开 {@link BeautyReasons} 带明细抛冲突，端上收不到原因。 */
    private static final Pattern BYPASS = Pattern.compile("BizException\\.of\\(\\s*ErrorCode\\.CONFLICT\\s*,");
    /** 直接写字面量的明细码：没有登记，词条也就没人补。 */
    private static final Pattern LITERAL = Pattern.compile("(?:new Rejected|BeautyReasons\\.conflict|setFailureCode"
            + "|walkInFailure|blockers\\.add)\\([^;\"]*\"[A-Z_]+\"");

    @Test
    void theReasonReachesTheClientInTheEnvelopeData() {
        assertThatThrownBy(() -> { throw BeautyReasons.conflict(BeautyReasons.GOODS_UNPAID); })
                .isInstanceOfSatisfying(BizDetailedException.class, failure -> {
                    assertThat(failure.errorCode()).isEqualTo(ErrorCode.CONFLICT);
                    assertThat(failure.details()).isEqualTo(Map.of("reason", "GOODS_UNPAID"));
                });
        assertThat(BeautyReasons.conflict(null)).isExactlyInstanceOf(BizException.class);
    }

    @Test
    void opsWebHasCopyForEveryReason() throws IOException {
        assertThat(entries("ops-web/lib/beauty-reason.ts")).as("在 ops-web/lib/beauty-reason.ts 补上缺的词条")
                .containsExactlyInAnyOrderElementsOf(BeautyReasons.all());
    }

    @Test
    void checkoutH5HasCopyForEveryReasonCustomersCanSee() throws IOException {
        assertThat(entries("checkout-h5/src/beauty-reason.ts")).as("在 checkout-h5/src/beauty-reason.ts 补上缺的词条")
                .containsExactlyInAnyOrderElementsOf(BeautyReasons.CUSTOMER);
        assertThat(BeautyReasons.all()).containsAll(BeautyReasons.CUSTOMER);
    }

    @Test
    void theListPocketCopiesIsUpToDate() throws IOException {
        assertThat(Files.readAllLines(PLUGIN.resolve("beauty-reasons.txt")))
                .as("改 beauty-reasons.txt，并拷到 Pocket 的 android/feature/beauty/src/test/resources/，在那边补繁体词条")
                .isEqualTo(BeautyReasons.all());
    }

    @Test
    void everyReasonIsRegisteredAndThrownThroughOnePlace() throws IOException {
        List<String> found = new ArrayList<>();
        for (String module : List.of("beauty-api", "beauty-core", "beauty-web", "beauty-server")) {
            try (var files = Files.walk(PLUGIN.resolve(module).resolve("src/main/java"))) {
                for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                    String text = Files.readString(file);
                    if (BYPASS.matcher(text).find() || LITERAL.matcher(text).find()) found.add(file.getFileName().toString());
                }
            }
        }
        assertThat(found).as("明细码先登记到 BeautyReasons，再用 BeautyReasons.conflict 抛出").isEmpty();
        assertThat(LITERAL.matcher("throw new Rejected(\"NEW_CODE\");").find()).isTrue();
        assertThat(BYPASS.matcher("throw BizException.of(ErrorCode.CONFLICT, \"NEW_CODE\");").find()).isTrue();
    }

    private static List<String> entries(String file) throws IOException {
        return ENTRY.matcher(Files.readString(REPO.resolve(file))).results().map(match -> match.group(1)).toList();
    }
}
