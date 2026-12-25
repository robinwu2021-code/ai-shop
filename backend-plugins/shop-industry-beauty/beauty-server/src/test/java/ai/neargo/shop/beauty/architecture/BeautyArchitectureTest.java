package ai.neargo.shop.beauty.architecture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Guards the beauty's real Maven boundary even before business classes exist.
 * Negative fixtures prove that transitive coupling and cycles cannot silently pass.
 */
class BeautyArchitectureTest {

    private static final Set<String> MODULES = Set.of(
            "beauty-api", "beauty-core", "beauty-web", "beauty-channel",
                "beauty-server");
    private static final Set<String> FORBIDDEN_IMPLEMENTATIONS = Set.of(
            "shop-core", "shop-app", "shop-gateway", "shop-merchant", "shop-inventory", "shop-report",
            "pay-domain", "pay-channel", "pay-svc", "food-api", "food-core", "food-web");
    /** 美业准用的零售端口（TDD-美业与零售隔离 §1.1）；增减先改那张表。 */
    private static final Set<String> RETAIL_PORTS = Set.of(
            "trade.IndustryStoreOrderPort", "trade.StoreOrderCollectionPort",
            // 查各行实付与已退；批准了的服务售后从这里退（TDD-美业售后与按量退），其余退款仍由收款人在零售做
            "trade.IndustryOrderRefundPort",
            // 上面那次退款里刷卡的各笔的申请号，只读（TDD-美业核心流程补齐-第三批）
            "trade.IndustryTerminalRefundPort",
            "trade.StoreOrderEvent", // 只读订单事件的载荷，不是调用端口
            "product.StoreSalesCatalogPort", "product.ServiceCatalogFactsPort",
            "product.ServiceProductFactsPort", "product.ServiceDefinitionPort",
            // 通知与单据上的商品名称，只读（TDD-美业通知提醒与单据打印）
            "product.GoodsCatalogQueryPort",
            // 随单买的商品的门店价（TDD-美业随单买商品）
            "product.StoreGoodsQuotePort",
            // 试算、按试算单建单、记履约（TDD-美业接零售试算与记履约）；后三个是来源端口的值类型
            "trade.PricingCheckoutPort", "trade.IndustryOrderPort", "trade.IndustryFulfillmentPort",
            "trade.PricingSourceFactsPort", "trade.PricingSourceRef", "trade.PricingSourceFacts",
            "trade.IndustrySourceDeclaration",
            // 预留给耗料，现在还没有调用方
            "inventory.InventoryReservationPort");

    @Test
    void reactorContainsFiveModulesAndUsesPlatformParent() throws Exception {
        Path root = reactorRoot();
        Element pom = read(root.resolve("pom.xml"));
        assertEquals(MODULES, new HashSet<>(children(child(pom, "modules"), "module").stream()
                .map(Element::getTextContent).map(String::strip).toList()));
        assertEquals(5, children(child(pom, "modules"), "module").size());
        assertEquals("pom", value(pom, "packaging"));
        assertPlatformParent(pom, root);
        for (String name : MODULES) {
            Element module = read(root.resolve(name).resolve("pom.xml"));
            assertEquals(name, value(module, "artifactId"));
            assertEquals("jar", value(module, "packaging"));
            assertPlatformParent(module, root.resolve(name));
            assertTrue(children(child(module, "modules"), "module").isEmpty());
        }
    }

    @Test
    void rejectCoreImplementationDependency() throws Exception {
        assertNoImplementations(dependencies());
    }

    @Test
    void rejectWebDependingOnCore() throws Exception {
        assertUnreachable(dependencies(), "beauty-web", Set.of("beauty-core", "beauty-server"));
    }

    @Test
    void rejectChannelDependingOnWeb() throws Exception {
        assertUnreachable(dependencies(), "beauty-channel", Set.of("beauty-web", "beauty-core", "beauty-server"));
    }

    @Test
    void contractsDoNotDependOnRuntime() throws Exception {
        assertUnreachable(dependencies(), "beauty-api", Set.of(
                "beauty-core", "beauty-web", "beauty-channel",
                "beauty-server", "shop-store-mybatis", "shop-base-auth"));
    }

    @Test
    void moduleGraphHasNoCycles() throws Exception {
        assertAcyclic(dependencies());
    }

