package ai.neargo.shop.config;

import ai.neargo.shop.common.config.MemberMarketingSqlMapper;
import ai.neargo.shop.common.config.CommonTableMapper;
import ai.neargo.shop.common.config.RiskTableMapper;
import ai.neargo.shop.common.config.JobTableMapper;
import ai.neargo.shop.common.config.MediaTableMapper;
import ai.neargo.shop.common.config.PayMerchantTableMapper;
import ai.neargo.shop.common.config.PlatformSqlMapper;
import ai.neargo.shop.common.config.PlatformTableMapper;
import ai.neargo.shop.common.config.PrimaryPersistenceConfiguration;
import ai.neargo.shop.common.config.IndustryTableMapper;
import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.common.config.TradeSqlMapper;
import ai.neargo.shop.common.config.TradeTableMapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;

/**
 * MyBatis-Plus 装配：**数据权限 → 分页 → 乐观锁**，顺序不能换。
 *
 * <p>数据权限必须在分页之前：分页拦截器会把 SQL 改写成 count + limit 两条，
 * 排在它后面的数据权限只会作用到其中一条，于是 count 是全量、列表是过滤后的
 * —— 表现为「总数 100 条但只能翻 3 页」，且不报错。
 */
@Configuration
@Import({PrimaryPersistenceConfiguration.class, ModuleMapperScanConfig.class, StoreMapperScanConfig.class})
/*
 * ⚠️ **进销存的 Mapper 必须排除在外**。
 *
 * 这个扫描是按 `ai.neargo.shop` 全包扫的，而 `ai.neargo.shop.inventory` 走的是
 * **另一个数据源**（见 InventoryDataSourceConfig）。不排除的话，inv_* 的 Mapper 会被
 * 注册到平台的 SqlSessionFactory 上 —— 于是查 inv_stock_balance 打到 ai_shop 库，
 * 报的是「表不存在」，而排查方向会指向迁移没跑，不会指向数据源接错。
 *
 * 两头夹：这里排除，那边按 inventory.mapper 包显式绑到 invSqlSessionFactory。
 * 少任何一头都只在跑到那一行时才炸。
 *
 * 2026-10-29 起进销存的 Mapper 已搬进独立服务（ai.neargo.inventory.domain.mapper，ADR-046），
 * 不在本扫描根之下，天然够不着；下面排除规则里的 inventory 留给 ai-shop 侧的适配包
 * （ai.neargo.shop.inventory），防止将来有人在那里放 Mapper。
 */
