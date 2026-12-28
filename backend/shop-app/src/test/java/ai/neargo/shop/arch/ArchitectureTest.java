package ai.neargo.shop.arch;

import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaParameterizedType;
import com.tngtech.archunit.core.domain.JavaType;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import tools.jackson.databind.json.JsonMapper;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.io.TempDir;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 模块边界与分层规则（TDD-backend §4.2 / §3.1）。**违反即构建失败**。
 *
 * <p>这些规则不是风格偏好：powerbank 的经验是，模块边界一旦靠自觉维护，
 * 三个月后就会出现「拆不动的单体」——每个域都直接 import 了别的域的实体。
 *
 * <p><b>2026-08 模块合并之后，这些规则判的是「包」不是「Maven 模块」</b>：
 * 13 个模块并成了 6 个（{@code shop-base/core/merchant/settle/channel/app}），
 * 但包名一个没动 —— 于是「域之间不得互相依赖」照样成立，一条规则都不用改。
 * 这也正是当初按包写规则、而不是按模块写的原因。
 */
class ArchitectureTest {

    /**
     * 业务域清单 —— 这份名单是下面多条规则的**共同依据**，必须只有一份。
     *
     * <p>此前它被抄写了三遍（域间依赖、common 反向依赖、Service 接口化各一份），
     * 三份已经开始漂：加一个域要记得改三处，漏掉哪处，哪条规则就对新域失效，
     * 而且**不会有任何报错**——规则只是悄悄地少管一个域。
     *
     * <p>{@code merchant} 与 {@code community} 现在还嵌在 {@code shop.user} 下（见
     * 模块优化实施步骤 S3/S4），此刻匹配不到任何类。**提前登记是有意的**：
     * 等它们迁出来的那一刻，边界规则立即生效，不需要谁记得回来补名单。
     */
    private static final String[] DOMAINS = {
            "user", "merchant", "community", "product", "trade",
            "fulfillment", "marketing",
            // pay：支付域（原 settle）。2026-08-31 C2b 改名 ——
            // 它将来是独立服务，包名先行一步，模块目录也搬到了 backend/pay/
            "pay", "message", "platform",
            // member：会员（人 × 主体的关系，mbr_*）。**方向是单向的** ——
            // 营销问会员「他是不是熟客」，会员不问营销；登记进来这条方向才有东西守着
            "member",
            // promotion：券与活动的新模型（pmt_*）。与老 marketing 包是**替换关系**，
            // P9 之前两套表并存 —— 正因为并存，这个包更要被域间规则管着：
            // 它一旦直接 import 老包的实体，「切回旧实现」那条回退路就不再干净
            "promotion",
            // content：内容与素材（帖子/问答/榜单/素材库）。有自己的表（cnt_*），
            // 所以是业务域而不是基础设施 —— 登记进来它才受域间依赖规则约束
            "content",
            // risk：风控（风险事件/黑名单/拦截规则，V120）。同样有自己的表（risk_*），
            // 是业务域。**这条是被本测试自己抓出来的** —— 风控域落地时建了新顶层包
            // 却没登记，于是它有半天时间不受域间依赖规则约束：那期间任何一处
            // 跨域直连（比如直接读 ord_sub_order 而不走 Port）都不会被拦下来
            "risk",
            // inventory：进销存（inv_*，**独立库、独立数据源**）。登记进来的分量比别的域更重 ——
            // 它的表不在 ai_shop 里，一旦哪个域直接 import 了它的实体或 Mapper，
            // 那不只是耦合，是**跨库直连**：编译得过、启动得起来，跑到那一行才炸。
            // 唯一合法的入口是 shop-base 里的 Port。
            "inventory",
            // logistics：物流（lgs_*，ADR-032）。**现在内嵌、将来可拆** —— 登记进来，
            // 订单域直接 import 运单实体这类越界当场就红，而不是等拆分那天编译不过才发现
            "logistics",
            // printing owns prn_* configuration and delivery facts; guard it as a business domain.
            "printing",
            // food is an independently packaged industry domain, not shared infrastructure.
            "food",
            "beauty",
            // invoice：发票（ivc_*，ADR-063）。与 logistics 同形态 —— 现在内嵌、将来可拆；
            // 行业经 spi.invoice 供数，这里登记后它直接 import 订单实体就当场红
            "invoice",
            // approval：审批适配器（approval_link，V690；TDD-OpsKit审批对接）。代码在 shop-opskit 模块、只在 profile opskit 构建，
            // 不启用时匹配不到类；登记进来是为了启用的那一刻边界规则立即生效
            "approval",
            // storedvalue：会员储值，与 trade 只经 spi 的两个端口互调
            "storedvalue"};

    /** {@link #DOMAINS} 的 ArchUnit 包表达式形式（{@code ai.neargo.shop.x..}）。 */
    private static String[] domainPackages() {
        return java.util.Arrays.stream(DOMAINS).map(d -> "ai.neargo.shop." + d + "..").toArray(String[]::new);
    }

    /**
     * 共用层 —— 不是业务域，但<b>也不是谁都能随便引的地方</b>（零售评审 §4.7、C12）。
     *
     * <p>它们只登记在 {@code topLevelPackagesMustBeRegistered} 的基础设施名单里，于是不受任何依赖规则约束：
     * <ul>
     *   <li>{@code store}：门店交易库按设计 DDL 生成的实体与 Mapper（shop-store-mybatis）。交易表、商品表都在里面，
     *       任何包 import 一下就能直接读写别的域的表，而「域之间不得互相依赖」看不到 —— 被引用的类不在任何域里。
     *       由 {@link #storeTablesAreUsedOnlyByTheirOwningDomain()} 管。</li>
     *   <li>{@code numbering}：单号与号段。各域取号用它；它自己反过来认识业务域，就不再是共用的了。</li>
     * </ul>
     * 两者都由 {@link #sharedLayersMustNotDependOnBusiness()} 管着不许向上依赖。
     */
    private static final String[] SHARED_LAYERS = {"store", "numbering"};

    /**
     * 桥接包 —— 被允许同时认识两边的装配层，同样不是业务域（零售评审 C17）。
     *
     * <p>「同时认识两边」指的是两边的<b>端口与服务</b>，不是两边的表。此前没有规则管这一点：
     * 桥接直接注入业务域的 Mapper、直接拿实体，编译照过。由 {@link #bridgesMustNotReachIntoDomainPersistence()} 管。
     *
     * <p>新开一个桥接包（顶层包名以 {@code bridge} 结尾）必须登记进来，
     * {@code topLevelPackagesMustBeRegistered} 会核对。
     */
    private static final String[] BRIDGES = {
            "paybridge", "invbridge", "invoicebridge", "logisticsbridge", "reportbridge", "merchantbridge",
            "printbridge", "commercebridge"};

    private static final String ROOT_PACKAGE = "ai.neargo.shop.";

    /** {@code ai.neargo.shop.trade.entity.OrdSubOrder} → {@code trade}；不在本工程包下返回空串。 */
    private static String topLevelPackage(JavaClass type) {
        String name = type.getPackageName();
        if (!name.startsWith(ROOT_PACKAGE)) {
            return "";
        }
        return name.substring(ROOT_PACKAGE.length()).split("\\.")[0];
    }

    /** 内部类、匿名类、lambda 都归到它所在的顶层类 —— 基线的键不能因为多写一个匿名类就变。 */
    private static JavaClass outermost(JavaClass type) {
        JavaClass current = type.getBaseComponentType();
        while (current.getEnclosingClass().isPresent()) {
            current = current.getEnclosingClass().get();
        }
        return current;
    }

    /** 基线里写的类名：去掉公共前缀 {@code ai.neargo.shop.}，短一截好读。 */
    private static String shortName(JavaClass type) {
        String name = type.getName();
        return name.startsWith(ROOT_PACKAGE) ? name.substring(ROOT_PACKAGE.length()) : name;
    }

    private static boolean isBusinessDomain(JavaClass type) {
        return List.of(DOMAINS).contains(topLevelPackage(type));
    }

    /** 实体：住在某个 {@code entity} 包里，或带 MyBatis-Plus 的 {@code @TableName}。 */
    private static boolean isEntity(JavaClass type) {
        return (type.getPackageName() + ".").contains(".entity.")
                || type.isAnnotatedWith("com.baomidou.mybatisplus.annotation.TableName");
    }

    private static JavaClasses classes;

    @AfterAll
    static void releaseImportedClasses() {
        // The whole-domain graph is only needed by this class. Do not retain it while later
        // Spring context tests populate the shared Surefire JVM; full-run memory still needs validation.
        classes = null;
    }

    @BeforeAll
    static void importClasses() {
        classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("ai.neargo.shop");
    }

    @Test
    @EnabledIfSystemProperty(named = "beauty.arch.required", matches = "true")
    void embeddedBeautyClassesArePresentWhenRequested() {
        assertThat(classes.stream().map(javaClass -> javaClass.getName()))
                .contains("ai.neargo.shop.beauty.service.impl.WorkOrderServiceImpl");
    }

    @Test
    @DisplayName("★★★ 任何 @Bean 都不得返回 Flyway —— 那会把平台的全部迁移悄悄关掉")
    void noBeanMayExposeFlyway() {
        /*
         * Spring Boot 的 FlywayAutoConfiguration 挂着
         * @ConditionalOnMissingBean(Flyway.class)：容器里只要出现**任何一个**
         * Flyway bean，它就整体退让。于是「打开第二个库」这件事会顺带
         * **关掉平台自己的全部数据库迁移** —— 而且零报错：
         * 库停在打开那一天的版本，之后每次发版都以为迁移跑过了。
         *
         * 2026-08-27 本机 A/B 实测：同一个 jar，关进销存则平台 Flyway 应用 29 个
         * 迁移到 V267；开进销存则平台 Flyway 一次都没跑，库停在 V230。
         *
         * 第二个库要跑自己的迁移，就在 @Bean 里 migrate() 完返回一个**别的类型**
         * 当凭证（InventoryDataSourceConfig.InvMigrated / JobStoreConfig.JobMigrated），
         * 顺序照样靠参数依赖表达。
         */
        JavaClasses everything = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("ai.neargo");
        noMethods().that()
                .areAnnotatedWith("org.springframework.context.annotation.Bean")
                .should().haveRawReturnType("org.flywaydb.core.Flyway")
                .because("暴露 Flyway bean 会让 Spring Boot 的 FlywayAutoConfiguration 整体退让，"
                        + "平台迁移从此一次都不跑，且不会有任何报错")
                .check(everything);
    }

    @Test
    @DisplayName("业务域之间不得互相依赖，跨域只走 spi 包的 Port/Event")
    void svcModulesMustNotDependOnEachOther() {
        /*
         * ── 2026-08-30：从「一红到底」改成棘轮 ───────────────────────────────
         *
         * 原来是逐对 `rule.check()`，**第一对失败就抛**。于是：
         *   · 看不到清单有多长 —— 报出来的永远只有字典序最靠前的那一对；
         *   · 修好一对不会变绿，只会换一个名字继续红（今天修掉 trade→product，
         *     立刻露出 member→user 9 处），修的人得不到任何正反馈；
         *   · 而最贵的一条：**它常年红着，于是新的跨域依赖混进来时没有任何信号**。
         *     `OrderServiceImpl` 直接注入 `product.service.PayModeService` 就是这么进来的。
         *
         * 恒红的闸门是噪声掩体，与没有闸门相比还额外骗人。所以改成：
         * 收齐**所有**域对的违例 → 与冻结清单比 → 只拦新增，并且**陈行也要报**
         * （修好了不删，那处依赖就永远免检 —— 与 known-* 那几个棘轮同一规矩）。
         */
        java.util.List<String> now = new java.util.ArrayList<>();
        for (String from : DOMAINS) {
            for (String to : DOMAINS) {
                if (from.equals(to)) {
                    continue;
                }
                ArchRule rule = noClasses().that().resideInAPackage("ai.neargo.shop." + from + "..")
                        .should().dependOnClassesThat().resideInAPackage("ai.neargo.shop." + to + "..")
                        .allowEmptyShould(true)
                        .because(from + " 域依赖 " + to + " 域会让它们无法独立拆分；改用 spi 包的 Port 或 Event");
                for (String d : rule.evaluate(classes).getFailureReport().getDetails()) {
                    now.add(from + " -> " + to + "  " + stripSourceLocation(d));
                }
            }
        }
        /*
         * 行业插件（food / beauty）与 opskit 只在各自的构建形态里才在类路径上。本次没装进来的域，
         * 它名下的基线行这次无从判断 —— 原样沿用，不当成「已经不存在」去催人删。
         */
        Set<String> loaded = new HashSet<>();
        classes.forEach(c -> loaded.add(topLevelPackage(c)));
        for (String line : ArchBaseline.read(DOMAIN_DEPS_BASELINE)) {
            String[] pair = line.substring(0, line.indexOf("  ")).split(" -> ");
            if (!loaded.contains(pair[0]) || !loaded.contains(pair[1])) {
                now.add(line);
            }
        }
        ArchBaseline.assertOnlyShrinks(now, DOMAIN_DEPS_BASELINE,
                "跨域只走 spi 包的 Port 或 Event —— 直接注入另一个域的 Service 会让两个域长在一起，而且不报错。\n"
                        + "  修法见 spi/product/PayModePort（trade→product 那条就是这么解的）：\n"
                        + "  在 spi 里开一条最小能力，实现放本域的 .port 包里做薄转发。");
    }

