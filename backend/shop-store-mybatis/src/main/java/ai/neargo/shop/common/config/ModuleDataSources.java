package ai.neargo.shop.common.config;

import java.util.List;

/**
 * 可以在配置里选数据源的业务模块，以及它们的句柄叫什么（ADR-066）。
 *
 * <p>业务代码只认句柄，不认库：模块里的 Mapper 扫描点名 {@code <模块>SqlSessionFactory}，
 * 事务点名 {@code <模块>TxManager}。模块没有绑定数据源时，这三个名字是主库那三个 bean 的别名，
 * 行为与没有这套机制时一样。新模块要支持选库，在 {@link #MODULES} 里加一个名字。
 */
public final class ModuleDataSources {

    /** 发票模块（{@code ai.neargo.shop.invoice}）。 */
    public static final String INVOICE = "invoice";
    /** 打印模块（{@code ai.neargo.shop.printing}）。 */
    public static final String PRINT = "print";
    /**
     * n_base 上的模块：登录与账号、商户与门店、门店设置与设备、员工与权限。
     * 这几个模块同在一个库、互相之间有同事务的写，所以共用一个句柄，不各开一个。
     * <b>与 {@link #COMMON} 是同一个句柄</b>（TDD-n_base单句柄）：两者只绑一个，另一个跟随；绑到不同名字拒绝启动。
     */
    public static final String PLATFORM = "platform";
    /**
     * 支付商户库上的模块：支付开通与进件（支付商户、渠道商户号、开通的产品、进件）。
     * 主应用不再内嵌支付域，没绑定时不登记句柄 —— 见 {@link #unboundTarget}。
     */
    public static final String PAY_MERCHANT = "payMerchant";
    /**
     * 门店交易库上的交易模块：商品、门店目录与可售、收银与下单、订单与售后、履约、渠道、预约与资源。
     * 这些子模块同在一个库、下单等事务里互相写，共用一个句柄。哪些 Mapper 归它，看 {@link TradeTableMapper}。
     */
    public static final String TRADE = "trade";
    /**
     * 商品领域（{@code ai.neargo.shop.product}）：商品与 SKU、规格、类目、门店上架定价与库存、标准品、销售目录。
     * 表在门店交易库，与 {@link #TRADE} 同库；单列一个句柄是为了商品能先于交易对齐新表、先在测试里验证
     * （TDD-商品领域迁到门店交易库 §2.3）。<b>部署时必须与 {@link #TRADE} 绑到同一个数据源名</b>：
     * 下单、退款在同一个事务里锁商品库存，同名数据源共用连接池与事务管理器，原子性才保得住。
     * 哪些 Mapper 归它，看 {@link ProductTableMapper}。
     */
    public static final String PRODUCT = "product";
    /**
     * 行业库上的行业模块：餐饮的桌台、工位、出品单、厨显、人头权益、宴会、排队、寄存、服务交接，
     * 美业的服务执行，以及两个行业共用的门店经营策略、提成规则（ADR-068）。代码在行业插件里，
     * 各插件的持久化配置按 {@link IndustryTableMapper} 收到这个句柄上。
     */
    public static final String INDUSTRY = "industry";

    /**
     * n_base 上的公共能力：权限（运营端角色、功能点、接口资源）、审计、设置、发号、字典、审批、开放应用。
     * 哪些 Mapper 归它，看 {@link CommonTableMapper}。原为独立句柄（TDD-基础能力库对齐 Q2）；合库后与 {@link #PLATFORM}
     * 是同一个句柄（TDD-n_base单句柄），标记接口暂不合并。
     */
    public static final String COMMON = "common";

    /**
     * 服务库上的通知模块（{@code ai.neargo.shop.message}）：站内信、推送任务与令牌、订阅、渠道与模板、商家通知开关与收件地址
     * （TDD-通知与基础能力换句柄）。未绑定时指向主库。
     */
    public static final String NOTIFICATION = "notification";
    /**
     * 服务库上的风控模块：违禁词（设计表 {@code risk_banned_word}，旧表 {@code sys_banned_word}）。哪些 Mapper 归它，
     * 看 {@link RiskTableMapper}；表名按 {@code shop.risk.banned-word-table} 选（TDD-违禁词换到服务库）。未绑定时指向主库。
     */
    public static final String RISK = "risk";
    /**
     * 任务库 {@code n_job}：任务游标 {@code job_cursor}（公共端口 {@code JobCursorPort}，Pocket《05》第十五节 R6）。
     * 哪些 Mapper 归它，看 {@link JobTableMapper}。未绑定时指向主库。
     */
    public static final String JOB = "job";

    /**
     * 服务库上的物流模块（{@code ai.neargo.shop.logistics}）：运单、轨迹、承运商编码
     * （TDD-订单售后与收款商户读对库）。未绑定时指向主库。
     */
    public static final String LOGISTICS = "logistics";

    /**
     * 服务库上的图片记账 {@code file_media_asset}：上传、扫描、回收、凭证核对都读写它。哪些 Mapper 归它，看
     * {@link MediaTableMapper}。默认配置绑到 {@code service}；绑错库由 {@code MediaLedgerCheck} 在启动时拦下
     * （TDD-图片记账换到服务库）。
     */
    public static final String MEDIA = "media";

    /** 会员营销库的绑定键：主应用不连支付库，必须显式绑定。 */
    public static final String MEMBER_MARKETING_BINDING = "shop.modules.member-marketing.datasource";
    public static final String MEMBER_MARKETING = "memberMarketing";
    public static final String MEMBER_MARKETING_TX_MANAGER = "memberMarketingTxManager";
    public static final String MEMBER_MARKETING_DATA_SOURCE = "memberMarketingDataSource";
    public static final String MEMBER_MARKETING_SQL_SESSION_FACTORY = "memberMarketingSqlSessionFactory";