@MapperScan(basePackages = "ai.neargo.shop",
        markerInterface = com.baomidou.mybatisplus.core.mapper.BaseMapper.class,
        // **工厂点名**：两个 SqlSessionFactory 并存时，不点名就按类型挑，
        // 挑到进销存那个（刻意不装拦截器）的表现是运行到某一行才炸。
        // 见 PlatformDataSourceConfig 的类注释。
        sqlSessionFactoryRef = "sqlSessionFactory",
        /*
         * 业务域需要显式管理扫描，所以从全局扫描里排除：
         *   inventory —— 另一个库（InventoryDataSourceConfig）
         *   pay       —— 同一个库但**独立的事务管理器**（PayDataSourceConfig），
         *                目的是让跨域事务在物理上写不出来
         *
         *   commerce  —— 渠道模块只由自身 enabled 条件注册，不随全局 Mapper 扫描提前装配。
         *
         *   food      —— 与商品订单共主库，但只允许由餐饮 enabled 条件配置注册，
         *                防止关闭餐饮时全局扫描提前装入 Mapper。
         *
         *   beauty    —— 与商品订单共主库，由美业条件配置及结构校验后注册。
         *
         *   invoice / printing —— 可在配置里选数据源的模块（ADR-066），由
         *                ModuleMapperScanConfig 绑到各自的句柄；不配时句柄就是主库工厂。
         *
         * 漏掉哪一个，那个域的 Mapper 都会被注册到平台工厂上。
         * inventory 漏了会报「表不存在」；**pay 漏了什么都不会报** ——
         * 库是同一个，查询照常能跑，只是事务隔离静默失效，
         * 而那要等拆库那天才炸。
         */
        excludeFilters = {@ComponentScan.Filter(
                type = FilterType.REGEX,
                pattern = "ai\\.neargo\\.shop\\.(inventory|pay|food|commerce|beauty|invoice|printing|print\\.core|message|realtime|logistics)\\..*"),
                // 表在平台基础库的 Mapper 按标记排除（它们和别的库的 Mapper 混在同一个包里），
                // 由 ModuleMapperScanConfig 按同一个标记收到平台句柄上
                @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = PlatformTableMapper.class),
                // 门店交易库的同理（ADR-068）
                @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = TradeTableMapper.class),
                // 基础能力库的同理：由 ModuleMapperScanConfig 收到 common 句柄上
                @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = CommonTableMapper.class),
                // 服务库风控模块的同理：由 ModuleMapperScanConfig 收到 risk 句柄上
                @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = RiskTableMapper.class),
                // 服务库图片记账的同理：由 ModuleMapperScanConfig 收到 media 句柄上
                @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = MediaTableMapper.class),
                // 任务库的同理：由 ModuleMapperScanConfig 收到 job 句柄上
                @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = JobTableMapper.class),
                // 行业库的同理：由各行业插件的持久化配置收到行业句柄上
                @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = IndustryTableMapper.class),

                // 标记接口本身也继承 BaseMapper、又在本扫描根之下：不排除的话它自己会被注册成一个 Mapper。
                // 支付商户库的那个标记由 PayDataSourceConfig 收取，这里只负责不把它扫进来
                @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = PayMerchantTableMapper.class),
                @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = ProductTableMapper.class),
                @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = MemberMarketingTableMapper.class)})
/*
 * 第二个 @MapperScan：**不继承 BaseMapper 的 Mapper**。
 *
 * 上面那个用 markerInterface 限定只扫 BaseMapper 的子接口 —— 这是对的，
 * 它挡住了把随便一个接口当 Mapper 注册。但归档那种**不绑单一实体**的
 * Mapper（ai.neargo.shop.archive.ArchiveMapper，表名由调用方给）没法继承 BaseMapper，
 * 于是会被漏掉，表现是启动时 NoSuchBeanDefinitionException —— 编译期一点征兆都没有。
 *
 * 按 @Mapper 注解扫，范围收在 archive 包内：不放开到全局，
 * 免得又把「谁都能当 Mapper」这条口子开回来。
 */
@MapperScan(basePackages = {"ai.neargo.shop.archive", "ai.neargo.shop.media",
        // ReachMatchMapper（ADR-034）：可见范围的命中查询跨 mch_service_area 与 mch_service_area_cell
        // 两张表，绑不到单一实体，与 ArchiveMapper 同一处境。这个包里其余 Mapper 都是 BaseMapper
        // 子接口，由上面那个 scan 收；按 @Mapper 注解扫只会收到真正标注了的那个。
        "ai.neargo.shop.merchant.mapper",
        // StatusCasMapper（订单状态机转换门）：四个聚合各一对读 / 条件写，跨四张表，绑不到单一实体
        "ai.neargo.shop.trade.order.mapper", "ai.neargo.shop.trade.mapper",
        // Unified activity CAS/accounting updates span resource tables, without a single BaseMapper entity.
        "ai.neargo.shop.promotion.mapper", "ai.neargo.shop.member.mapper", "ai.neargo.shop.paybridge.mapper",
        "ai.neargo.shop.invbridge.mapper"},
        annotationClass = org.apache.ibatis.annotations.Mapper.class,
        excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
                classes = {PlatformSqlMapper.class, TradeSqlMapper.class, MemberMarketingSqlMapper.class}),
        sqlSessionFactoryRef = "sqlSessionFactory")
public class MybatisPlusConfig {
}
