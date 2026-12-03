package ai.neargo.shop.platform.mapper;

import ai.neargo.shop.platform.entity.SysAppVersion;
import ai.neargo.shop.platform.entity.SysAuditLog;
import ai.neargo.shop.platform.entity.SysAuditRecord;
import ai.neargo.shop.platform.entity.SysChannelCategoryRule;
import ai.neargo.shop.platform.entity.SysIndustry;
import ai.neargo.shop.platform.entity.SysOpsStaff;
import ai.neargo.shop.platform.entity.MchEntityApply;
import ai.neargo.shop.common.config.CommonTableMapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/** platform 域的 Mapper 集合。 */
public final class PlatformMappers {

    private PlatformMappers() {
    }

    public interface StaffMapper extends ai.neargo.shop.common.config.PlatformTableMapper<SysOpsStaff> {
    }

    /** 违禁词：服务库风控模块（{@link ai.neargo.shop.common.config.RiskTableMapper}，未绑定时仍是主库） */
    public interface BannedWordMapper
            extends ai.neargo.shop.common.config.RiskTableMapper<ai.neargo.shop.platform.entity.SysBannedWord> {
    }

    /** 统一审计在基础能力库（TDD-通知与基础能力换句柄 C1） */
    public interface AuditLogMapper extends CommonTableMapper<SysAuditLog> {
    }

    /** 同一张表的设计结构（n_base，TDD-审计按设计表读写）；与 {@link AuditLogMapper} 二选一，看 shop.audit.table-shape */
    public interface AuditRecordMapper extends CommonTableMapper<SysAuditRecord> {
    }

    public interface MerchantApplyMapper extends BaseMapper<MchEntityApply> {
    }

    /** 端 × 品类 可售规则。审核被拒时运营当天改这张表，不用发版。 */
    public interface ChannelCategoryRuleMapper extends BaseMapper<SysChannelCategoryRule> {
    }

    /*
     * 通道与通道费率的 mapper 2026-09-01 搬到 pay-channel 了 ——
     * 通道属性是支付域的知识（见 TDD-支付域-核心边界与迁移任务 §A2）。
     */

    public interface IndustryMapper extends BaseMapper<SysIndustry> {
    }

    /** 地图地点缓存（一片一行，结果存 JSON）。 */
    public interface GeoPoiCacheMapper
            extends BaseMapper<ai.neargo.shop.platform.entity.GeoPoiCache> {
    }

    /** 商家主体类型注册表。 */
    public interface MerchantSubjectMapper
            extends BaseMapper<ai.neargo.shop.platform.entity.SysLegalForm> {
    }


    /** 平台可调参数（评分权重、快速退款阈值…）。 */
    /** 行政区划四级（44703 行，由 V31 灌入）。按 parent_code 逐级查，不整棵树捞。 */
    public interface RegionMapper extends BaseMapper<ai.neargo.shop.platform.entity.SysRegion> {
    }

    /** 设置 sys_setting 在基础能力库（TDD-通知与基础能力换句柄 C1） */
    public interface SettingMapper extends CommonTableMapper<ai.neargo.shop.platform.entity.SysSetting> {
    }

    /** App 版本策略（V638）。一个 App 一个平台一行。 */
    public interface AppVersionMapper extends BaseMapper<SysAppVersion> {
    }
}