    public static final String INVOICE_TX_MANAGER = "invoiceTxManager";
    public static final String INVOICE_DATA_SOURCE = "invoiceDataSource";
    public static final String INVOICE_SQL_SESSION_FACTORY = "invoiceSqlSessionFactory";
    public static final String PRINT_TX_MANAGER = "printTxManager";
    public static final String PRINT_DATA_SOURCE = "printDataSource";
    public static final String PRINT_SQL_SESSION_FACTORY = "printSqlSessionFactory";
    public static final String PAY_MERCHANT_TX_MANAGER = "payMerchantTxManager";
    public static final String PAY_MERCHANT_DATA_SOURCE = "payMerchantDataSource";
    public static final String PAY_MERCHANT_SQL_SESSION_FACTORY = "payMerchantSqlSessionFactory";
    public static final String PLATFORM_TX_MANAGER = "platformTxManager";
    public static final String PLATFORM_DATA_SOURCE = "platformDataSource";
    public static final String PLATFORM_SQL_SESSION_FACTORY = "platformSqlSessionFactory";
    public static final String TRADE_TX_MANAGER = "tradeTxManager";
    public static final String TRADE_DATA_SOURCE = "tradeDataSource";
    public static final String TRADE_SQL_SESSION_FACTORY = "tradeSqlSessionFactory";
    public static final String PRODUCT_TX_MANAGER = "productTxManager";
    public static final String PRODUCT_DATA_SOURCE = "productDataSource";
    public static final String PRODUCT_SQL_SESSION_FACTORY = "productSqlSessionFactory";
    public static final String INDUSTRY_TX_MANAGER = "industryTxManager";
    public static final String INDUSTRY_DATA_SOURCE = "industryDataSource";
    public static final String INDUSTRY_SQL_SESSION_FACTORY = "industrySqlSessionFactory";
    public static final String COMMON_TX_MANAGER = "commonTxManager";
    public static final String COMMON_DATA_SOURCE = "commonDataSource";
    public static final String COMMON_SQL_SESSION_FACTORY = "commonSqlSessionFactory";
    public static final String NOTIFICATION_TX_MANAGER = "notificationTxManager";
    public static final String NOTIFICATION_DATA_SOURCE = "notificationDataSource";
    public static final String NOTIFICATION_SQL_SESSION_FACTORY = "notificationSqlSessionFactory";
    public static final String RISK_TX_MANAGER = "riskTxManager";
    public static final String RISK_DATA_SOURCE = "riskDataSource";
    public static final String RISK_SQL_SESSION_FACTORY = "riskSqlSessionFactory";
    public static final String JOB_TX_MANAGER = "jobTxManager";
    public static final String JOB_DATA_SOURCE = "jobDataSource";
    public static final String JOB_SQL_SESSION_FACTORY = "jobSqlSessionFactory";

    public static final String LOGISTICS_TX_MANAGER = "logisticsTxManager";
    public static final String LOGISTICS_DATA_SOURCE = "logisticsDataSource";
    public static final String LOGISTICS_SQL_SESSION_FACTORY = "logisticsSqlSessionFactory";

    public static final String MEDIA_TX_MANAGER = "mediaTxManager";
    public static final String MEDIA_DATA_SOURCE = "mediaDataSource";
    public static final String MEDIA_SQL_SESSION_FACTORY = "mediaSqlSessionFactory";

    /** 守卫测试也读这份清单；常量名与这里的规则对不上会在那里变红。 */
    public static final List<String> MODULES = List.of(
            INVOICE, PRINT, PLATFORM, PAY_MERCHANT, TRADE, PRODUCT, INDUSTRY, COMMON, MEMBER_MARKETING, NOTIFICATION,
            RISK, JOB, LOGISTICS, MEDIA);

    /**
     * 旧库名单（用户 2026-11-27：业务不再访问旧库）。具名数据源的地址指向这些库就拒绝启动，
     * 防部署时把新库连接误填成旧库。过渡库 {@code n_trade_v2}、{@code n_trade_retail} 的交易数据不迁移、
     * 旧库设置从代码里清掉（用户 2026-12-03，TDD-交易域旧库配置清理 C3），也在名单里。名单不能靠配置覆盖。
     */
    public static final List<String> LEGACY_DATABASES = List.of(
            "ai_shop", "ai_shop_ume", "ai_shop_ume_inv", "ai_shop_inv", "ai_shop_ume_rehearsal",
            "n_trade_v2", "n_trade_retail");

    private ModuleDataSources() {
    }

    /**
     * 模块没有绑定数据源时，句柄指向谁：{数据源, 工厂, 事务管理器} 三个 bean 名。
     *
     * <p>绝大多数模块是主库。从支付域分出来的两个模块（会员营销、支付商户）返回 {@code null}：
     * 主应用不再内嵌支付域、不连支付库（TDD-主应用只用独立支付服务，用户 2026-12-03），它们没有可以回落的地方。
     * 由注册器决定 —— 会员营销拒绝启动（必须显式绑库），支付商户不登记句柄。
     * 不回落到主库：那会让会员营销静默读写主库里的同名表。
     */
    public static String[] unboundTarget(String module) {
        if (PAY_MERCHANT.equals(module) || MEMBER_MARKETING.equals(module)) {
            return null;
        }
        return new String[] {"dataSource", "sqlSessionFactory", "transactionManager"};
    }

    public static String dataSource(String name) {
        return name + "DataSource";
    }

    public static String sqlSessionFactory(String name) {
        return name + "SqlSessionFactory";
    }

    public static String txManager(String name) {
        return name + "TxManager";
    }
}
