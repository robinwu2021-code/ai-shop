package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.config.ModuleDataSources;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 可选数据源的模块（ADR-066）里，每一处事务都必须点名本模块的事务管理器句柄。
 *
 * <p>和原支付域的事务管理器约定（2026-12-03 随内嵌支付删除）同一个道理：不点名用的是主库的事务管理器。
 * 模块没绑定数据源时句柄就是主库那一个，漏了也看不出区别；绑定之后，漏点名的方法
 * 写的是模块库、开的却是主库事务 —— 语句各自自动提交，出错不回滚，而且不报错。
 *
 * <p>扫两种写法：{@code @Transactional}，以及给 {@code TransactionTemplate} 注入管理器时的
 * {@code @Qualifier("transactionManager")}。事件表在主库，登记事件事务的那一处是有意的例外。
 */
class ModuleTxManagerConventionTest {

    private static final Path BACKEND = Paths.get(System.getProperty("user.dir")).getParent();

    /** 模块源码根 → 必须点名的常量。 */
    private static final Map<String, String> MODULE_SOURCES = Map.ofEntries(
            Map.entry("shop-core/src/main/java/ai/neargo/shop/user", "ModuleDataSources.PLATFORM_TX_MANAGER"),
            Map.entry("shop-merchant/src/main/java/ai/neargo/shop/merchant", "ModuleDataSources.PLATFORM_TX_MANAGER"),
            // 网关里 B 端登录与身份、换号注销、PIN 找回、门店换主体：读写的都是平台基础库的表
            Map.entry("shop-gateway/src/main/java/ai/neargo/shop/merchantbridge", "ModuleDataSources.PLATFORM_TX_MANAGER"),
            Map.entry("invoice/invoice-domain/src/main/java/ai/neargo/shop/invoice", "ModuleDataSources.INVOICE_TX_MANAGER"),
            Map.entry("print/print-core/src/main/java/ai/neargo/shop/printing", "ModuleDataSources.PRINT_TX_MANAGER"),
            Map.entry("shop-core/src/main/java/ai/neargo/shop/product", "ModuleDataSources.PRODUCT_TX_MANAGER"),
            Map.entry("shop-core/src/main/java/ai/neargo/shop/trade", "ModuleDataSources.TRADE_TX_MANAGER"),
            Map.entry("shop-core/src/main/java/ai/neargo/shop/fulfillment", "ModuleDataSources.TRADE_TX_MANAGER"),
            // 基础能力库的权限（运营端角色、功能点、接口资源）：TDD-基础能力库对齐 2a
            Map.entry("shop-core/src/main/java/ai/neargo/shop/platform/perm", "ModuleDataSources.COMMON_TX_MANAGER"),
            Map.entry("shop-gateway/src/main/java/ai/neargo/shop/gateway/iam", "ModuleDataSources.COMMON_TX_MANAGER"),
            // 通知（站内信、推送、订阅、渠道与模板）在服务库：TDD-通知与基础能力换句柄 N2
            Map.entry("shop-core/src/main/java/ai/neargo/shop/message", "ModuleDataSources.NOTIFICATION_TX_MANAGER"),
            // 风控事件、黑名单、规则在服务库
            Map.entry("shop-core/src/main/java/ai/neargo/shop/risk", "ModuleDataSources.RISK_TX_MANAGER"),
            // 物流在服务库：TDD-订单售后与收款商户读对库
            Map.entry("logistics/logistics-domain/src/main/java/ai/neargo/shop/logistics", "ModuleDataSources.LOGISTICS_TX_MANAGER"),
            // 设置 sys_setting 在基础能力库：TDD-通知与基础能力换句柄 C2
            Map.entry("shop-core/src/main/java/ai/neargo/shop/platform/impl/SettingServiceImpl.java",
                    "ModuleDataSources.COMMON_TX_MANAGER"));

    /** 发票提交后才写的主库事件（发件箱）的入口：这个包里用主库事务是本意。 */
    private static final String PRIMARY_PACKAGE = "/invoice/legacy/";