    /**
     * 源码里的跨域 import，字节码那条规则看不到的那部分（零售评审 §4.7；任务 T8.13）。
     *
     * <p><b>挡的是什么</b>：{@link #svcModulesMustNotDependOnEachOther()} 扫的是字节码。{@code static final} 的字符串与数字
     * 是编译期常量，javac 会把值直接抄进引用方 —— 类文件里不留任何指向原类的痕迹。于是交易域 import 商品域的常量类、
     * 用它的状态取值，那条规则全绿；而商品域改了这个取值，交易域要重新编译才跟得上，两个域照样长在了一起。
     * 只在注释里用到、或者根本没用到的跨域 import 同理（它们会让按文本做的依赖分析多出一条假依赖）。
     *
     * <p><b>判法</b>：扫业务域的源码，找 import 了另一个业务域的行；字节码里已经能看到这条依赖的不重复记
     * （归上面那条规则与它的基线），剩下的才是这里的违反。行业插件没装进类路径时无从比对，按源码原样算。
     */
    @Test
    @DisplayName("业务域的源码不得 import 另一个域 —— 补字节码看不到的编译期常量（被内联）与只在源码里出现的引用，存量只减不增")
    void crossDomainImportsInvisibleToBytecode() throws IOException {
        List<String> domains = List.of(DOMAINS);
        var importLine = java.util.regex.Pattern.compile(
                "^\\s*import\\s+(?:static\\s+)?ai\\.neargo\\.shop\\.([a-z0-9_]+)\\.([\\w.*]+)\\s*;");
        Path backend = Path.of("..").toAbsolutePath().normalize();
        List<String> now = new ArrayList<>();
        for (Path root : List.of(backend, backend.resolveSibling("backend-plugins"))) {
            List<Path> sources;
            try (var files = Files.walk(root)) {
                sources = files.filter(p -> p.toString().endsWith(".java")
                        && p.toString().contains("/src/main/java/ai/neargo/shop/")).toList();
            }
            for (Path file : sources) {
                String relative = file.toString().substring(file.toString().indexOf("/src/main/java/") + 15);
                String owner = relative.substring(0, relative.length() - 5).replace('/', '.');
                String from = owner.substring(ROOT_PACKAGE.length()).split("\\.")[0];
                if (!domains.contains(from)) {
                    continue;
                }
                Set<String> seenInBytecode = null;
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    var match = importLine.matcher(line);
                    if (!match.find() || !domains.contains(match.group(1)) || match.group(1).equals(from)) {
                        continue;
                    }
                    String imported = ROOT_PACKAGE + match.group(1) + "." + match.group(2);
                    if (seenInBytecode == null) {
                        seenInBytecode = bytecodeDependenciesOf(owner);
                    }
                    // import 的可能是类、内部类、静态成员或 .*：字节码里依赖到的类只要是它的前缀（或同包）就算看得到
                    String wanted = imported.endsWith(".*") ? imported.substring(0, imported.length() - 1) : imported + ".";
                    if (seenInBytecode.stream().noneMatch(seen -> wanted.startsWith(seen + ".") || seen.startsWith(wanted))) {
                        now.add(from + " -> " + match.group(1) + "  " + owner.substring(ROOT_PACKAGE.length())
                                + " import " + imported.substring(ROOT_PACKAGE.length()));
                    }
                }
            }
        }
        ArchBaseline.assertOnlyShrinks(now, DOMAIN_IMPORTS_BASELINE,
                "这个类 import 了另一个业务域，而字节码里看不到这条依赖（多半是用了对方的编译期常量）。"
                        + "跨域要共用的取值放到 spi 包里由所属域提供，不要直接 import 对方的类；没用到的 import 删掉。");
    }

    private static final Path DOMAIN_IMPORTS_BASELINE = Path.of("..", "known-domain-imports.txt");

    /** 这个顶层类（连同它的内部类）在字节码里依赖到的本工程类，内部类名里的 {@code $} 换成 {@code .}。 */
    private static Set<String> bytecodeDependenciesOf(String owner) {
        Set<String> targets = new HashSet<>();
        for (JavaClass type : classes) {
            if (type.getName().equals(owner) || type.getName().startsWith(owner + "$")) {
                for (var dependency : type.getDirectDependenciesFromSelf()) {
                    String name = dependency.getTargetClass().getBaseComponentType().getName();
                    if (name.startsWith(ROOT_PACKAGE)) {
                        targets.add(name.replace('$', '.'));
                    }
                }
            }
        }
        return targets;
    }

    /** 冻结清单：**只许变短**。 */
    private static final java.nio.file.Path DOMAIN_DEPS_BASELINE =
            java.nio.file.Path.of("..", "known-domain-deps.txt");

    /**
     * 去掉 {@code in (Foo.java:123)} 这个尾巴。
     *
     * <p>不去掉的话，清单会被行号钉死：在被引用的文件里插一行注释就会让整条
     * 「已知」失配，于是变成一条新增违例。**棘轮的键必须对无关改动免疫**，
     * 否则它会因为噪声而被人整批重新生成，而重新生成就等于清零。
     */
    private static String stripSourceLocation(String detail) {
        int i = detail.lastIndexOf(" in (");
        return i < 0 ? detail : detail.substring(0, i);
    }

    /**
     * 禁止用全限定名书写注解与跨域类型引用。
     *
     * <p>这条不是风格洁癖，是**三次真实事故**换来的：
     * <ol>
     *   <li>{@code PurchaseHistoryPort} 被依赖扫描误判成「无人调用」——
     *       调用方写的是 {@code ai.neargo.shop.spi.trade.PurchaseHistoryPort xxx} 而不是 import</li>
     *   <li>模块改名时批量替换漏掉 {@code DevSeeder} 里的全限定引用，编译才报错</li>
     *   <li>{@code /mp/merchant/apply} 明明实现了，却因为写成
     *       {@code @org.springframework...PostMapping} 而被契约守卫报成「未实现」，
     *       覆盖率数字因此长期偏低</li>
     * </ol>
     *
     * <p>共同点：**任何按文本扫描代码的工具都会漏掉全限定写法**，而这个项目严重依赖
     * 这类扫描（契约比对、依赖分析、文档生成）。让编译期挡住比每次事后追查便宜。
     */
    @Test
    @DisplayName("注解与跨域类型不得用全限定名书写（会让静态扫描漏判）—— shop-app、shop-gateway 零容忍，shop-core 存量只减不增")
    void noFullyQualifiedReferences() {
        /*
         * 三端出口与桥接已搬到 shop-gateway（ADR-060）：两个模块都要扫，否则搬走的那六百多个文件从此没人看。
         *
         * shop-core 是 2026-12-22 加进来的（零售评审 §4.7）：业务域的代码全在这里，而这条规则此前一行都没扫过它 ——
         * 立闸那天已有 121 个文件、512 行这种写法（交易域 210 行）。存量按文件记在 KNOWN_FQN_BASELINE，
         * 每个文件的条数只许降；基线里没有的文件（包括 shop-app、shop-gateway 的全部文件）一处都不许有。
         */
        Path backend = Path.of("..").toAbsolutePath().normalize();
        List<Path> roots = List.of(Path.of("src/main/java").toAbsolutePath(),
                backend.resolve("shop-gateway/src/main/java"),
                backend.resolve("shop-core/src/main/java"));
        Map<String, Integer> counts = new java.util.TreeMap<>();
        Map<String, List<String>> hits = new java.util.TreeMap<>();
        for (Path src : roots) {
            assertThat(src).as("源码目录不在了 —— 模块改名或搬家了？跟着改，否则这条规则少扫一块").isDirectory();
            List<Path> sources;
            try (var files = Files.walk(src)) {
                sources = files.filter(p -> p.toString().endsWith(".java")).toList();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            for (Path f : sources) {
                String text;
                try {
                    text = Files.readString(f, StandardCharsets.UTF_8);
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
                for (String line : text.split("\n")) {
                    String t = line.trim();
                    if (t.startsWith("import ") || t.startsWith("*") || t.startsWith("//")) {
                        continue;
                    }
                    if (t.contains("@org.springframework") || t.contains("ai.neargo.shop.spi.")) {
                        // 键用相对 backend 的路径而不是文件名：同名文件在两个包里各有一份时不会互相顶替额度
                        String key = backend.relativize(f).toString().replace('\\', '/');
                        counts.merge(key, 1, Integer::sum);
                        hits.computeIfAbsent(key, k -> new ArrayList<>()).add(t);
                    }
                }
            }
        }
        ArchBaseline.assertCountsOnlyShrink(counts, hits, KNOWN_FQN_BASELINE,
                "改成 import。全限定写法会让契约比对与依赖扫描漏判 —— 已因此出过三次问题");
    }

    /** 全限定名写法的存量：{@code 相对 backend 的路径 条数}，只许变小。 */
    private static final Path KNOWN_FQN_BASELINE = Path.of("..", "known-fully-qualified-refs.txt");

    /**
     * 三端出口互不引用（ADR-060；TDD-网关层与统一权限-开发计划 M1 任务 1.8）。
     *
     * <p>三端出口现在住在同一个模块 shop-gateway 里，Maven 不再替我们隔开它们；
     * 一个 B 端入口顺手引用了运营端的类，编译照过，而三端从此在代码上长在一起。
     * 「shop-gateway 不依赖 shop-app」不在这里写规则：那是模块依赖方向，反过来 Maven 会直接报循环依赖。
     */
    @Test
    @DisplayName("三端出口 portal.mp / portal.biz / portal.ops 互不引用")
    void portalEndsMustNotDependOnEachOther() {
        List<String> ends = List.of("mp", "biz", "ops");
        for (String end : ends) {
            String[] others = ends.stream().filter(other -> !other.equals(end))
                    .map(other -> "ai.neargo.shop.portal." + other + "..").toArray(String[]::new);
            noClasses().that().resideInAPackage("ai.neargo.shop.portal." + end + "..")
                    .should().dependOnClassesThat().resideInAnyPackage(others)
                    .because("三端各自独立演进；要共用的东西下沉到业务域或桥接，不在出口之间横向引用")
                    .check(classes);
        }
    }

    /**
     * 桥接包不引用出口（ADR-060）。桥接按分层属于基础业务层，只是为了少一个模块才和出口放在一起；
     * 这条规则守着它随时能整包移出去。
     *
     * <p>唯一的例外是 {@code PaymentCollectionExceptionHandler}：它是两个入口（一个 B 端、一个机器入口）
     * 专用的异常处理，包名在 paybridge 下，人留在 shop-app（只有那里两个入口都看得见）。
     */
    @Test
    @DisplayName("桥接包不引用出口 portal")
    void bridgesMustNotDependOnPortals() {
        noClasses().that().resideInAnyPackage(
                        "ai.neargo.shop.payclient..", "ai.neargo.shop.paybridge..", "ai.neargo.shop.invbridge..",
                        "ai.neargo.shop.commercebridge..", "ai.neargo.shop.reportbridge..",
                        "ai.neargo.shop.merchantbridge..", "ai.neargo.shop.printbridge..",
                        "ai.neargo.shop.logisticsbridge..", "ai.neargo.shop.promotion..", "ai.neargo.shop.points..")
                .and().doNotHaveFullyQualifiedName("ai.neargo.shop.paybridge.PaymentCollectionExceptionHandler")
                .should().dependOnClassesThat().resideInAPackage("ai.neargo.shop.portal..")
                .because("桥接被出口使用，不能反过来；反向引用会让桥接再也拆不出去")
                .check(classes);
    }

    /** 发号引擎只出现在封装类里，换引擎或升大版本时只改那一处（TDD-号码生成换CosId AC8）。 */
    @Test
    @DisplayName("CosId 只被 CosIdSequences 引用")
    void cosIdStaysBehindSequenceNumbers() {
        noClasses().that().doNotHaveFullyQualifiedName("ai.neargo.shop.numbering.store.CosIdSequences")
                .should().dependOnClassesThat().resideInAPackage("me.ahoo.cosid..")
                .because("业务取号走 SequenceNumbers")
                .check(classes);
    }

    /** 旧的单据号登记类只为 NearPay 的编译依赖留着，ai-shop 自己不能再用（TDD-号码生成换CosId §14）。 */
    @Test
    @DisplayName("旧单据号登记类只在 numbering 包里互相引用")
    void legacyDocumentNumbersAreNotUsed() {
        noClasses().that().resideOutsideOfPackages("ai.neargo.shop.numbering", "ai.neargo.shop.numbering.store")
                .should().dependOnClassesThat().haveNameMatching("ai\\.neargo\\.shop\\.numbering\\."
                        + "(store\\.)?(.*Document(Number.*|Owner|Source|Type))")
                .because("ai-shop 的业务号都在 BizNumber 里，经 SequenceNumbers 取")
                .check(classes);
    }

    /**
     * 桥接包不得直接引用业务域的 Mapper 与实体（零售评审 C17、§4.7；任务 T8.13）。
     *
     * <p><b>挡的是什么</b>：桥接是装配层，它「同时认识两边」靠的是两边的端口（spi）与服务。一旦它直接注入
     * 业务域的 Mapper、直接拿实体，那张表就多了一个域外的读写方 —— 域里改一个字段、加一条状态规则，
     * 桥接里那份 SQL 不会跟着变，也没有任何编译错误提醒。交易表已经因此有了三套实体（C12）。
     *
     * <p><b>为什么以前看不到</b>：桥接包不在 {@link #DOMAINS} 里，「域之间不得互相依赖」不管它；
     * 「Controller 不得直接依赖 Mapper」只看出口。立闸那天的存量记在基线里，只许变短（改走查询端口，任务 T8.8）。
     *
     * <p>键是「桥接的顶层类 -> 被引用的 Mapper 或实体」，一对一行：同一个类里多引用几次不加行，
     * 换一个新的 Mapper、或者新的类开始引用，才是新增。桥接包自己的 Mapper 与实体不算。
     */
    @Test
    @DisplayName("★★ 桥接包不得直接引用业务域的 Mapper 与实体（走端口或域的服务）—— 存量只减不增")
    void bridgesMustNotReachIntoDomainPersistence() {
        List<String> bridges = List.of(BRIDGES);
        assertThat(classes.stream().map(ArchitectureTest::topLevelPackage).distinct().toList())
                .as("桥接包一个都没导入进来的话，这条规则对空集恒绿")
                .contains("paybridge", "invbridge");
        List<String> now = new ArrayList<>();
        for (JavaClass origin : classes) {
            if (!bridges.contains(topLevelPackage(origin))) {
                continue;
            }
            for (var dependency : origin.getDirectDependenciesFromSelf()) {
                JavaClass target = dependency.getTargetClass().getBaseComponentType();
                if (isBusinessDomain(target) && (PERSISTENCE_MAPPER.test(target) || isEntity(target))) {
                    now.add(shortName(outermost(origin)) + " -> " + shortName(target));
                }
            }
        }
        ArchBaseline.assertOnlyShrinks(now, BRIDGE_PERSISTENCE_BASELINE,
                "桥接包直接引用了业务域的 Mapper 或实体。改成调那个域在 spi 包里的端口（没有合适的就开一条最小能力，"
                        + "实现放那个域的 .port 包），不要在桥接里再写一份那张表的读写。");
    }

    private static final Path BRIDGE_PERSISTENCE_BASELINE = Path.of("..", "known-bridge-persistence-refs.txt");

    /**
     * 共用持久层 {@code store} 里的表，只有表的所属域可以直接用（零售评审 C12、§4.7；任务 T8.13）。
     *
     * <p><b>挡的是什么</b>：{@code store} 把交易表（{@code Ord*}）和商品表（{@code Prd*}）的实体与 Mapper 放在同一个包里。
     * 商户域想读商品表，import 一下 {@code store.entity.PrdSku} 就行 —— 这与直接 import 商品域的实体是同一件事
     * （跨域直连表），而「域之间不得互相依赖」对它全绿，因为被引用的类不在商品域的包里。
     * 共用持久层就这样成了绕开域间规则的后门；桥接、装配层直接拿它读写也是同一个问题。
     *
     * <p><b>判法</b>：谁引用了 {@code store} 里的实体，或实体对应的 Mapper（按 {@code BaseMapper<实体>} 找回实体），
     * 就看引用方的顶层包是不是那张表的所属域（{@link #STORE_TABLE_OWNERS}）。所属域自己用不受限 ——
     * 各域的新服务直接用这套实体是既定方向；不是所属域的，立闸那天的存量记在基线里，只许变短。
     */
    @Test
    @DisplayName("★★ 共用持久层 store 的表只给所属域直接用（Ord* 归交易、Prd* 归商品）—— 别的包经它读写等于绕开域间规则，存量只减不增")
    void storeTablesAreUsedOnlyByTheirOwningDomain() {
        assertThat(classes.contain("ai.neargo.shop.store.entity.OrdStoreOrder"))
                .as("共用持久层没导入进来的话，这条规则对空集恒绿").isTrue();
        List<String> now = new ArrayList<>();
        for (JavaClass origin : classes) {
            String from = topLevelPackage(origin);
            // StoreMapperScanConfig 是这套 Mapper 的装配点：它只把 Mapper 注册成 bean，不读写任何一张表
            if (from.equals("store") || outermost(origin).getName().equals(STORE_MAPPER_ASSEMBLY)) {
                continue;
            }
            for (var dependency : origin.getDirectDependenciesFromSelf()) {
                JavaClass target = dependency.getTargetClass().getBaseComponentType();
                if (!topLevelPackage(target).equals("store")) {
                    continue;
                }
                JavaClass table = storeTableOf(target);
                if (table != null && !from.equals(storeTableOwner(table))) {
                    now.add(shortName(outermost(origin)) + " -> " + shortName(table));
                }
            }
        }
        ArchBaseline.assertOnlyShrinks(now, STORE_TABLE_REFS_BASELINE,
                "这个类不在那张表的所属域里，却经共用持久层 store 直接用了它的实体或 Mapper。"
                        + "改成调所属域在 spi 包里的端口；若这张表本来就该归引用方，改 STORE_TABLE_OWNERS 并写明依据。");
    }

    private static final Path STORE_TABLE_REFS_BASELINE = Path.of("..", "known-store-table-refs.txt");
    private static final String STORE_MAPPER_ASSEMBLY = "ai.neargo.shop.config.StoreMapperScanConfig";

    /**
     * {@code store} 里各表族的所属域，按实体名的第一段认（= 表名前缀）。
     *
     * <p>只登记归属没有疑问的两族：{@code ord_*} 归交易域、{@code prd_*} 归商品域。
     * 其余表族（{@code Chn*}、{@code Cmt*}、{@code Rfq*}、{@code BizPrintFact}）现在的使用方不止一个或还没有，
     * <b>先不指定所属域</b> —— 于是任何包引用它们都要登记进基线，定了归属再加到这里。
     */
    private static final Map<String, String> STORE_TABLE_OWNERS = Map.of("Ord", "trade", "Prd", "product");

    private static String storeTableOwner(JavaClass table) {
        // 原 ful_batch 的建批、签收及状态推进均由履约域 DispatchServiceImpl 负责。
        // 迁入共用持久层后仅按实体登记这张表，其他 Cmt 表仍逐项检查。
        if (table.getName().equals("ai.neargo.shop.store.entity.CmtArrivalBatch")) {
            return "fulfillment";
        }
        var family = java.util.regex.Pattern.compile("^[A-Z][a-z0-9]*").matcher(table.getSimpleName());
        return family.find() ? STORE_TABLE_OWNERS.get(family.group()) : null;
    }

    /** 实体返回它自己；Mapper 返回 {@code BaseMapper<实体>} 里的实体；装 Mapper 的外壳类（XxxMappers）返回 null。 */
    private static JavaClass storeTableOf(JavaClass target) {
        if (isEntity(target)) {
            return outermost(target);
        }
        for (JavaType parent : target.getInterfaces()) {
            if (parent instanceof JavaParameterizedType generic && parent.toErasure().isAssignableTo(BaseMapper.class)) {
                return generic.getActualTypeArguments().getFirst().toErasure();
            }
        }
        // 不走 BaseMapper 的 Mapper：认不出实体，按它自己算（没有所属域，谁引用都要登记）
        return PERSISTENCE_MAPPER.test(target) ? target : null;
    }

    /**
     * 共用层不得向上依赖（零售评审 §4.7；任务 T8.13）。
     *
     * <p><b>挡的是什么</b>：{@code store}、{@code numbering} 是各域共用的底层。它们一旦反过来 import 业务域、桥接或出口，
     * 就不再能被所有域共用 —— 用它的域会被迫连带依赖另一个域，而这种依赖在域间规则里同样看不到
     * （中间隔着一个不在域清单里的包）。
     */
    @Test
    @DisplayName("共用层 store / numbering 不得反过来依赖业务域、桥接与出口 —— 存量只减不增")
    void sharedLayersMustNotDependOnBusiness() {
        List<String> shared = List.of(SHARED_LAYERS);
        List<String> upward = new ArrayList<>(List.of(DOMAINS));
        upward.addAll(List.of(BRIDGES));
        upward.add("portal");
        assertThat(classes.stream().map(ArchitectureTest::topLevelPackage).distinct().toList())
                .as("共用层没导入进来的话，这条规则对空集恒绿")
                .contains(SHARED_LAYERS);
        List<String> now = new ArrayList<>();
        for (JavaClass origin : classes) {
            if (!shared.contains(topLevelPackage(origin))) {
                continue;
            }
            for (var dependency : origin.getDirectDependenciesFromSelf()) {
                JavaClass target = dependency.getTargetClass().getBaseComponentType();
                if (upward.contains(topLevelPackage(target))) {
                    now.add(shortName(outermost(origin)) + " -> " + shortName(outermost(target)));
                }
            }
        }
        ArchBaseline.assertOnlyShrinks(now, SHARED_LAYER_DEPS_BASELINE,
                "共用层反过来依赖了业务域、桥接或出口。共用层只放各域都能用的东西；"
                        + "要用到某个域的规则，把那段放回那个域，或经 spi 包的端口倒过来调。");
    }

    private static final Path SHARED_LAYER_DEPS_BASELINE = Path.of("..", "known-shared-layer-deps.txt");

    /**
     * 网关公共件不认识任何一端（TDD-网关层与统一权限 §2.20；开发计划 M2 任务 2.7）。
     * 公共件一旦引用了某一端，就会长出对那一端的特判，三端共用一份流程的前提就没了。
     */
    @Test
    @DisplayName("网关公共 gateway.core 不引用 gateway.mp / biz / ops")
    void gatewayCoreMustNotDependOnEnds() {
        noClasses().that().resideInAPackage("ai.neargo.shop.gateway.core..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "ai.neargo.shop.gateway.mp..", "ai.neargo.shop.gateway.biz..", "ai.neargo.shop.gateway.ops..")
                .because("差别写在端子类里，由端子类交给公共件；公共件不反过来认识端")
                .check(classes);
    }

    /**
     * 网关基类里固定流程的方法不许被子类改写，继承不超过「基类 → 子类」一层
     * （TDD-网关层与统一权限 §2.21 的两条约束）。
     */
    @Test
    @DisplayName("网关基类：对外的非抽象方法都是 final；子类不再被继承")
    void gatewayBaseClassesKeepTheFlowFixed() {
        List<String> offenders = new ArrayList<>();
        for (var type : classes) {
            if (!type.getPackageName().startsWith("ai.neargo.shop.gateway")) {
                continue;
            }
            boolean base = type.getSimpleName().startsWith("Abstract")
                    && type.getModifiers().contains(com.tngtech.archunit.core.domain.JavaModifier.ABSTRACT);
            if (base) {
                for (var method : type.getMethods()) {
                    var modifiers = method.getModifiers();
                    if (modifiers.contains(com.tngtech.archunit.core.domain.JavaModifier.PUBLIC)
                            && !modifiers.contains(com.tngtech.archunit.core.domain.JavaModifier.ABSTRACT)
                            && !modifiers.contains(com.tngtech.archunit.core.domain.JavaModifier.STATIC)
                            && !modifiers.contains(com.tngtech.archunit.core.domain.JavaModifier.FINAL)) {
                        offenders.add(type.getSimpleName() + "#" + method.getName() + " 不是 final");
                    }
                }
            }
            var parent = type.getRawSuperclass();
            if (parent.isPresent() && parent.get().getPackageName().startsWith("ai.neargo.shop.gateway")
                    && !parent.get().getSimpleName().startsWith("Abstract")) {
                offenders.add(type.getSimpleName() + " 继承了非基类 " + parent.get().getSimpleName());
            }
        }
        assertThat(offenders)
                .as("流程写在基类、差别写在子类：基类的流程方法要 final，子类之下不再有子类")
                .isEmpty();
    }

    @Test
    @DisplayName("common 不得依赖任何业务域")
    void commonMustNotDependOnDomains() {
        String[] forbidden = java.util.stream.Stream
                .concat(java.util.Arrays.stream(domainPackages()), java.util.stream.Stream.of("ai.neargo.shop.portal.."))
                .toArray(String[]::new);
        noClasses().that().resideInAPackage("ai.neargo.shop.common..")
                .or().resideInAPackage("ai.neargo.shop.auth..")
                .should().dependOnClassesThat().resideInAnyPackage(forbidden)
                .because("common 是横切基础设施；依赖业务域会让每个域被迫依赖 app")
                .check(classes);
    }

    /**
     * Controller 的两个合法落点（S7 垂直切片后）。
     *
     * <p>原规则是「只能住在 shop-app/portal」，理由写的是「Controller 散进业务域会让域
     * 绑死 web 层，拆分时无法只搬领域逻辑」。这条理由恰恰是反的：把某个域的 API 面
     * 留在 app 里，拆微服务时才要**同时**搬两个工程，而且得先从 23 个 Controller 里
     * 认出哪几个属于这个域。域绑 web 层的真正风险是**领域逻辑读 request**，
     * 那由 {@link #domainsMustNotTouchWebRuntime()} 挡着，与 Controller 放哪无关。
     *
     * <p>两个落点各有明确职责：
     * <ul>
     *   <li>{@code ..<域>.api..} —— 只用到<b>本域</b>服务的 API 面。跟着域走，一起搬</li>
     *   <li>{@code shop.portal..} —— <b>跨域组合</b>的 API 面（BFF）。它按定义就属于
     *       装配层：一个接口要同时用商家和商品，这个组合关系不属于其中任何一个域</li>
     * </ul>
     *
     * <p>「shop-app 里 Controller 数量为 0」曾被写进 S7 的验收标准，那条是错的：
     * 23 个里有 5 个真正跨域（{@code MpCatalogController} 触及 4 个域），
     * 把它们塞进任一个域都会立刻违反域间依赖规则。跨域组合必须有地方待，
     * app 层就是那个地方。
     */
    @Test
    @DisplayName("Controller 只能住在域的 api 包或 app 的 portal 包")
    void controllersInDomainApiOrPortal() {
        classes().that().haveSimpleNameEndingWith("Controller")
                .should().resideInAnyPackage("ai.neargo.shop.portal..", "..api..")
                .allowEmptyShould(true)
                .because("单域 API 面跟着域走（拆微服务时一起搬）；跨域组合留在 app 层")
                .check(classes);
    }

    @Test
    @DisplayName("领域 Service 必须是接口，实现类叫 *ServiceImpl")
    void serviceMustBeInterface() {
        // 只约束业务域：common 里的横切服务（RequestIdempotencyPortImpl 等）没有多实现的可能，
        // 强行拆接口只会多一层无意义的间接
        domainServiceRule().check(classes);
    }

    private static ArchRule domainServiceRule() {
        return classes().that().resideInAnyPackage(domainPackages())
                .and(DescribedPredicate.describe("not a typed food remote service adapter",
                        type -> !isFoodRemoteServiceAdapter(type)))
                .and().haveSimpleNameEndingWith("Service").and().areNotInterfaces()
                .should().haveSimpleNameEndingWith("ServiceImpl")
                .allowEmptyShould(true)
                .because("Service 统一 interface + impl（powerbank 早期具体类后来都要回填规整）");
    }

    @Test
    @DisplayName("实现类与接口分包：Service 实现进 .impl，Port 实现进 .port")
    void implsMustLiveInDedicatedPackage() {
        /*
         * 接口与实现分包（2026-08-07 定，见 TDD-backend §3.4）。只靠约定的话，
         * 下一个人在 service 包里顺手建一个 XxxServiceImpl 不会有任何提示，
         * 44 个文件的一致性会从那一次开始烂掉。
         *
         * **两个落点不是不一致，是两种东西**：
         *   .impl —— Service 的实现。接口就在隔壁包，靠子包把两者分开
         *   .port —— Port 的实现。接口在 spi 包里（合并后与 common 同在 shop-base），
         *            分离度本就高于 .impl；这里的包名标的是「这是给别的域用的出口」，
         *            而不是「这是某个本地接口的实现」。
         * 混在一起（Port 实现塞进 service/impl）会让人以为它是本域 Service 的一部分，
         * 而它恰恰要绕过 Service 直连 Mapper —— 10 个 Port 实现里 9 个如此。
         */
        classes().that().haveSimpleNameEndingWith("ServiceImpl")
                .should().resideInAPackage("..impl..")
                .allowEmptyShould(true)
                .because("Service 的接口与实现分包（TDD-backend §3.4）")
                .check(classes);

        /*
         * 按**实现了什么接口**查，不是按类名 —— 上一版只查 `*PortImpl`，
         * 于是 5 个由 Service 兼任实现的 Port（SettleServiceImpl / MerchantServiceImpl /
         * CommunityServiceImpl / UserServiceImpl）**整整齐齐地绕过了这条规则**。
         * 类名是可以随便起的，实现关系不是。
         */
        portImplementationRule().check(classes);
    }

    // food-api owns this industry contract root; arbitrary domain-local spi packages remain illegal.
    private static final String[] PORT_CONTRACT_PACKAGES = {
            "ai.neargo.shop.spi..", "ai.neargo.shop.food.spi.."};

    private static ArchRule portImplementationRule() {
        return classes().that().areAssignableTo(
                        DescribedPredicate.describe("registered SPI Port interface", c ->
                                c.isInterface() && c.getSimpleName().endsWith("Port")
                                        && (inPackageTree(c, "ai.neargo.shop.spi")
                                            || inPackageTree(c, "ai.neargo.shop.food.spi"))))
                .and().areNotInterfaces()
                .should().resideInAPackage("..port..")
                .allowEmptyShould(true)
                .because("Port 实现集中在各域的 .port 包 —— Service 兼任会让本域逻辑的改动"
                        + "不知不觉改掉跨域契约的行为，且两拨受众看到的能力范围不同");
    }

    private static final DescribedPredicate<JavaClass> PERSISTENCE_MAPPER =
            new DescribedPredicate<>("a database mapper, including first-party and MyBatis adapters") {
                @Override
                public boolean test(JavaClass candidate) {
                    return candidate.isAssignableTo(BaseMapper.class)
                            || candidate.isAnnotatedWith("org.apache.ibatis.annotations.Mapper")
                            || (candidate.getPackageName().startsWith("ai.neargo.")
                                    && candidate.getSimpleName().endsWith("Mapper"));
                }
            };

    @Test
    void databaseMapperClassificationKeepsSqlProtectionAndExcludesJsonCodecs() {
        var examples = new ClassFileImporter().importClasses(
                ObjectMapper.class, JsonMapper.class, MchStoreMapper.class, BaseMapper.class);
        assertThat(PERSISTENCE_MAPPER.test(examples.get(ObjectMapper.class))).isFalse();
        assertThat(PERSISTENCE_MAPPER.test(examples.get(JsonMapper.class))).isFalse();
        assertThat(PERSISTENCE_MAPPER.test(examples.get(MchStoreMapper.class))).isTrue();
        assertThat(PERSISTENCE_MAPPER.test(examples.get(BaseMapper.class))).isTrue();
    }

    @Test
    @DisplayName("发票凭据只经 InvoiceProviderAccounts 进出密钥库（TDD-发票凭据回到密钥库 §1.2）")
    void invoiceCredentialsGoThroughOneClass() {
        // 收件信箱另有一处（InvoiceDeliveryServiceImpl，重发沿用原行的密文引用）：它不是凭据，单列白名单
        noClasses().that().resideInAPackage("ai.neargo.shop.invoice..")
                .and().doNotHaveFullyQualifiedName("ai.neargo.shop.invoice.service.impl.InvoiceProviderAccounts")
                .and().doNotHaveFullyQualifiedName("ai.neargo.shop.invoice.service.impl.InvoiceDeliveryServiceImpl")
                .should().dependOnClassesThat().haveFullyQualifiedName("ai.neargo.secret.api.SecretVault")
                .check(classes);
    }

    @Test
    @DisplayName("实时通知：业务只依赖发送接口 realtime-api，不碰接收端 realtime.core（TDD-实时通知模块SSE AC8）")
    void businessSendsThroughRealtimeApiOnly() {
        noClasses().that().resideInAPackage("ai.neargo.shop..")
                .and().resideOutsideOfPackage("ai.neargo.shop.realtime.core..")
                .and().resideOutsideOfPackage("ai.neargo.shop.config..")
                .should().dependOnClassesThat().resideInAPackage("ai.neargo.shop.realtime.core..")
                .check(classes);
    }

    @Test
    @DisplayName("实时通知：模块本身不懂业务，只依赖鉴权、事件中间件与公共件（TDD-实时通知模块SSE §2.1）")
    void realtimeDoesNotDependOnBusiness() {
        noClasses().that().resideInAPackage("ai.neargo.shop.realtime..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "ai.neargo.shop.food..", "ai.neargo.shop.trade..", "ai.neargo.shop.product..",
                        "ai.neargo.shop.printing..", "ai.neargo.shop.print..", "ai.neargo.shop.pay..",
                        "ai.neargo.shop.paybridge..", "ai.neargo.shop.merchant..", "ai.neargo.shop.message..",
                        "ai.neargo.shop.portal..", "ai.neargo.shop.gateway..")
                .check(classes);
    }

    @Test
    @DisplayName("打印机凭据只经 PrintCredentialVault 进出密钥库（打印模块 D4 E6）")
    void printerCredentialsGoThroughOneClass() {
        noClasses().that().resideInAnyPackage("ai.neargo.shop.printing..", "ai.neargo.shop.print..")
                .and().doNotHaveFullyQualifiedName("ai.neargo.shop.printing.center.support.PrintCredentialVault")
                .should().dependOnClassesThat().resideInAPackage("ai.neargo.secret..")
                .check(classes);
    }

    @Test
    @DisplayName("Controller 不得直接依赖 Mapper（必须经 Service）")
    void controllersMustNotTouchMappers() {
        noControllerPersistenceMapperDependencies(
                        JavaClass.Predicates.resideInAPackage("ai.neargo.shop.portal.."))
                .check(classes);
    }

    @Test
    void controllerMapperRuleAllowsJsonCodecButRejectsPersistenceMapper() {
        JavaClasses fixtures =
                new ClassFileImporter()
                        .importClasses(
                                JsonCodecController.class,
                                JsonMapperController.class,
                                PersistenceMapperController.class,
                                ObjectMapper.class,
                                JsonMapper.class,
                                OfflinePaymentMapper.class);
        ArchRule jsonRule =
                noControllerPersistenceMapperDependencies(
                        JavaClass.Predicates.type(JsonCodecController.class));
        ArchRule persistenceRule =
                noControllerPersistenceMapperDependencies(
                        JavaClass.Predicates.type(PersistenceMapperController.class));

        assertThat(jsonRule.evaluate(fixtures).hasViolation()).isFalse();
        assertThat(noControllerPersistenceMapperDependencies(
                JavaClass.Predicates.type(JsonMapperController.class)).evaluate(fixtures).hasViolation()).isFalse();
        var persistenceResult = persistenceRule.evaluate(fixtures);
        assertThat(persistenceResult.hasViolation()).isTrue();
        assertThat(persistenceResult.getFailureReport().getDetails())
                .anySatisfy(
                        detail ->
                                assertThat(detail)
                                        .contains(
                                                PersistenceMapperController.class.getName(),
                                                OfflinePaymentMapper.class.getName()));
    }

    private static ArchRule noControllerPersistenceMapperDependencies(
            DescribedPredicate<JavaClass> controllers) {
        // Keep explicit database classification and the existing name guard; Jackson remains a codec.
        DescribedPredicate<JavaClass> persistenceMappers = PERSISTENCE_MAPPER
                .or(JavaClass.Predicates.simpleNameEndingWith("Mapper"))
                .and(not(JavaClass.Predicates.assignableTo(ObjectMapper.class)));
        return noClasses()
                .that(controllers)
                .should()
                .dependOnClassesThat(persistenceMappers)
                .allowEmptyShould(true)
                .because("Controller 直连 Mapper 等于把业务写进 web 层，数据域与状态机都会被绕过");
    }

    private static final class JsonCodecController {
        private final ObjectMapper json;

        private JsonCodecController(ObjectMapper json) {
            this.json = json;
        }
    }

    private static final class JsonMapperController {
        private final JsonMapper json;

        private JsonMapperController(JsonMapper json) {
            this.json = json;
        }
    }

    private static final class PersistenceMapperController {
        private final OfflinePaymentMapper operations;

        private PersistenceMapperController(OfflinePaymentMapper operations) {
            this.operations = operations;
        }
    }

    // ───────────────────────────────────────────────────────────────────────
    // 以下四条为模块合并前补齐（模块优化实施步骤 S1），**现在是唯一的边界**。
    //
    // 合并之前，域之间不能互相依赖是 **Maven 强制**的：依赖不在 pom 里，编译期就过不去。
    // 2026-08 七个域合并进 shop-core 之后，**那道屏障已经消失** ——
    // 现在 core 内部任意两个域之间 import 一下就能编过，拦住它的只剩这几条规则。
    //
    // 当时坚持「先补规则、再动结构」，就是为了不留下一段边界无人看管的空窗期。
    // ───────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("领域层不得依赖 app 层（portal / config）")
    void domainsMustNotDependOnAppLayer() {
        noClasses().that().resideInAnyPackage(domainPackages())
                .should().dependOnClassesThat().resideInAnyPackage(
                        "ai.neargo.shop.portal..", "ai.neargo.shop.config..")
                .allowEmptyShould(true)
                .because("依赖方向必须单向朝下：app 装配领域，领域不认识 app。"
                        + "反向依赖会让领域代码搬不走——微服务拆分时它会把整个启动模块一起拖过去")
                .check(classes);
    }

    @Test
    @DisplayName("领域层不得出现 Web 运行时类型（HttpServletRequest 等）")
    void domainsMustNotTouchWebRuntime() {
        domainWebRuntimeRule().check(classes);
    }

    private static ArchRule domainWebRuntimeRule() {
        return noClasses().that().resideInAnyPackage(domainPackages())
                .and(DescribedPredicate.describe("domain logic, excluding food presentation/transport/assembly,"
                                + " beauty presentation/assembly and the pay portal",
                        type -> !isFoodWebAdapter(type) && !isBeautyWebAdapter(type) && !isPayPortal(type)))
                .should().dependOnClassesThat().resideInAnyPackage(
                        "jakarta.servlet..", "org.springframework.web.context..",
                        "org.springframework.web.servlet..")
                .allowEmptyShould(true)
                .because("领域 service/policy/entity 不得依赖 Web；独立 food-web 的 presentation、typed transport 与装配，"
                        + "以及 beauty-web 的 presentation 与装配不属于领域逻辑；"
                        + "支付接入层 pay-portal（pay.api..）是支付的 controller 与鉴权过滤器，同理（ADR-044）");
    }

    /** 支付接入层（pay-portal 模块，ADR-044 §2-2）：只豁免 {@code ai.neargo.shop.pay.api} 这一棵子树 */
    private static boolean isPayPortal(JavaClass type) {
        return inPackageTree(type, "ai.neargo.shop.pay.api");
    }

    private static boolean isFoodRemoteServiceAdapter(JavaClass type) {
        if (!inPackageTree(type, "ai.neargo.shop.food.foodclient")
                || !type.getSimpleName().startsWith("Remote") || !type.getSimpleName().endsWith("Service")) {
            return false;
        }
        String contract = "ai.neargo.shop.food.service." + type.getSimpleName().substring("Remote".length());
        return type.getAllRawInterfaces().stream().anyMatch(candidate -> candidate.getName().equals(contract))
                && type.getDirectDependenciesFromSelf().stream().anyMatch(dependency ->
                        inPackageTree(dependency.getTargetClass(), "ai.neargo.shop.food.spi")
                                && dependency.getTargetClass().getSimpleName().endsWith("InternalApi"));
    }

    private static boolean isFoodWebAdapter(JavaClass type) {
        return inPackageTree(type, "ai.neargo.shop.food.api") || isFoodRemoteServiceAdapter(type)
                || isAutoConfigurationIn(type, "ai.neargo.shop.food.config");
    }

    /** beauty-web 模块：接口层 {@code beauty.api} 与它的自动装配；beauty-core 的 service、policy、config 照样拦 */
    private static boolean isBeautyWebAdapter(JavaClass type) {
        return inPackageTree(type, "ai.neargo.shop.beauty.api")
                || isAutoConfigurationIn(type, "ai.neargo.shop.beauty.config");
    }

    private static boolean isAutoConfigurationIn(JavaClass type, String root) {
        if (!inPackageTree(type, root)) {
            return false;
        }
        // Anonymous WebMvcConfigurer implementations inherit the enclosing assembly's role.
        for (JavaClass enclosing = type; enclosing != null;
                enclosing = enclosing.getEnclosingClass().orElse(null)) {
            if (enclosing.isAnnotatedWith("org.springframework.boot.autoconfigure.AutoConfiguration")) {
                return true;
            }
        }
        return false;
    }

    private static boolean inPackageTree(JavaClass type, String root) {
        return type.getPackageName().equals(root) || type.getPackageName().startsWith(root + ".");
    }

    private static ArchRule portContractRule() {
        return classes().that().haveSimpleNameEndingWith("Port").and().areInterfaces()
                .should().resideInAnyPackage(PORT_CONTRACT_PACKAGES)
                .allowEmptyShould(true)
                .because("跨域契约只能定义在 core SPI 或已登记的独立行业 API SPI，不能藏在域内 policy 包");
    }

    @Test
    @DisplayName("Port 接口只能定义在已登记的独立 SPI 包")
    void portInterfacesOnlyInSpi() {
        portContractRule().check(classes);
    }

    @Test
    void industrySpiKeepsContractAndImplementationBoundaries(@TempDir Path temporary) throws IOException {
        // Compile isolated package examples so the regression exercises the actual ArchUnit rules,
        // without introducing deliberately invalid contracts into the application's domain graph.
        var examples = Map.of(
                "ai.neargo.shop.spi.example.CorePort", "public interface CorePort {}",
                "ai.neargo.shop.food.spi.IndustryPort", "public interface IndustryPort {}",
                "ai.neargo.shop.food.policy.PolicyPort", "public interface PolicyPort {}",
                "ai.neargo.shop.food.policy.spi.HiddenPort", "public interface HiddenPort {}",
                "ai.neargo.shop.food.spiExtra.LookalikePort", "public interface LookalikePort {}",
                "ai.neargo.shop.unregistered.spi.OtherPort", "public interface OtherPort {}",
                "ai.neargo.shop.food.port.ValidAdapter", "public class ValidAdapter implements ai.neargo.shop.food.spi.IndustryPort {}",
                "ai.neargo.shop.food.policy.InvalidAdapter", "public class InvalidAdapter implements ai.neargo.shop.food.spi.IndustryPort {}");
        var imported = compileArchitectureExamples(temporary, examples);
        var contractFailures = portContractRule().evaluate(imported).getFailureReport().getDetails();
        assertThat(contractFailures).hasSize(4);
        for (String invalid : List.of("food.policy.PolicyPort", "food.policy.spi.HiddenPort",
                "food.spiExtra.LookalikePort", "unregistered.spi.OtherPort")) {
            assertThat(contractFailures).anyMatch(detail -> detail.contains("ai.neargo.shop." + invalid + ">"));
        }
        var implementationFailures = portImplementationRule().evaluate(imported).getFailureReport().getDetails();
        assertThat(implementationFailures).hasSize(1);
        assertThat(implementationFailures.getFirst()).contains("ai.neargo.shop.food.policy.InvalidAdapter");
    }

    private static JavaClasses compileArchitectureExamples(Path temporary, Map<String, String> examples) throws IOException {
        var arguments = new ArrayList<String>(List.of("-proc:none", "-classpath", System.getProperty("java.class.path"),
                "-d", temporary.toString()));
        for (var example : examples.entrySet()) {
            int separator = example.getKey().lastIndexOf('.');
            Path source = temporary.resolve(example.getKey().replace('.', '/') + ".java");
            Files.createDirectories(source.getParent());
            Files.writeString(source, "package " + example.getKey().substring(0, separator) + ";\n" + example.getValue());
            arguments.add(source.toString());
        }
        assertThat(ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments.toArray(String[]::new))).isZero();
        return new ClassFileImporter().importPath(temporary);
    }

    @Test
    @DisplayName("★★ 美业只豁免 beauty.api 与自动装配碰 Web —— 领域服务、普通配置、相邻包名照样拦")
    void beautyWebIsTheOnlyBeautyWebException(@TempDir Path temporary) throws IOException {
        String webField = "public jakarta.servlet.http.HttpServletRequest request;";
        var examples = Map.of(
                "ai.neargo.shop.beauty.api.biz.ExampleAdmission", "public class ExampleAdmission {" + webField + "}",
                "ai.neargo.shop.beauty.config.ExampleAssembly", "@org.springframework.boot.autoconfigure.AutoConfiguration "
                        + "public class ExampleAssembly {" + webField + "}",
                "ai.neargo.shop.beauty.config.PlainConfig", "public class PlainConfig {" + webField + "}",
                "ai.neargo.shop.beauty.apiExtra.FalseEntry", "public class FalseEntry {" + webField + "}",
                "ai.neargo.shop.beauty.service.impl.BadServiceImpl", "public class BadServiceImpl {" + webField + "}");
        var failures = domainWebRuntimeRule().evaluate(compileArchitectureExamples(temporary, examples))
                .getFailureReport().getDetails();
        assertThat(failures).hasSize(3);
        for (String invalid : List.of("config.PlainConfig", "apiExtra.FalseEntry", "service.impl.BadServiceImpl")) {
            assertThat(failures).anyMatch(detail -> detail.contains("ai.neargo.shop.beauty." + invalid + ".request>"));
        }
    }

    @Test
    @DisplayName("★★ 支付只豁免 pay.api 这一棵子树碰 Web —— 领域服务、实现、相邻包名照样拦（ADR-044）")
    void payPortalIsTheOnlyPayWebException(@TempDir Path temporary) throws IOException {
        String webField = "public jakarta.servlet.http.HttpServletRequest request;";
        var imported = compileArchitectureExamples(temporary, Map.ofEntries(
                Map.entry("ai.neargo.shop.pay.api.ops.ExampleController", "public class ExampleController {" + webField + "}"),
                Map.entry("ai.neargo.shop.pay.api.auth.ExampleAuthenticator", "public class ExampleAuthenticator {" + webField + "}"),
                Map.entry("ai.neargo.shop.pay.apiExtra.FalsePortal", "public class FalsePortal {" + webField + "}"),
                Map.entry("ai.neargo.shop.pay.service.BadService", "public class BadService {" + webField + "}"),
                Map.entry("ai.neargo.shop.pay.impl.BadServiceImpl", "public class BadServiceImpl {" + webField + "}")));
        for (String valid : List.of("pay.api.ops.ExampleController", "pay.api.auth.ExampleAuthenticator")) {
            var selection = imported.that(DescribedPredicate.describe(valid, type -> type.getName().equals("ai.neargo.shop." + valid)));
            assertThat(selection).hasSize(1);
            assertThat(domainWebRuntimeRule().evaluate(selection).hasViolation()).as(valid).isFalse();
        }
        for (String invalid : List.of("pay.apiExtra.FalsePortal", "pay.service.BadService", "pay.impl.BadServiceImpl")) {
            var selection = imported.that(DescribedPredicate.describe(invalid, type -> type.getName().equals("ai.neargo.shop." + invalid)));
            assertThat(selection).hasSize(1);
            assertThat(domainWebRuntimeRule().evaluate(selection).hasViolation()).as(invalid).isTrue();
        }
    }

    @Test
    void foodWebLayersKeepBusinessLogicProtected(@TempDir Path temporary) throws IOException {
        String webField = "public jakarta.servlet.http.HttpServletRequest request;";
        var examples = Map.ofEntries(
                Map.entry("ai.neargo.shop.food.api.biz.ExampleController", "public class ExampleController {" + webField + "}"),
                Map.entry("ai.neargo.shop.food.apiExtra.FalsePresentation", "public class FalsePresentation {" + webField + "}"),
                Map.entry("ai.neargo.shop.trade.api.OtherController", "public class OtherController {" + webField + "}"),
                Map.entry("ai.neargo.shop.food.service.BadService", "public class BadService {" + webField + "}"),
                Map.entry("ai.neargo.shop.food.policy.BadPolicy", "public class BadPolicy {" + webField + "}"),
                Map.entry("ai.neargo.shop.food.entity.BadEntity", "public class BadEntity {" + webField + "}"),
                Map.entry("ai.neargo.shop.food.config.WebAssembly", "@org.springframework.boot.autoconfigure.AutoConfiguration public class WebAssembly { public static class Nested {" + webField + "} }"),
                Map.entry("ai.neargo.shop.food.config.FalseAssembly", "public class FalseAssembly {" + webField + "}"),
                Map.entry("ai.neargo.shop.food.service.CatalogService", "public interface CatalogService {}"),
                Map.entry("ai.neargo.shop.food.spi.CatalogInternalApi", "public interface CatalogInternalApi {}"),
                Map.entry("ai.neargo.shop.food.foodclient.RemoteCatalogService", "public class RemoteCatalogService implements ai.neargo.shop.food.service.CatalogService { public ai.neargo.shop.food.spi.CatalogInternalApi api; " + webField + "}"),
                Map.entry("ai.neargo.shop.food.foodclient.RemoteFakeService", "public class RemoteFakeService {" + webField + "}"),
                Map.entry("ai.neargo.shop.food.service.BareService", "public interface BareService {}"),
                Map.entry("ai.neargo.shop.food.foodclient.RemoteBareService", "public class RemoteBareService implements ai.neargo.shop.food.service.BareService {" + webField + "}"),
                Map.entry("ai.neargo.shop.food.service.RemoteCatalogService", "public class RemoteCatalogService implements CatalogService { public ai.neargo.shop.food.spi.CatalogInternalApi api; " + webField + "}"));
        var imported = compileArchitectureExamples(temporary, examples);
        for (String valid : List.of("food.api.biz.ExampleController", "food.config.WebAssembly$Nested",
                "food.foodclient.RemoteCatalogService")) {
            var selection = imported.that(DescribedPredicate.describe(valid, type -> type.getName().equals("ai.neargo.shop." + valid)));
            assertThat(selection).hasSize(1);
            assertThat(domainWebRuntimeRule().evaluate(selection).hasViolation()).as(valid).isFalse();
        }
        for (String invalid : List.of("food.apiExtra.FalsePresentation", "trade.api.OtherController", "food.service.BadService",
                "food.policy.BadPolicy", "food.entity.BadEntity", "food.config.FalseAssembly", "food.foodclient.RemoteFakeService",
                "food.foodclient.RemoteBareService", "food.service.RemoteCatalogService")) {
            var selection = imported.that(DescribedPredicate.describe(invalid, type -> type.getName().equals("ai.neargo.shop." + invalid)));
            assertThat(selection).hasSize(1);
            assertThat(domainWebRuntimeRule().evaluate(selection).hasViolation()).as(invalid).isTrue();
        }
        var serviceFailures = domainServiceRule().evaluate(imported).getFailureReport().getDetails();
        assertThat(serviceFailures).hasSize(4);
        for (String invalid : List.of("food.service.BadService", "food.foodclient.RemoteFakeService",
                "food.foodclient.RemoteBareService", "food.service.RemoteCatalogService")) {
            assertThat(serviceFailures).anyMatch(detail -> detail.contains("ai.neargo.shop." + invalid + ">"));
        }
    }

    @Test
    @DisplayName("领域层不得直接依赖通道实现（只认 spi 包的网关接口）")
    void domainsMustNotTouchChannel() {
        noClasses().that().resideInAnyPackage(domainPackages())
                .should().dependOnClassesThat()
                .resideInAnyPackage("ai.neargo.shop.channel..", "ai.neargo.shop.notify.port..")
                .allowEmptyShould(true)
                .because("微信/支付宝的报文格式与「这笔钱怎么分」无关；短信/推送的供应商 SDK 与「发什么」无关。"
                        + "领域层一旦 import 具体网关（channel 的支付适配 / notify 的触达网关），"
                        + "换通道就要改业务代码，而 ops 部署（不含支付通道）会连编译都过不去")
                .check(classes);
    }

    /**
     * 顶层包白名单 —— 堵的是 {@link #DOMAINS} 名单本身的漏洞。
     *
     * <p>域间依赖规则是**按名单**两两检查的，这意味着：不在名单里的顶层包
     * **不受任何约束**。有人建一个 {@code ai.neargo.shop.coupon}，它可以随意
     * import trade 的实体、被 product 反向依赖，而所有规则**全绿**。
     *
     * <p>合并成 shop-core 之后这个漏洞会变得容易触发——新建一个包不再需要
     * 建 Maven 模块、不需要改根 pom，就是新建一个目录而已，没有任何一步会
     * 提醒作者「你在开一个新域」。这条规则就是那个提醒。
     */
    @Test
    @DisplayName("★★ 一期占位哈希只准出现在 PasswordHasher 里 —— 它不能再被用来存新密码")
    void legacyPasswordHashIsContained() throws Exception {
        /*
         * 那个哈希是 `Integer.toHexString(("shop$" + raw).hashCode())`：
         * 32 位、无盐、零计算成本 —— 基本等价于明文。
         * 它保留下来的唯一理由是**验证存量**，让老账号还能登录并就地升级。
         *
         * 守卫盯的是「别处又照着写一遍」：新功能最容易的做法就是抄旁边那行。
         * 测试自己要造存量数据，所以测试目录不算。
         */
        List<String> offenders = new ArrayList<>();
        Path root = Path.of("..").toAbsolutePath().normalize();
        try (var paths = Files.walk(root)) {
            for (Path f : paths.filter(x -> x.toString().endsWith(".java"))
                    .filter(x -> x.toString().contains("/src/main/")).toList()) {
                if (f.getFileName().toString().equals("PasswordHasher.java")) {
                    continue;
                }
                if (Files.readString(f).contains("\"shop$\"")) {
                    offenders.add(root.relativize(f).toString());
                }
            }
        }
        assertThat(offenders)
                .as("这些文件里出现了一期占位哈希的盐串。它只准留在 PasswordHasher 内部做存量验证 —— "
                        + "拿它存新密码等于把密码明文放进库")
                .isEmpty();
    }

    /**
     * UTC 的「现在」和 UTC 换算只从 {@code UtcTime} 走。各写一份的后果是有的截断到毫秒、有的不截，
     * 写库前后的值对不上（TDD-公共组件提取 T12）。认三种写法：直接取 UTC 的现在；
     * 方法体只有一句「时刻或毫秒 → UTC 时间」；方法体只有一句「UTC 时间 → 时刻、毫秒或文本」。
     */
    @Test
    @DisplayName("UTC 时间只走 UtcTime，不得自写「现在」或换算方法（存量只减不增）")
    void utcTimeGoesThroughUtcTime() throws IOException {
        String utc = "(?:java\\.time\\.)?ZoneOffset\\.UTC\\s*\\)";
        String local = "\\bLocalDateTime\\s*\\.\\s*";
        String onlyReturn = "\\{\\s*return\\s+(?:\\w+\\s*==\\s*null\\s*\\?\\s*\\w+\\s*:\\s*)?";
        String truncated = "(?:\\s*\\.\\s*truncatedTo\\([^()]*\\))?";
        ArchBaseline.assertMatchesOnlyShrink(Pattern.compile(
                local + "now\\(\\s*(?:" + utc + "|Clock\\.systemUTC\\(\\))"
                        + "|" + local + "ofInstant\\(\\s*(?:Instant\\.now|(?:this\\.)?clock\\.instant)\\(\\)\\s*,\\s*" + utc
                        + "|" + onlyReturn + "(?:java\\.time\\.)?" + local
                        + "ofInstant\\(\\s*(?:\\w+|(?:java\\.time\\.)?Instant\\.ofEpochMilli\\(\\s*\\w+\\s*\\))" + truncated
                        + "\\s*,\\s*" + utc + truncated + "\\s*;\\s*\\}"
                        + "|" + onlyReturn + "\\w+\\s*\\.\\s*toInstant\\(\\s*" + utc
                        + "(?:\\s*\\.\\s*(?:toEpochMilli|toString)\\(\\))?\\s*;\\s*\\}"),
                "ai/neargo/shop/common/time/UtcTime.java", DIRECT_UTC_BASELINE,
                "改用 ai.neargo.shop.common.time.UtcTime；要不要截断到毫秒看方法名，时钟仍由调用方传入");
    }

    private static final Path DIRECT_UTC_BASELINE = Path.of("..", "known-direct-utc-time.txt");

    /**
     * SHA-256 只从 {@code Digests} 走。摘要落库后用于幂等与快照比对，各写一份的后果是某一份悄悄换了编码或大小写，
     * 旧请求重放对不上。收口时后端有 86 个主代码文件各写各的（TDD-公共组件提取 T1）。
     *
     * <p>扫 {@code backend} 与 {@code backend-plugins} 的全部主代码。存量按文件计数，只减不增。
     */
    @Test
    @DisplayName("SHA-256 只走 Digests，不得自行调用 MessageDigest（存量只减不增）")
    void sha256GoesThroughDigests() throws IOException {
        ArchBaseline.assertMatchesOnlyShrink(
                Pattern.compile("MessageDigest\\s*\\.\\s*getInstance\\(\\s*\"SHA-?256\""),
                "ai/neargo/shop/common/codec/Digests.java", DIRECT_SHA256_BASELINE,
                "改用 ai.neargo.shop.common.codec.Digests；前缀、截断、分隔符留在调用方");
    }

    private static final Path DIRECT_SHA256_BASELINE = Path.of("..", "known-direct-sha256.txt");

    /**
     * 事务提交后、结束后的动作走 {@code AfterCommit}：没有事务怎么办、异常往不往外抛、延后边界算不算，
     * 各写一份就各有一套答案（TDD-公共组件提取 X1）。语义确实不同的留在基线里，原因写在文件头。
     */
    @Test
    @DisplayName("事务后动作只走 AfterCommit，不得自行 registerSynchronization（存量只减不增）")
    void transactionCallbacksGoThroughAfterCommit() throws IOException {
        ArchBaseline.assertMatchesOnlyShrink(Pattern.compile("\\bregisterSynchronization\\s*\\("),
                "ai/neargo/shop/event/AfterCommit.java", DIRECT_TX_SYNC_BASELINE,
                "提交后做一件事用 AfterCommit.run，提交或回滚都要收尾用 AfterCommit.onOutcome");
    }

    private static final Path DIRECT_TX_SYNC_BASELINE = Path.of("..", "known-direct-tx-sync.txt");

    /** 行业侧「先看是不是自己行业的单、再读字段」只有一份；各写一份的后果是漏了过滤就会动到别的行业的单（TDD-公共组件提取 B2）。 */
    @Test
    @DisplayName("门店订单事件按来源过滤只走 StoreOrderEvent（存量只减不增）")
    void storeOrderEventsAreFilteredByCallerInOnePlace() throws IOException {
        ArchBaseline.assertMatchesOnlyShrink(Pattern.compile("\\.path\\(\\s*\"caller\"\\s*\\)"),
                "ai/neargo/shop/spi/trade/StoreOrderEvent.java", DIRECT_CALLER_FILTER_BASELINE,
                "改用 ai.neargo.shop.spi.trade.StoreOrderEvent.ofCaller；投递方式留在消费者里");
    }

    private static final Path DIRECT_CALLER_FILTER_BASELINE = Path.of("..", "known-direct-caller-filter.txt");

    /** 任务整轮抛异常时「写一句话、原因只留异常类名」走 {@code JobResults.guarded}（TDD-公共组件提取 B1）。 */
    @Test
    @DisplayName("任务整轮兜底只走 JobResults.guarded（存量只减不增）")
    void jobRoundsAreGuardedInOnePlace() throws IOException {
        ArchBaseline.assertMatchesOnlyShrink(
                Pattern.compile("JobResult\\.failed\\([^;]*getClass\\(\\)\\.getSimpleName\\(\\)\\s*\\)"),
                "ai/neargo/shop/job/JobResults.java", DIRECT_JOB_GUARD_BASELINE,
                "改用 ai.neargo.shop.job.JobResults.guarded");
    }

    private static final Path DIRECT_JOB_GUARD_BASELINE = Path.of("..", "known-direct-job-guard.txt");

    /**
     * 只取 {@code run(null).detail()} 会丢掉失败状态：任务报了失败，运行记录却写成功、连续失败次数清零。
     * 曾经有 25 个定时入口这样写。
     */
    @Test
    @DisplayName("定时入口不得只取任务结果的说明而丢掉失败状态，用 jobs.run(this)")
    void scheduledEntriesKeepTheFailureStatus() throws IOException {
        Path repo = Path.of("..", "..").toAbsolutePath().normalize();
        Pattern dropped = Pattern.compile("\\brun\\(\\s*null\\s*\\)\\s*\\.\\s*detail\\(\\)");
        List<String> offenders = new ArrayList<>();
        for (String root : List.of("backend", "backend-plugins")) {
            try (var paths = Files.walk(repo.resolve(root))) {
                for (Path f : paths.filter(x -> x.toString().endsWith(".java"))
                        .filter(x -> x.toString().contains("/src/main/"))
                        // 说明写法的那段注释在它自己身上
                        .filter(x -> !x.endsWith("ai/neargo/shop/job/JobSupport.java")).toList()) {
                    if (dropped.matcher(Files.readString(f, StandardCharsets.UTF_8)).find()) {
                        offenders.add(repo.relativize(f).toString());
                    }
                }
            }
        }
        assertThat(offenders).as("改用 ai.neargo.shop.job.JobSupport.run(JobHandler)").isEmpty();
    }

    /**
     * 「某个业务日从哪一刻开始」只从 {@code BusinessCalendar} 走：时区用 {@code in}，不在零点切日用 {@code cutover}
     * （TDD-公共组件提取 B4）。各写一份的后果是有的漏了切日点，凌晨的单两张报表归到两天。
     */
    @Test
    @DisplayName("业务日起点只走 BusinessCalendar，不得自行拿零点加时区或加切日分钟（存量只减不增）")
    void dayStartsGoThroughBusinessCalendar() throws IOException {
        ArchBaseline.assertMatchesOnlyShrink(
                Pattern.compile("\\.atStartOfDay\\(\\s*[^)\\s]|\\.atStartOfDay\\(\\)\\s*\\.plusMinutes\\("),
                "ai/neargo/shop/common/time/BusinessCalendar.java", DIRECT_DAY_START_BASELINE,
                "改用 ai.neargo.shop.common.time.BusinessCalendar 的 startOf / startUtc / startMillis / range");
    }

    private static final Path DIRECT_DAY_START_BASELINE = Path.of("..", "known-direct-day-start.txt");

    /**
     * 列表接口收 {@code size / pageSize / limit} 就得有上下限：{@code @Max}，或在同一个方法里交给 {@code PageBounds.size}
     * （TDD-公共组件提取 B 组）。漏一处，传个大数就能一次取走整张表。服务层自己拦的留在基线里，原因写在文件头。
     */
    @Test
    @DisplayName("控制器的分页条数必须夹过：@Max 或 PageBounds.size（存量只减不增）")
    void pageSizesAreBounded() throws IOException {
        Pattern param = Pattern.compile(
                "((?:@\\w+(?:\\([^)]*\\))?\\s+)+)(?:final\\s+)?(?:long|int|Long|Integer)\\s+(size|pageSize|limit)\\s*[,)]");
        Pattern nextEndpoint = Pattern.compile("@(?:Get|Post|Put|Delete|Patch|Request)Mapping");
        Path repo = Path.of("..", "..").toAbsolutePath().normalize();
        Map<String, Integer> counts = new TreeMap<>();
        Map<String, List<String>> hits = new TreeMap<>();
        for (String root : List.of("backend", "backend-plugins")) {
            try (var paths = Files.walk(repo.resolve(root))) {
                for (Path f : paths.filter(x -> x.toString().endsWith(".java"))
                        .filter(x -> x.toString().contains("/src/main/")).toList()) {
                    String text = Files.readString(f, StandardCharsets.UTF_8);
                    if (!text.contains("@RestController")) {
                        continue;
                    }
                    String key = repo.relativize(f).toString();
                    param.matcher(text).results()
                            .filter(m -> m.group(1).contains("@RequestParam") && !m.group(1).contains("@Max"))
                            .filter(m -> {
                                var next = nextEndpoint.matcher(text);
                                String body = text.substring(m.end(), next.find(m.end()) ? next.start() : text.length());
                                return !Pattern.compile("PageBounds\\.size\\(\\s*" + m.group(2) + "\\b").matcher(body).find();
                            })
                            .forEach(m -> {
                                counts.merge(key, 1, Integer::sum);
                                hits.computeIfAbsent(key, k -> new ArrayList<>())
                                        .add("第 " + text.substring(0, m.start(2)).lines().count() + " 行 " + m.group(2));
                            });
                }
            }
        }
        ArchBaseline.assertCountsOnlyShrink(counts, hits, UNBOUNDED_PAGE_SIZE_BASELINE,
                "用 ai.neargo.shop.common.PageBounds.size(size, 上限) 夹一下，或在参数上写 @Min/@Max");
    }

    private static final Path UNBOUNDED_PAGE_SIZE_BASELINE = Path.of("..", "known-unbounded-page-size.txt");

    /**
     * 请求里用文本传的时刻走 {@code TimeInputs}：各写一份，有的填错返回 null 让条件失效，有的按 JVM 时区差 8 小时
     * （TDD-公共组件提取 B 组）。日期参数直接声明成 {@code @DateTimeFormat LocalDate}。
     */
    @Test
    @DisplayName("时间文本只走 TimeInputs，不得裸调 LocalDate(Time).parse（存量只减不增）")
    void timeTextGoesThroughTimeInputs() throws IOException {
        ArchBaseline.assertMatchesOnlyShrink(
                Pattern.compile("\\b(?:LocalDate|LocalDateTime|OffsetDateTime|ZonedDateTime)\\s*\\.\\s*parse\\("),
                "ai/neargo/shop/common/time/TimeInputs.java", DIRECT_TIME_PARSE_BASELINE,
                "请求参数改用 ai.neargo.shop.common.time.TimeInputs；纯日期参数声明成 @DateTimeFormat LocalDate");
    }

    private static final Path DIRECT_TIME_PARSE_BASELINE = Path.of("..", "known-direct-time-parse.txt");

    /** 手机号格式按用途从 {@code Phones} 里选：各写一份正则，迟早有一处把登录收紧、存量账号登不进来（TDD-公共组件提取 B 组）。 */
    @Test
    @DisplayName("手机号格式只走 Phones，不得自写正则（存量只减不增）")
    void phoneFormatsGoThroughPhones() throws IOException {
        ArchBaseline.assertMatchesOnlyShrink(
                Pattern.compile("\"[^\"\\n]*(?:1\\[3-9]|09\\[0-9]|09\\\\\\\\d|\\\\\\\\d\\{11}|1\\\\\\\\d\\{10}"
                        + "|\\\\\\\\\\+\\?\\\\\\\\d\\{|\\\\\\\\\\+\\[1-9])[^\"\\n]*\""),
                "ai/neargo/shop/common/Phones.java", DIRECT_PHONE_REGEX_BASELINE,
                "按用途用 ai.neargo.shop.common.Phones 的 valid / loginAcceptable / validStaffLogin / isCnMobile");
    }

    private static final Path DIRECT_PHONE_REGEX_BASELINE = Path.of("..", "known-direct-phone-regex.txt");

    /**
     * 独立服务的骨架只有一份：安全链走 {@code InternalServerSecurity}，访问日志走 {@code ApiAccessLogFilter.registration}，
     * 范围签名走 {@code SystemScopeSigningInterceptor} / {@code SystemScopedInternalCalls}，内部接口的异常转换走
     * {@code TokenFirstInternalEndpoint} 或 {@code @InternalFailureStatus}（TDD-独立服务公共骨架）。
     * 各写一份的后果是某个服务漏掉一条放行规则或少验一次令牌，而别的服务都是对的，看不出来。
     */
    @Test
    @DisplayName("独立服务的安全链、访问日志、范围签名、内部接口异常转换不得各写一份（存量只减不增）")
    void serviceSkeletonIsNotCopied() throws IOException {
        Path repo = Path.of("..", "..").toAbsolutePath().normalize();
        Pattern copied = Pattern.compile("new\\s+ApiAccessLogFilter\\(|requestMatchers\\(\\s*\"/internal/"
                + "|FoodScopeCredentials\\s*\\.\\s*(?:sign|verify)\\(");
        Pattern handler = Pattern.compile("(?m)^\\s*@ExceptionHandler\\b");
        Set<String> shared = Set.of("ApiAccessLogFilter.java", "InternalServerSecurity.java",
                "SystemScopeSigningInterceptor.java", "SystemScopedInternalCalls.java", "InternalFailureAdvice.java");
        Map<String, Integer> counts = new HashMap<>();
        Map<String, List<String>> hits = new HashMap<>();
        for (String root : List.of("backend", "backend-plugins")) {
            try (var paths = Files.walk(repo.resolve(root))) {
                for (Path f : paths.filter(x -> x.toString().endsWith(".java"))
                        .filter(x -> x.toString().contains("/src/main/"))
                        .filter(x -> !shared.contains(x.getFileName().toString())).toList()) {
                    String text = Files.readString(f, StandardCharsets.UTF_8);
                    String key = repo.relativize(f).toString();
                    // 对外接口的本地处理器不归这条管，只看内部接口的 Controller
                    var found = f.getFileName().toString().startsWith("Internal")
                            ? Stream.concat(copied.matcher(text).results(), handler.matcher(text).results())
                            : copied.matcher(text).results();
                    found.forEach(m -> {
                        counts.merge(key, 1, Integer::sum);
                        hits.computeIfAbsent(key, k -> new ArrayList<>()).add(m.group().trim());
                    });
                }
            }
        }
        ArchBaseline.assertCountsOnlyShrink(counts, hits, SERVICE_SKELETON_BASELINE,
                "改用公共件，换法见 docs/technical/TDD-独立服务公共骨架.md");
    }

    private static final Path SERVICE_SKELETON_BASELINE = Path.of("..", "known-service-skeleton-copies.txt");

    /**
     * 换线程不能丢请求号：自己开线程、开线程池的文件要用 {@code MdcTasks} 交任务；MDC 只由它写、键名只由它给
     * （TDD-公共组件提取 L2、L3）。认的是「整个文件有没有用到 {@code MdcTasks}」，文件里新加的第二处提交漏包看不出来，靠评审。
     */
    @Test
    @DisplayName("自建线程要带上请求号，MDC 只由 MdcTasks 写（存量只减不增）")
    void requestIdSurvivesThreadHops() throws IOException {
        Path repo = Path.of("..", "..").toAbsolutePath().normalize();
        Pattern thread = Pattern.compile("\\bExecutors\\s*\\.\\s*new\\w+\\s*\\(|\\bnew\\s+(?:Scheduled)?ThreadPoolExecutor\\s*\\("
                + "|\\bnew\\s+ThreadPoolTask(?:Executor|Scheduler)\\s*\\(|\\bnew\\s+(?:Thread|ForkJoinPool)\\s*\\("
                + "|\\bThread\\s*\\.\\s*(?:ofVirtual|ofPlatform|startVirtualThread)\\s*\\("
                + "|\\b(?:supply|run)Async\\s*\\(|(?m)^\\s*@EnableAsync\\b");
        Pattern mdc = Pattern.compile("\\bMDC\\s*\\.\\s*(?:put|putCloseable|remove|clear|setContextMap)\\s*\\("
                + "|\\bMDC\\s*\\.\\s*get\\s*\\(\\s*\"");
        Map<String, Integer> counts = new HashMap<>();
        Map<String, List<String>> hits = new HashMap<>();
        for (String root : List.of("backend", "backend-plugins")) {
            try (var paths = Files.walk(repo.resolve(root))) {
                for (Path f : paths.filter(x -> x.toString().endsWith(".java"))
                        .filter(x -> x.toString().contains("/src/main/"))
                        .filter(x -> !x.endsWith("ai/neargo/shop/observability/MdcTasks.java")).toList()) {
                    String text = Files.readString(f, StandardCharsets.UTF_8);
                    String key = repo.relativize(f).toString();
                    var found = text.contains("MdcTasks") ? mdc.matcher(text).results()
                            : Stream.concat(thread.matcher(text).results(), mdc.matcher(text).results());
                    found.forEach(m -> {
                        counts.merge(key, 1, Integer::sum);
                        hits.computeIfAbsent(key, k -> new ArrayList<>()).add(m.group().trim());
                    });
                }
            }
        }
        ArchBaseline.assertCountsOnlyShrink(counts, hits, REQUEST_ID_GAPS_BASELINE,
                "交任务用 ai.neargo.shop.observability.MdcTasks.wrap，消息消费入口用 wrapRequest 或 requestScope；"
                        + "定时器这类不属于某次请求的，在基线文件头写明原因再登记");
    }

    private static final Path REQUEST_ID_GAPS_BASELINE = Path.of("..", "known-request-id-gaps.txt");

    @Test
    @DisplayName("顶层包必须登记：新开一个域，要同时登记进 DOMAINS 名单")
    void topLevelPackagesMustBeRegistered() {
        // 非业务域的顶层包：横切基础设施与装配层，各有专门规则管，不进 DOMAINS
        List<String> infra = List.of("common", "spi", "auth", "event", "idem", "portal", "config", "arch",
                "observability", // Shared operation log annotations used by the host advisor.
                // gateway：网关层新写的代码（端基类、安全框架适配、三端的端子类；ADR-060）。
                // 不是业务域：没有自己的业务表，只管「请求怎么进来、谁能进」。搬来的出口仍在 portal 包。
                "gateway",
                // Shared document identities and reservations, independent of business eligibility.
                "numbering",
                // App-level adapters compose existing merchant and member domains through their contracts.
                "merchantbridge",
                // App-level points orchestration selects embedded/remote PAY capability; no new ledger owner.
                "points",
                // commercebridge：宿主装配独立 commerce 模块，并提供宿主事务内的建店身份适配。
                "commercebridge",
                // realtime：实时通知（TDD-实时通知模块SSE）。推送通道，不是业务域：只有自己的收件箱表，
                // 不依赖任何业务域、业务域只依赖它的发送接口，由 businessSendsThroughRealtimeApiOnly 等两条规则管
                "realtime",
                // payclient：controller 与支付域之间的那一层（app service）。
                // **不是业务域**：它没有自己的表，做的是「解析数据域 → 校验 → 调支付域 → 拼 VO」。
                // 支付域拆分后 controller 只做 HTTP 的事，业务动作落在这里；
                // 见 TDD-支付域-双形态部署与装配 §三.3b。
                "payclient",
                // channel：外部通道适配（支付/进件/登录凭证）。不是业务域——
                // 它没有自己的表，只把外部协议翻译成 spi 的接口。见 domainsMustNotTouchChannel。
                "channel",
                // notify：触达中台的通道适配（短信/邮件/微信订阅/聚合推送/平台直连推送）。
                // 与 channel 同构——不是业务域，只把各家推送/短信协议翻译成 spi.notify 的接口。
                // 编排（谁该收到）仍在 message 域；这里只管「怎么发出去」。见 domainsMustNotTouchChannel。
                "notify",
                // geo：几何与网格工具（多边形解析/含边界精判、S2 网格覆盖与 cell token）。
                // **不是业务域** —— 它没有自己的表、不认识任何业务概念，只做坐标与形状的算术。
                // 可见范围（merchant 域）与消费者画像（spi.reach）都用它，放进域里就会出现
                // 「merchant 依赖 community 的几何」这种假跨域。见 ADR-034。
                "geo",
                // archive：运营端归档（软删除）。**同样不是业务域** ——
                // 它没有自己的表，只往别人的表上盖一个 archived_at，
                // 表名由调用方的枚举给。四个域的这段逻辑逐字相同，
                // 各写一遍必然漂移，而漂移的表现是「某个域归档了但列表还显示」。
                "archive",
                // job：定时任务的统一外壳与运行记录（JobSupport / sys_job_run）。
                // **不是业务域** —— 它不认识任何一个域的语义，只负责「计时、记录、兜住异常」。
                // 它有自己的表（sys_job_run），但那是运维记录不是业务数据：
                // 删光它不影响任何业务，只是从此答不出「这个任务跑没跑过」。
                "job",
                // media：图片资产记账（file_media_asset）。**不是业务域** ——
                // 它不认识商品也不认识证件，只回答「这个 key 占多少字节、还有没有人引用」。
                // 与 job 同构：有自己的表，但那是账不是业务数据。
                // 上传写它、扫描改它、运营端读它，三方分属不同模块，所以它必须住在地基里。
                "media",
                // invbridge：进销存的**防腐桥**。它是唯一被允许同时认识两边的东西 ——
                // 读平台的 prd_sku / prd_store_stock，写进销存的物料与余额。
                //
                // **不是业务域**：它没有自己的表，也没有自己的规则，只做搬运与对差。
                // 放进 inventory 会让那个域反过来依赖平台（独立交付时整段编不过），
                // 放进 product 会让商品域知道进销存的存在。装配层是它唯一正确的位置 ——
                // 单独一个顶层包，就是为了让「谁能同时碰两边」这件事一眼看得出来。
                "invbridge",
                // sessionjob：会话与登录日志的清理任务。它是**鉴权基础设施**，不是业务域 ——
                // 只碰 usr_session/mch_session/ops_session 与三张登录日志表，
                // 一张业务表都不认识
                "sessionjob",
                // paybridge：支付域与订单域之间的**跨域巡检**（不变式 I8）。
                // 与 invbridge 同一个理由：它必须同时认识两边 ——
                // 拉支付域的成功流水，比订单状态，不一致就补一次 markPaid。
                //
                // **不是业务域**：没有自己的表，也没有自己的规则。
                // 放进 pay 会让支付域依赖主应用可用（而「回调直接进 pay」的初衷正是不要这个依赖），
                // 放进 trade 会让订单域知道支付域的内部账。装配层是它唯一正确的位置。
                "paybridge",
                // report：报表库的持久层（rpt_*，**第四个独立库**）。
                // **不是业务域**：它存的全是**派生数据** —— 每一行都能由平台库重算出来，
                // 删光它不影响任何业务，只是从此答不出「上周怎么样」。与 job / media 同构：
                // 有自己的表，但那是账不是业务数据。
                // 它也**不认识任何业务概念**：算汇总那一步在 reportbridge，本包只负责读写。
                "report",
                // reportbridge：日结的**跨域组合** —— 读交易域（ord_sub_order / ord_after_sale）、
                // 写报表库。与 invbridge / paybridge 同一个理由：它必须同时认识两边。
                //
                // **不是业务域**：没有自己的表，也没有自己的规则。
                // 放进 trade 会让订单域知道报表库的存在；放进 report 会让那个派生库
                // 反过来依赖交易域，拆的时候要连着搬。装配层是它唯一正确的位置。
                "reportbridge",
                // logisticsbridge：物流与订单 / 支付之间的**装配层**（ADR-032）——
                // 登记时向交易域取一次快照（ShipmentSourcePort 的实现，要拼支付台账里的付款人 openid）、
                // 补偿作业的 JobHandler 壳（物流模块不依赖 job-api，同进销存）。与 invbridge 同一个理由：必须同时认识两边。
                "logisticsbridge",
                // svc：进程之间怎么找到对方、怎么调（ServiceLocator + InternalHttp）。
                // **不是业务域**：它不认识任何业务概念，只认识「服务名 → 地址」。
                // 三个进程共用一份，所以住在 shop-base 里；见 ADR-023。
                "svc",
                // link：短链（lnk_short）——短码 ↔ 长目标的映射 + 302。
                // **不是业务域**：没有业务规则，只有一张「码查目标」的表与一个跳转控制器，
                // 与 report / media 同构（有表，但那是工具不是业务）。谁要发条短链就用它，
                // 它不认识任何业务概念、也不依赖任何域。见 TDD-收件人物流触达与分享裂变 §4.2。
                "link",
                "print", // print-api DTOs and channel adapters; durable state belongs to printing.
                "printbridge",
                // invoicebridge：发票来源的宿主适配（已付子单 → InvoiceSourcePort）。与 printbridge 同理：必须同时认识两边
                "invoicebridge",
                // store：门店交易库 n_trade_full 按设计 DDL 生成的实体与 Mapper（重构方案 M0）。只有持久化映射、没有业务规则，
                // 商品、交易、预约、渠道各域的新服务直接用它；旧代码删完后按需挪回各域包（gen-trade-entities.py 的 PACKAGE）
                "store",
                // file：共用导出表 file_export（n_service）按设计 DDL 生成的实体。只有持久化映射，打印导出、报表导出共用
                "file");
        List<String> known = new ArrayList<>(infra);
        known.addAll(List.of(DOMAINS));

        List<String> topLevel = classes.stream()
                .map(c -> c.getPackageName())
                .filter(p -> p.startsWith("ai.neargo.shop."))
                .map(p -> p.substring("ai.neargo.shop.".length()).split("\\.")[0])
                .distinct()
                .sorted()
                .toList();
        List<String> unregistered = topLevel.stream().filter(top -> !known.contains(top)).toList();

        // 共用层与桥接包另有专门的依赖规则（SHARED_LAYERS / BRIDGES），两份名单要对得上：
        // 只进了上面的基础设施名单、没进那两份的，等于登记了却没有任何规则管 —— 2026-12-22 之前它们全是这个状态
        assertThat(infra).as("SHARED_LAYERS 与 BRIDGES 里的包也要在基础设施名单里").contains(SHARED_LAYERS).contains(BRIDGES);
        assertThat(topLevel.stream().filter(top -> top.endsWith("bridge") && !List.of(BRIDGES).contains(top)).toList())
                .as("这些桥接包没登记进 BRIDGES，因此不受「桥接不得直接引用业务域的 Mapper 与实体」约束。加进去，"
                        + "跑一遍 bridgesMustNotReachIntoDomainPersistence，把存量登记进基线")
                .isEmpty();

        assertThat(unregistered)
                .as("这些顶层包没在 DOMAINS 或基础设施名单里，因此**不受域间依赖规则约束**。"
                        + "若是新业务域，加进 DOMAINS；若是基础设施，加进本测试的 infra 名单")
                .isEmpty();
    }

    /**
     * 每个 {@code @Scheduled} 都必须使用声明式或程序化 ShedLock。
     *
     * <p><b>这条守的是「加第二个 worker 实例的那一天」。</b>
     * 定时任务已经被 {@code @Profile("worker")} 挡住了「api 实例也在跑」这一层，
     * 但那个闸挡不住 worker 自己起两份 —— 而扩容是运维在容量吃紧时做的动作，
     * 不会回来问代码准备好没有。
     *
     * <p>漏一个的后果不是报错，是**重复执行**：
     * 资质到期任务会给同一个商家发两遍下架通知（商家以为出了两次问题）、
     * 积分转正会一个成功一个全程回滚（日志里的「转正 0 条」和
     * 「今天确实没有到点的」长得一模一样）。
     * <b>幂等守的是正确性，锁守的是可观测性</b>，两者都要。
     *
     * <p>所以这条不能靠人记得 —— 加任务的人正在想的是业务，不是部署形态。
     */
    @Test
    @DisplayName("★★★ 每个 @Scheduled 都要有真实分布式锁 —— 漏一个，扩容那天就重复执行")
    void everyScheduledMethodMustBeLocked() {
        assertThat(unlockedScheduledMethods(classes))
                .as("这些定时任务没有分布式锁。worker 起两个实例时它们会各跑一遍。\n"
                        + "  使用独立任务名的 @SchedulerLock，或同 owner 调用路径中的 LockingTaskExecutor.executeWithLock。\n"
                        + "  lockAtMostFor 必须覆盖该任务的一次有界扫描，并为进程失效提供接管时限。")
                .isEmpty();
    }

    private static List<String> unlockedScheduledMethods(JavaClasses candidates) {
        return candidates.stream()
                .flatMap(c -> c.getMethods().stream())
                .filter(m -> m.isAnnotatedWith(Scheduled.class))
                .filter(m -> !hasDistributedSchedulerLock(m))
                .map(m -> m.getOwner().getSimpleName() + "#" + m.getName())
                .sorted()
                .toList();
    }

    static boolean hasDistributedSchedulerLock(JavaMethod method) {
        return method.isAnnotatedWith(SchedulerLock.class)
                || callsOwnerShedLock(method, method.getOwner(), new HashSet<>());
    }

    private static boolean callsOwnerShedLock(JavaMethod method, JavaClass owner, Set<JavaMethod> visited) {
        if (!visited.add(method)) return false;
        for (var call : method.getMethodCallsFromSelf()) {
            var target = call.getTarget();
            var parameters = target.getRawParameterTypes();
            if (target.getOwner().isAssignableTo(LockingTaskExecutor.class)
                    && target.getName().equals("executeWithLock")
                    && parameters.size() == 2
                    && parameters.get(1).isEquivalentTo(LockConfiguration.class)
                    && (parameters.getFirst().isEquivalentTo(Runnable.class)
                        || parameters.getFirst().isEquivalentTo(LockingTaskExecutor.Task.class)
                        || parameters.getFirst().isEquivalentTo(LockingTaskExecutor.TaskWithResult.class))) {
                return true;
            }
            if (target.getOwner().equals(owner)
                    && target.resolveMember().filter(next -> callsOwnerShedLock(next, owner, visited)).isPresent()) {
                return true;
            }
        }
        return false;
    }

    @Test
    void scheduledLockRuleFollowsTypedOwnerCallPaths() {
        var fixtures = new ClassFileImporter().importClasses(
                ProgrammaticallyLockedSchedule.class,
                FakeNamedLockSchedule.class, UnlockedSchedule.class, SameNamedLockExecutor.class,
                LockingTaskExecutor.class);
        assertThat(unlockedScheduledMethods(fixtures)).containsExactlyInAnyOrder(
                FakeNamedLockSchedule.class.getSimpleName() + "#scan",
                UnlockedSchedule.class.getSimpleName() + "#scan");
    }

    private static final class ProgrammaticallyLockedSchedule {
        private final LockingTaskExecutor locks;

        private ProgrammaticallyLockedSchedule(LockingTaskExecutor locks) { this.locks = locks; }

        @Scheduled(fixedDelay = 30000)
        void scan() { runLocked(); }

        private void runLocked() {
            locks.executeWithLock((Runnable) () -> {}, fixtureLock());
        }
    }

    private static final class SameNamedLockExecutor {
        void executeWithLock(Runnable task, LockConfiguration lock) { task.run(); }
    }

    private static final class FakeNamedLockSchedule {
        private final SameNamedLockExecutor locks = new SameNamedLockExecutor();

        @Scheduled(fixedDelay = 30000)
        void scan() { locks.executeWithLock(() -> {}, fixtureLock()); }
    }

    private static final class UnlockedSchedule {
        private final LockingTaskExecutor locks;

        private UnlockedSchedule(LockingTaskExecutor locks) { this.locks = locks; }

        @Scheduled(fixedDelay = 30000)
        void scan() {}

        // A real lock elsewhere in the owner is insufficient: scan never calls it.
        private void unrelatedLockedMethod() {
            locks.executeWithLock((Runnable) () -> {}, fixtureLock());
        }
    }

    private static LockConfiguration fixtureLock() {
        return new LockConfiguration(Instant.EPOCH, "architecture-lock-fixture", Duration.ofMinutes(2), Duration.ZERO);
    }

    /**
     * 会员分层重算只算分层，<b>不触达</b>（PRD-会员标签与定向营销 AC-7）。
     *
     * <p>「分层变了顺手发条唤回」看起来很自然，而它意味着一次口径调整（运营把沉睡从 60 天改成 30 天）
     * 会在凌晨给全平台几万人各推一条消息 —— 没有商家点过发送，频次闸也拦不住第一条。
     * 先断言类存在：规则写错类名时 {@code noClasses()} 会对空集恒绿。
     */
    @Test
    @DisplayName("★★ 会员分层重算不得依赖推送与触达 —— 改口径不能变成全平台群发")
    void memberLevelServiceMustNotTouchReach() {
        String impl = "ai.neargo.shop.member.service.impl.MemberLevelServiceImpl";
        assertThat(classes.contain(impl)).as("类名写错会让下面的规则对空集恒绿").isTrue();
        noClasses().that().haveFullyQualifiedName(impl)
                .or().haveFullyQualifiedName("ai.neargo.shop.member.job.MemberLevelRecomputeJob")
                .should().dependOnClassesThat().resideInAnyPackage("ai.neargo.shop.spi.notify..")
                .orShould().dependOnClassesThat().haveSimpleNameStartingWith("MbrReach")
                .orShould().dependOnClassesThat().haveSimpleNameStartingWith("MemberReach")
                .because("分层是事实，发不发消息是商家的决定")
                .check(classes);
    }
}