    @Test
    void onlyServerConfiguresExecutablePackaging() throws Exception {
        for (String name : MODULES) {
            Element pom = read(reactorRoot().resolve(name).resolve("pom.xml"));
            List<Element> boot = children(child(child(pom, "build"), "plugins"), "plugin").stream()
                    .filter(p -> "spring-boot-maven-plugin".equals(value(p, "artifactId"))).toList();
            if ("beauty-server".equals(name)) {
                assertEquals(1, boot.size());
                assertEquals("ai.neargo.shop.beauty.server.BeautyApplication",
                        value(child(boot.getFirst(), "configuration"), "mainClass"));
                assertEquals("repackage", value(child(child(boot.getFirst(), "executions"), "execution"), "id"));
                assertEquals(List.of("repackage"), children(child(boot.getFirst(), "executions"), "execution")
                        .stream().flatMap(e -> children(child(e, "goals"), "goal").stream())
                        .map(Element::getTextContent).map(String::strip).toList());
            } else {
                assertTrue(boot.isEmpty(), name + " must remain a normal library jar");
            }
        }
    }

    @Test
    void thirdPartyVersionsStayInPlatformParent() throws Exception {
        for (String name : MODULES) {
            Element pom = read(reactorRoot().resolve(name).resolve("pom.xml"));
            assertTrue(children(child(child(pom, "dependencyManagement"), "dependencies"), "dependency").isEmpty());
            for (Element dependency : children(child(pom, "dependencies"), "dependency")) {
                String version = value(dependency, "version");
                if ("ai.neargo.shop".equals(value(dependency, "groupId"))) {
                    String expected = "svc-client".equals(value(dependency, "artifactId"))
                            ? "" : "${project.version}";
                    assertEquals(expected, version, value(dependency, "artifactId"));
                } else {
                    assertEquals("", version, value(dependency, "artifactId") + " pins a third-party version");
                }
            }
        }
    }