    /**
     * 商户域（shop-merchant）里表不在平台基础库的类：它们留在主库句柄上，等各自的库对齐时再接。
     * 这个模块的代码按表分属好几个库，所以这里用名单而不是目录来划界；新加的类默认算平台基础库的。
     * 最后两个是端口：它们要在调用方的事务里加锁，换库那一步要单独处理。
     */
    private static final java.util.Set<String> MERCHANT_NOT_PLATFORM = java.util.Set.of(
            // 门店交易库：门店分类 —— 点名商品句柄，见 MERCHANT_PRODUCT（资源、排班、预约已搬去美业行业库，B5）
            "StoreCategoryServiceImpl.java",
            // 预约时段 mch_appointment_slot：设计里没有去向，在下单事务里占用，先留主库
            "AppointmentSlotServiceImpl.java",
            // 支付商户库、账务结算库
            "PayoutAccountServiceImpl.java", "PayoutAccountApprovalSubject.java", "MerchantPaymentServiceImpl.java",
            "AdmissionServiceImpl.java", "DebtServiceImpl.java", "PayServiceApplicationStore.java",
            // 平台商城库、基础能力库
            "EntityPlanPurchaseServiceImpl.java", "PlanPaymentApprovalSubject.java", "AuthCodeAdminServiceImpl.java",
            "StoreOpeningApprovalSubject.java",
            "StoreDirectoryPortImpl.java", "StoreOwnershipWritePortImpl.java",
            // C 端账号包里：收货地址（门店交易库）、收藏（会员营销库）
            "AddressServiceImpl.java", "StoreFavoriteServiceImpl.java");

    /**
     * 商户域里表在门店交易库的类（资源、排班、预约占用、门店分类）：它们点名交易句柄（ADR-068），不是平台句柄。
     * 对平台基础库的人员、门店已改为读取校验、不再加锁（§2.4 T13，2026-11-28）；仍经主库事件表登记发布，换库前要拆（§2.4 T4）。
     */
    private static final java.util.Set<String> MERCHANT_TRADE = java.util.Set.of();

    /** 商户域里表在门店交易库、走商品句柄的类：门店经营类目 prd_store_category 用生成的 CatalogMappers（重构方案 S1） */
    private static final java.util.Set<String> MERCHANT_PRODUCT = java.util.Set.of("StoreCategoryServiceImpl.java");

    /**
     * 商品包（shop-core product）里表不在门店交易库、或换库前要先拆的类：留在主库句柄上。
     * 分档依据见 TDD-零售域对齐门店交易库 §6；新加的类默认算门店交易库的。
     */
    private static final java.util.Set<String> PRODUCT_NOT_TRADE = java.util.Set.of(
            // 会员营销库：评价、收藏、专题
            "ReviewServiceImpl.java", "GoodsFavoriteServiceImpl.java", "TopicServiceImpl.java",
            // 结账时在调用方（主库）事务里锁门店目录，并在同一事务里登记目录发布事件（TDD §2.4 T2、T4）
            "StoreSalesCatalogServiceImpl.java");

    /**
     * 交易包（shop-core trade）里留在主库句柄上的部分（路径片段）：积分这一轮不接（TDD-零售域对齐门店交易库 §2.11），
     * 开票申请归发票、序号段归基础能力库。新加的类默认算门店交易库的。
     * 订单打印事实（biz_print_fact）在交易库（Print M2 起走交易句柄），调用方都在交易事务里：不豁免 ——
     * 曾整包豁免，MANDATORY 没点名句柄，交易库单独成源的 .81 上门店单付清全部回滚（2026-12-11 C1）。
     */
    private static final java.util.Set<String> TRADE_NOT_TRADE = java.util.Set.of(
            "/shop/trade/order/points/",
            "/shop/trade/order/refund/service/impl/PointsRefundResourceServiceImpl.java",
            "/shop/trade/service/impl/InvoiceRequestServiceImpl.java",
            "/shop/trade/support/SeqSegmentSource.java",
            // 物流（运单、轨迹、承运商）归平台服务库；同类里只有运费模板那两个方法点名交易句柄
            "/shop/fulfillment/service/impl/LogisticsServiceImpl.java");

    /** 有意用主库事务管理器的地方：文件名 → 该行必须包含的片段。 */
    private static final Map<String, String> PRIMARY_ON_PURPOSE = Map.of(
            "PrintingConfiguration.java", "@Qualifier(\"transactionManager\") PlatformTransactionManager manager) {",
            // 预约命令：主库连接 + 带库名的 rsv_* 表，人员锁、防重回执与预约写在同一连接同一事务里原子提交
            // （TDD-零售域对齐门店交易库 §2.0「81 美业人员与预约资源读取兼容」；前提是主库与交易库同实例）
            "RsvCommandCompletion.java", "@Qualifier(\"transactionManager\") PlatformTransactionManager transactionManager,",
            "RsvResourceCreateStore.java", "@Qualifier(\"transactionManager\") PlatformTransactionManager manager,",
            "RsvCommandAcceptance.java", "public RsvCommandAcceptance(@Qualifier(\"transactionManager\") PlatformTransactionManager manager,");

