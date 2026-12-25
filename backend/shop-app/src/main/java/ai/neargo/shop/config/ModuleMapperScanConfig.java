package ai.neargo.shop.config;

import ai.neargo.shop.common.config.MemberMarketingSqlMapper;
import ai.neargo.shop.common.config.CommonTableMapper;
import ai.neargo.shop.common.config.MediaTableMapper;
import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.common.config.RiskTableMapper;
import ai.neargo.shop.common.config.JobTableMapper;
import ai.neargo.shop.common.config.ModuleDataSourceRegistrar;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.PlatformJdbcConfiguration;
import ai.neargo.shop.common.config.PlatformSqlMapper;
import ai.neargo.shop.common.config.PlatformTableMapper;
import ai.neargo.shop.common.config.TradeSqlMapper;
import ai.neargo.shop.common.config.TradeTableMapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * 可选数据源的模块各自的 Mapper 扫描（ADR-066）。
 *
 * <p>两头夹，和进销存、支付同一个道理：{@link MybatisPlusConfig} 的全局扫描把这两个包排除，
 * 这里按包绑到模块自己的工厂句柄。少任何一头，Mapper 都会落回主库工厂 ——
 * 模块没绑定数据源时看不出任何区别，绑定那天才表现为「表不存在」。
 *
 * <p>发票模块可以不打进包（{@code -Dinvoice.exclude}），扫描一个不存在的包不会报错。
 */
@Configuration(proxyBeanMethods = false)
@Import({ModuleDataSourceRegistrar.class, PlatformJdbcConfiguration.class})
@MapperScan(basePackages = "ai.neargo.shop.invoice.mapper", markerInterface = BaseMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.INVOICE_SQL_SESSION_FACTORY)
// 打印：旧包 printing 与按设计表生成的 print.core（gen-print-entities.py）同绑打印句柄
@MapperScan(basePackages = {"ai.neargo.shop.printing", "ai.neargo.shop.print.core"}, markerInterface = BaseMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.PRINT_SQL_SESSION_FACTORY)
// 通知整包在服务库（TDD-通知与基础能力换句柄 N1）；全局扫描按包排除
@MapperScan(basePackages = "ai.neargo.shop.message.mapper", markerInterface = BaseMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.NOTIFICATION_SQL_SESSION_FACTORY)
// 物流整包（运单、轨迹、承运商编码）在服务库（TDD-订单售后与收款商户读对库）；全局扫描按包排除
@MapperScan(basePackages = "ai.neargo.shop.logistics.mapper", markerInterface = BaseMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.LOGISTICS_SQL_SESSION_FACTORY)
// 实时通知收件箱 rt_inbox 同在服务库（TDD-实时通知模块SSE §2.5）
@MapperScan(basePackages = "ai.neargo.shop.realtime.core.mapper", markerInterface = BaseMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.NOTIFICATION_SQL_SESSION_FACTORY)
// C 端账号包里只有账号、凭证、人档、小程序会话四个 Mapper 的表在平台基础库，按标记收；
// 同包的门店收藏在会员营销库，也按标记收（见下面会员营销那条）；收货地址（门店交易库）、测试身份等仍由全局扫描绑主库。
// 会话与登录日志不走 Mapper，见 LoginAuditConfig#authJdbcClient
@MapperScan(basePackages = "ai.neargo.shop.user", markerInterface = PlatformTableMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.PLATFORM_SQL_SESSION_FACTORY)
// 商户域里表在平台基础库的 Mapper：按标记收，不按包（同一个包里还有别的库的 Mapper）
@MapperScan(basePackages = "ai.neargo.shop.merchant.mapper", markerInterface = PlatformTableMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.PLATFORM_SQL_SESSION_FACTORY)
@MapperScan(basePackages = "ai.neargo.shop.merchant.mapper", markerInterface = PlatformSqlMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.PLATFORM_SQL_SESSION_FACTORY)
// 运营账号（新库 ops_staff）在平台基础库；同包其余 Mapper（版本、行业、审计等）的表不在平台库，仍由全局扫描绑主库
// 会员码票据（auth_ticket）在平台基础库；member.mapper 其余 Mapper 在会员营销库，按标记区分
@MapperScan(basePackages = {"ai.neargo.shop.platform.mapper", "ai.neargo.shop.member.mapper"}, markerInterface = PlatformTableMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.PLATFORM_SQL_SESSION_FACTORY)
// 门店交易库的 Mapper（ADR-068）：按标记收，不按包。交易相关的几个包里混着别的库的表，
// 「先留原表」的也留在主库，见 docs/technical/零售域-旧表新表对照.md
@MapperScan(basePackages = {"ai.neargo.shop.trade", "ai.neargo.shop.product", "ai.neargo.shop.fulfillment",
        "ai.neargo.shop.community", "ai.neargo.shop.promotion.mapper", "ai.neargo.shop.merchant.mapper"},
        markerInterface = TradeTableMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.TRADE_SQL_SESSION_FACTORY)
