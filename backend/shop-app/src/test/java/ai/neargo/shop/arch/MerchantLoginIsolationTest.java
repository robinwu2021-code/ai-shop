package ai.neargo.shop.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.merchant.entity.MchAccount;
import ai.neargo.shop.merchant.entity.MchEntity;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 商家端与会员帐号分开（TDD-商家端独立登录与员工帐号 AC1）：商家端的登录、凭证、会话、权限不碰会员那一套。
 *
 * <p>名单都是<b>相等</b>断言：多一处会红，少一处也会红（少了就把名单删短，别让它烂在那里）。
 */
@DisplayName("商家端不碰会员帐号")
class MerchantLoginIsolationTest {

    private static final String[] MERCHANT_SIDE = {
        "ai.neargo.shop.merchant..", "ai.neargo.shop.merchantbridge..",
        "ai.neargo.shop.portal.biz..", "ai.neargo.shop.gateway.biz.."};

    private static final List<String> MERCHANT_SOURCES = List.of(
            "../shop-merchant/src/main/java",
            "../shop-gateway/src/main/java/ai/neargo/shop/merchantbridge",
            "../shop-gateway/src/main/java/ai/neargo/shop/portal/biz",
            "../shop-gateway/src/main/java/ai/neargo/shop/gateway/biz");

    /** 放在商户模块里、但服务的是运营端顾客浏览与图片回收，不是商家登录或判权 */
    private static final Map<String, Set<String>> MEMBER_TABLE_READERS = Map.of(
            "OpsCustomerDirectoryPortImpl.java", Set.of("usr_person"),
            "PlatformMediaRefs.java", Set.of("usr_account"));

    /** 只用来给迁移前的旧记录配上姓名：门店记录与员工操作日志里存的是旧会员号 */
    private static final Set<String> FROZEN_MEMBER_NO_READERS = Set.of(
            "ai.neargo.shop.merchant.port.MerchantPortImpl",
            "ai.neargo.shop.merchant.service.impl.MerchantStaffServiceImpl");

    private static JavaClasses classes;

    @BeforeAll
    static void load() {
        classes = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("ai.neargo.shop");
    }

    @Test
    @DisplayName("不依赖会员登录服务、会员实体与会员建号接口")
    void merchantSideDoesNotDependOnMemberLogin() {
        noClasses().that().resideInAnyPackage(MERCHANT_SIDE)
                .should().dependOnClassesThat().resideInAnyPackage(
                        "ai.neargo.shop.user.entity..", "ai.neargo.shop.user.mapper..")
                .orShould().dependOnClassesThat().haveNameMatching(
                        "ai\\.neargo\\.shop\\.user\\.service\\.(AuthService|AccountCredentialService|UserService|MpSessionService)(\\$.*)?")
                .orShould().dependOnClassesThat().haveNameMatching(
                        "ai\\.neargo\\.shop\\.spi\\.user\\.(UserProvisionPort|UserIdentityPort)(\\$.*)?")
                .check(classes);
    }

    @Test
    @DisplayName("SQL 里不出现会员表")
    void merchantSideSqlDoesNotNameMemberTables() throws IOException {
        Pattern table = Pattern.compile("\\busr_[a-z_]+");
        Map<String, Set<String>> found = new TreeMap<>();
        int scanned = 0;
        for (String root : MERCHANT_SOURCES) {
            List<Path> files;
            try (Stream<Path> walk = Files.walk(Path.of(root))) {
                files = walk.filter(p -> p.toString().endsWith(".java")).toList();
            }
            assertThat(files).as("%s 下没有源文件，路径变了要改这里", root).isNotEmpty();
            for (Path file : files) {
                scanned++;
                var tables = table.matcher(withoutComments(Files.readString(file))).results()
                        .map(r -> r.group()).collect(Collectors.toCollection(TreeSet::new));
                if (!tables.isEmpty()) found.put(file.getFileName().toString(), tables);
            }
        }
        assertThat(scanned).isGreaterThan(100);
        assertThat(found).isEqualTo(MEMBER_TABLE_READERS);
    }

    /** {@code mch_account.user_no}、{@code mch_entity.owner_user_no} 冻结后，新建的老板与员工这一列都是空的；拿它认人或当收件人会静默失效 */
    @Test
    @DisplayName("不再用成员行上冻结的会员号认人")
    void frozenMemberNumberIsOnlyReadForOldRecords() {
        var readers = classes.stream()
                .filter(c -> Stream.concat(c.getMethodCallsFromSelf().stream(), c.getMethodReferencesFromSelf().stream())
                        .anyMatch(a -> a.getTargetOwner().isEquivalentTo(MchAccount.class)
                                && a.getTarget().getName().equals("getUserNo")
                                || a.getTargetOwner().isEquivalentTo(MchEntity.class)
                                && a.getTarget().getName().equals("getOwnerUserNo")))
                .map(c -> c.getName()).collect(Collectors.toSet());
        assertThat(readers).isEqualTo(FROZEN_MEMBER_NO_READERS);
    }

    private static String withoutComments(String source) {
        return source.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
    }
}