    @Test
    @DisplayName("发票、打印、通知、设置、C 端账号、商户域、商品、交易、履约的事务必须点名本模块的事务管理器句柄")
    void module_transactions_name_their_own_manager() throws IOException {
        List<String> wrong = new ArrayList<>();
        int total = 0;
        for (var module : MODULE_SOURCES.entrySet()) {
            Path root = BACKEND.resolve(module.getKey());
            try (var files = Files.walk(root)) {
                for (Path file : files.filter(p -> p.toString().endsWith(".java"))
                        .filter(p -> !p.toString().contains(PRIMARY_PACKAGE))
                        .filter(p -> !((p.toString().contains("/shop/merchant/") || p.toString().contains("/shop/user/"))
                                && MERCHANT_NOT_PLATFORM.contains(p.getFileName().toString())
                                && !MERCHANT_TRADE.contains(p.getFileName().toString())))
                        .filter(p -> !(p.toString().contains("/shop/product/")
                                && PRODUCT_NOT_TRADE.contains(p.getFileName().toString())))
                        .filter(p -> TRADE_NOT_TRADE.stream().noneMatch(p.toString()::contains)).toList()) {
                    String[] lines = Files.readString(file, StandardCharsets.UTF_8).split("\n");
                    for (int i = 0; i < lines.length; i++) {
                        String line = lines[i].trim();
                        // 也认 `@Override @Transactional` 这种写在同一行的；注释里提到它不算
                        boolean declared = line.startsWith("@") && line.contains("@Transactional");
                        boolean injected = line.contains("@Qualifier(\"transactionManager\")");
                        if (!declared && !injected) {
                            continue;
                        }
                        total++;
                        String allowed = PRIMARY_ON_PURPOSE.get(file.getFileName().toString());
                        if (injected && allowed != null && line.contains(allowed)) {
                            continue;
                        }
                        boolean merchant = file.toString().contains("/shop/merchant/");
                        String name = file.getFileName().toString();
                        String required = merchant && MERCHANT_TRADE.contains(name) ? "ModuleDataSources.TRADE_TX_MANAGER"
                                : merchant && MERCHANT_PRODUCT.contains(name) ? "ModuleDataSources.PRODUCT_TX_MANAGER"
                                : module.getValue();
                        if (injected || !line.contains(required)) {
                            wrong.add(BACKEND.relativize(file) + ":" + (i + 1) + "  " + line);
                        }
                    }
                }
            }
        }
        assertThat(total).as("一处事务都没扫到 —— 目录改名了？那这一检已经失效").isPositive();
        assertThat(wrong).as("这些事务没有点名本模块的事务管理器句柄（见 ModuleDataSources）：\n  %s",
                String.join("\n  ", wrong)).isEmpty();
    }