    /**
     * 美业只连行业库（清单 M1）：生产代码不得引用交易句柄。交易事实一律经宿主端口（结账、履约、手工单准入）产生；
     * 写交易表要先改这条规则并说明为什么。
     */
    @Test
    void productionCodeNeverUsesTheTradeHandle() throws Exception {
        Pattern trade = Pattern.compile("\\bTRADE_(TX_MANAGER|DATA_SOURCE|SQL_SESSION_FACTORY)\\b|\\bTradeTableMapper\\b"
                + "|beautyTradeSqlSessionTemplate");
        List<String> hits = new ArrayList<>();
        for (String name : MODULES) {
            Path main = reactorRoot().resolve(name).resolve("src/main/java");
            if (!Files.isDirectory(main)) continue;
            try (var files = Files.walk(main)) {
                for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                    var lines = Files.readAllLines(file);
                    for (int i = 0; i < lines.size(); i++)
                        if (trade.matcher(lines.get(i)).find())
                            hits.add(reactorRoot().relativize(file) + ":" + (i + 1) + "  " + lines.get(i).strip());
                }
            }
        }
        assertTrue(hits.isEmpty(), "beauty must not use the trade handle:\n" + String.join("\n", hits));
    }

    /**
     * 商品、订单、收款、履约、库存都是零售的，美业只经白名单里的端口用（TDD-美业与零售隔离 §0、§1.1）。
     * 独立部署的远程协议 {@code XxxInternalApi} 跟着它的 {@code XxxPort} 走。
     */
    @Test
    void productionCodeUsesOnlyWhitelistedRetailPorts() throws Exception {
        List<String> hits = new ArrayList<>();
        for (String name : MODULES) {
            Path main = reactorRoot().resolve(name).resolve("src/main/java");
            if (!Files.isDirectory(main)) continue;
            try (var files = Files.walk(main)) {
                for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                    var lines = Files.readAllLines(file);
                    for (int i = 0; i < lines.size(); i++)
                        for (String type : retailTypesOutsideWhitelist(lines.get(i)))
                            hits.add(reactorRoot().relativize(file) + ":" + (i + 1) + "  " + type);
                }
            }
        }
        assertTrue(hits.isEmpty(), "beauty may only use the whitelisted retail ports:\n" + String.join("\n", hits));
    }

    @Test
    void negativeFixtureRejectsRetailTypesOutsideWhitelist() {
        assertEquals(List.of("trade.CheckoutPort"),
                retailTypesOutsideWhitelist("import ai.neargo.shop.spi.trade.CheckoutPort.CheckoutQuote;"));
        assertEquals(List.of("trade.*"), retailTypesOutsideWhitelist("import ai.neargo.shop.spi.trade.*;"));
        assertEquals(List.of("trade.CheckoutInternalApi"),
                retailTypesOutsideWhitelist("import ai.neargo.shop.spi.trade.CheckoutInternalApi;"));
        assertEquals(List.of(),
                retailTypesOutsideWhitelist("import ai.neargo.shop.spi.product.ServiceDefinitionInternalApi;"));
    }

    private static List<String> retailTypesOutsideWhitelist(String line) {
        return Pattern.compile("ai\\.neargo\\.shop\\.spi\\.((?:trade|product|inventory)\\.(?:\\w+|\\*))").matcher(line)
                .results().map(m -> m.group(1))
                .filter(type -> !RETAIL_PORTS.contains(type.replaceFirst("InternalApi$", "Port"))).toList();
    }

    /** 租户号只写在 {@code BeautyTenant} 一处（TDD-美业预约收口行业库 §2.11）。 */
    @Test
    void tenantLiteralLivesOnlyInBeautyTenant() throws Exception {
        Pattern literal = Pattern.compile("[\"']MAIN[\"']");
        List<String> hits = new ArrayList<>();
        for (String name : MODULES) {
            Path main = reactorRoot().resolve(name).resolve("src/main/java");
            if (!Files.isDirectory(main)) continue;
            try (var files = Files.walk(main)) {
                for (Path file : files.filter(f -> f.toString().endsWith(".java")
                        && !f.getFileName().toString().equals("BeautyTenant.java")).toList()) {
                    var lines = Files.readAllLines(file);
                    for (int i = 0; i < lines.size(); i++)
                        if (literal.matcher(lines.get(i)).find())
                            hits.add(reactorRoot().relativize(file) + ":" + (i + 1) + "  " + lines.get(i).strip());
                }
            }
        }
        assertTrue(hits.isEmpty(), "use BeautyTenant.NO instead of the literal tenant:\n" + String.join("\n", hits));
    }

    /** 美业自有表与占用表的状态、阶段取值只写在实体常量上，代码与注解 SQL 都引用常量（用户 2026-11-27 定）。 */
    @Test
    void statusLiteralsLiveOnlyOnEntityConstants() throws Exception {
        List<String> hits = new ArrayList<>();
        Path main = reactorRoot().resolve("beauty-core/src/main/java");
        try (var files = Files.walk(main)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")
                    && !f.getParent().getFileName().toString().equals("entity")).toList()) {
                String source = Files.readString(file);
                for (var hit : statusLiterals(source))
                    hits.add(reactorRoot().relativize(file) + ":" + source.substring(0, hit.start()).lines().count()
                            + "  " + hit.group().strip());
            }
        }
        assertTrue(hits.isEmpty(), "use the constant on the owning entity:\n" + String.join("\n", hits));
    }

    @Test
    void negativeFixtureRejectsStatusLiterals() {
        for (String bad : List.of("AND w.status='OPEN'", "s.status NOT IN ('DONE','SKIPPED')", "#{targetStatus}='VOIDED'",
                "phase = 'RECEIVED'", "root.setStatus(\"OPEN\")", "op.setPhase(\"SUCCEEDED\")",
                "\"CONFIRMED\".equals(root.getStatus())", "\"HELD\".equals(unit.bookingStatus())",
                "root.setStatus(late ? \"NO_SHOW\" : \"CANCELLED\")", ".eq(BtyStorePolicy::getStatus, \"ACTIVE\")"))
            assertFalse(statusLiterals(bad).isEmpty(), bad);
        for (String good : List.of("s.action='OPEN'", "\"CANCEL\".equals(action)", "root.setStatus(BtyWorkOrder.OPEN)",
                "w.status IN (${@x.BtyWorkOrder@WORKING_SQL})", "\"ACTIVE\".equals(store.status())"))
            assertTrue(statusLiterals(good).isEmpty(), good);
    }

    /** 门店、商品、人员的状态是平台事实（{@code store.status()} 等），不归这条管。 */
    private static List<java.util.regex.MatchResult> statusLiterals(String source) {
        String word = "[\"'][A-Z][A-Z_]+[\"']";
        Pattern literal = Pattern.compile(
                "(?:\\b(?:status|phase|trade_state)|#\\{(?:target|expected)?(?:Status|status)\\})\\s*(?:=|<>|(?:NOT\\s+)?IN\\s*\\()\\s*" + word
                + "|\\.set(?:Status|Phase|TradeState)\\((?!\\w+\\.[A-Z_]+\\))[^;]*?(?:\\(|\\?|:)?\\s*(?<!equals\\()" + word + "(?!\\.equals)[^;]*;?"
                + "|" + word + "\\s*\\.equals\\(\\w+\\.(?:get(?:Status|Phase|TradeState)|bookingStatus)\\("
                + "|::get(?:Status|Phase|TradeState),\\s*" + word);
        return literal.matcher(source).results().toList();
    }

    @Test
    void negativeFixtureRejectsBusinessImplementation() {
        assertThrows(AssertionError.class,
                () -> assertNoImplementations(Map.of("beauty-core", Set.of("shop-core"))));
    }

    @Test
    void negativeFixtureRejectsTransitiveWebCoupling() {
        Map<String, Set<String>> graph = Map.of(
                "beauty-web", Set.of("beauty-channel"), "beauty-channel", Set.of("beauty-core"));
        assertThrows(AssertionError.class, () -> assertUnreachable(graph, "beauty-web", Set.of("beauty-core")));
    }

    @Test
    void negativeFixtureRejectsTransitiveChannelCoupling() {
        Map<String, Set<String>> graph = Map.of(
                "beauty-channel", Set.of("beauty-api"), "beauty-api", Set.of("beauty-web"));
        assertThrows(AssertionError.class, () -> assertUnreachable(graph, "beauty-channel", Set.of("beauty-web")));
    }

    @Test
    void negativeFixtureRejectsCycles() {
        assertThrows(AssertionError.class, () -> assertAcyclic(Map.of(
                "beauty-api", Set.of("beauty-channel"), "beauty-channel", Set.of("beauty-api"))));
    }

    @Test
    void runtimeClasspathHasNoRetailOrInventoryImplementations() {
        ClassLoader loader = getClass().getClassLoader();
        for (String type : List.of(
                "ai/neargo/shop/trade/service/OrderService.class",
                "ai/neargo/shop/inventory/service/ReservationService.class",
                "ai/neargo/shop/pay/SettleService.class")) {
            assertEquals(null, loader.getResource(type), type + " leaked into beauty runtime");
        }
    }

    private static Path reactorRoot() {
        return Path.of(System.getProperty("beauty.reactor.root")).toAbsolutePath().normalize();
    }

    private static void assertPlatformParent(Element pom, Path module) throws Exception {
        Element parent = child(pom, "parent");
        assertEquals("ai.neargo.shop", value(parent, "groupId"));
        assertEquals("shop-parent", value(parent, "artifactId"));
        // #66（1f8c33796）：父 POM 取自本次检出的 backend/pom.xml（与餐饮一致），不取仓库里不知哪个分支留下的旧构件
        Path backendPom = reactorRoot().resolve("../../backend/pom.xml").normalize();
        assertEquals(backendPom, module.resolve(value(parent, "relativePath")).normalize(),
                "platform parent resolves from this checkout's backend/pom.xml");
        assertEquals("0.1.0-SNAPSHOT", value(parent, "version"));
    }

    private static Map<String, Set<String>> dependencies() throws Exception {
        Map<String, Set<String>> result = new LinkedHashMap<>();
        for (String name : MODULES) {
            Set<String> dependencies = new HashSet<>();
            Element pom = read(reactorRoot().resolve(name).resolve("pom.xml"));
            for (Element dependency : children(child(pom, "dependencies"), "dependency")) {
                if (!"test".equals(value(dependency, "scope"))) {
                    dependencies.add(value(dependency, "artifactId"));
                }
            }
            result.put(name, dependencies);
        }
        return result;
    }

    private static void assertNoImplementations(Map<String, Set<String>> graph) {
        graph.forEach((name, dependencies) -> {
            for (String forbidden : FORBIDDEN_IMPLEMENTATIONS) {
                assertUnreachable(graph, name, Set.of(forbidden));
            }
        });
    }

    private static void assertUnreachable(Map<String, Set<String>> graph, String start, Set<String> forbidden) {
        Set<String> reachable = new HashSet<>();
        collect(graph, start, reachable);
        for (String name : forbidden) {
            assertFalse(reachable.contains(name), start + " depends on forbidden " + name);
        }
    }

    private static void collect(Map<String, Set<String>> graph, String name, Set<String> visited) {
        for (String dependency : graph.getOrDefault(name, Set.of())) {
            if (visited.add(dependency)) {
                collect(graph, dependency, visited);
            }
        }
    }

    private static void assertAcyclic(Map<String, Set<String>> graph) {
        for (String name : graph.keySet()) {
            assertUnreachable(graph, name, Set.of(name));
        }
    }

    private static Element read(Path file) throws Exception {
        assertTrue(Files.isRegularFile(file), "missing beauty POM: " + file);
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        return factory.newDocumentBuilder().parse(file.toFile()).getDocumentElement();
    }

    private static Element child(Element parent, String name) {
        List<Element> elements = children(parent, name);
        return elements.isEmpty() ? null : elements.getFirst();
    }

    private static List<Element> children(Element parent, String name) {
        List<Element> result = new ArrayList<>();
        if (parent != null) {
            for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (node instanceof Element element && name.equals(element.getTagName())) {
                    result.add(element);
                }
            }
        }
        return result;
    }

    private static String value(Element parent, String name) {
        Element element = child(parent, name);
        return element == null ? "" : element.getTextContent().strip();
    }
}