@MapperScan(basePackages = {"ai.neargo.shop.trade.order.mapper", "ai.neargo.shop.trade.mapper"},
        markerInterface = TradeSqlMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.TRADE_SQL_SESSION_FACTORY)
// 商品领域（TDD-商品领域迁到门店交易库）：表在门店交易库的收到商品句柄（部署时与交易句柄绑同一个数据源名）；
// 评价、专题、收藏的表在会员营销库，收到会员营销句柄
// 商户模块里门店经营类目的特例 SQL（prd_store_category，商品句柄）也按这个标记收
@MapperScan(basePackages = {"ai.neargo.shop.product", "ai.neargo.shop.merchant.mapper"}, markerInterface = ProductTableMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.PRODUCT_SQL_SESSION_FACTORY)
@MapperScan(basePackages = {"ai.neargo.shop.product", "ai.neargo.shop.promotion.mapper", "ai.neargo.shop.member.mapper",
        "ai.neargo.shop.user.mapper", "ai.neargo.shop.storedvalue.mapper"},
        markerInterface = MemberMarketingTableMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.MEMBER_MARKETING_SQL_SESSION_FACTORY)
// 会员营销库里不继承 BaseMapper 的注解 SQL Mapper（活动链的 CAS / 记账更新），与上面同库
@MapperScan(basePackages = {"ai.neargo.shop.promotion.mapper", "ai.neargo.shop.member.mapper",
        "ai.neargo.shop.storedvalue.mapper"},
        markerInterface = MemberMarketingSqlMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.MEMBER_MARKETING_SQL_SESSION_FACTORY)
// 基础能力库的 Mapper（TDD-基础能力库对齐 2a）：按标记收。先是权限，其余公共能力收敛后同样打标记
@MapperScan(basePackages = {"ai.neargo.shop.platform", "ai.neargo.shop.event"}, markerInterface = CommonTableMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.COMMON_SQL_SESSION_FACTORY)
// 服务库的风控模块（违禁词，TDD-违禁词换到服务库；风险事件、信号、黑名单、规则）：按标记收
@MapperScan(basePackages = {"ai.neargo.shop.platform.mapper", "ai.neargo.shop.risk.mapper"}, markerInterface = RiskTableMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.RISK_SQL_SESSION_FACTORY)
// 服务库的图片记账（TDD-图片记账换到服务库）：按标记收；同包的回收批次仍在主库
@MapperScan(basePackages = "ai.neargo.shop.media", markerInterface = MediaTableMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.MEDIA_SQL_SESSION_FACTORY)
// 任务库 n_job 的任务游标（Pocket《05》第十五节 R6）：按标记收
@MapperScan(basePackages = "ai.neargo.shop.job", markerInterface = JobTableMapper.class,
        sqlSessionFactoryRef = ModuleDataSources.JOB_SQL_SESSION_FACTORY)
public class ModuleMapperScanConfig {
}