    @Test
    @DisplayName("句柄常量与命名规则一致")
    void handle_constants_follow_the_naming_rule() {
        assertThat(ModuleDataSources.INVOICE_TX_MANAGER).isEqualTo(ModuleDataSources.txManager(ModuleDataSources.INVOICE));
        assertThat(ModuleDataSources.INVOICE_DATA_SOURCE).isEqualTo(ModuleDataSources.dataSource(ModuleDataSources.INVOICE));
        assertThat(ModuleDataSources.INVOICE_SQL_SESSION_FACTORY)
                .isEqualTo(ModuleDataSources.sqlSessionFactory(ModuleDataSources.INVOICE));
        assertThat(ModuleDataSources.PRINT_TX_MANAGER).isEqualTo(ModuleDataSources.txManager(ModuleDataSources.PRINT));
        assertThat(ModuleDataSources.PRINT_DATA_SOURCE).isEqualTo(ModuleDataSources.dataSource(ModuleDataSources.PRINT));
        assertThat(ModuleDataSources.PLATFORM_TX_MANAGER).isEqualTo(ModuleDataSources.txManager(ModuleDataSources.PLATFORM));
        assertThat(ModuleDataSources.PLATFORM_DATA_SOURCE)
                .isEqualTo(ModuleDataSources.dataSource(ModuleDataSources.PLATFORM));
        assertThat(ModuleDataSources.PLATFORM_SQL_SESSION_FACTORY)
                .isEqualTo(ModuleDataSources.sqlSessionFactory(ModuleDataSources.PLATFORM));
        assertThat(ModuleDataSources.TRADE_TX_MANAGER).isEqualTo(ModuleDataSources.txManager(ModuleDataSources.TRADE));
        assertThat(ModuleDataSources.TRADE_DATA_SOURCE).isEqualTo(ModuleDataSources.dataSource(ModuleDataSources.TRADE));
        assertThat(ModuleDataSources.TRADE_SQL_SESSION_FACTORY)
                .isEqualTo(ModuleDataSources.sqlSessionFactory(ModuleDataSources.TRADE));
        assertThat(ModuleDataSources.PRODUCT_TX_MANAGER).isEqualTo(ModuleDataSources.txManager(ModuleDataSources.PRODUCT));
        assertThat(ModuleDataSources.PRODUCT_DATA_SOURCE).isEqualTo(ModuleDataSources.dataSource(ModuleDataSources.PRODUCT));
        assertThat(ModuleDataSources.PRODUCT_SQL_SESSION_FACTORY)
                .isEqualTo(ModuleDataSources.sqlSessionFactory(ModuleDataSources.PRODUCT));
        assertThat(ModuleDataSources.INDUSTRY_TX_MANAGER)
                .isEqualTo(ModuleDataSources.txManager(ModuleDataSources.INDUSTRY));
        assertThat(ModuleDataSources.INDUSTRY_DATA_SOURCE)
                .isEqualTo(ModuleDataSources.dataSource(ModuleDataSources.INDUSTRY));
        assertThat(ModuleDataSources.INDUSTRY_SQL_SESSION_FACTORY)
                .isEqualTo(ModuleDataSources.sqlSessionFactory(ModuleDataSources.INDUSTRY));
        assertThat(ModuleDataSources.PRINT_SQL_SESSION_FACTORY)
                .isEqualTo(ModuleDataSources.sqlSessionFactory(ModuleDataSources.PRINT));
        assertThat(ModuleDataSources.NOTIFICATION_TX_MANAGER)
                .isEqualTo(ModuleDataSources.txManager(ModuleDataSources.NOTIFICATION));
        assertThat(ModuleDataSources.NOTIFICATION_DATA_SOURCE)
                .isEqualTo(ModuleDataSources.dataSource(ModuleDataSources.NOTIFICATION));
        assertThat(ModuleDataSources.NOTIFICATION_SQL_SESSION_FACTORY)
                .isEqualTo(ModuleDataSources.sqlSessionFactory(ModuleDataSources.NOTIFICATION));
        assertThat(ModuleDataSources.MODULES).contains(ModuleDataSources.NOTIFICATION);
        assertThat(ModuleDataSources.LOGISTICS_TX_MANAGER).isEqualTo(ModuleDataSources.txManager(ModuleDataSources.LOGISTICS));
        assertThat(ModuleDataSources.LOGISTICS_DATA_SOURCE).isEqualTo(ModuleDataSources.dataSource(ModuleDataSources.LOGISTICS));
        assertThat(ModuleDataSources.LOGISTICS_SQL_SESSION_FACTORY)
                .isEqualTo(ModuleDataSources.sqlSessionFactory(ModuleDataSources.LOGISTICS));
        assertThat(ModuleDataSources.MODULES).contains(ModuleDataSources.LOGISTICS);
        assertThat(ModuleDataSources.MEDIA_TX_MANAGER).isEqualTo(ModuleDataSources.txManager(ModuleDataSources.MEDIA));
        assertThat(ModuleDataSources.MEDIA_DATA_SOURCE)
                .isEqualTo(ModuleDataSources.dataSource(ModuleDataSources.MEDIA));
        assertThat(ModuleDataSources.MEDIA_SQL_SESSION_FACTORY)
                .isEqualTo(ModuleDataSources.sqlSessionFactory(ModuleDataSources.MEDIA));
        assertThat(ModuleDataSources.MODULES).contains(ModuleDataSources.MEDIA);
    }
}
