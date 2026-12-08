package ai.neargo.shop.print.core.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import ai.neargo.shop.print.core.persistence.entity.PrnPrinter;
import ai.neargo.shop.print.core.persistence.entity.PrnAgent;
import ai.neargo.shop.print.core.persistence.entity.PrnTemplateCatalog;
import ai.neargo.shop.print.core.persistence.entity.PrnRouteCatalog;
import ai.neargo.shop.print.core.persistence.entity.PrnRouteRule;
import ai.neargo.shop.print.core.persistence.entity.PrnScenePolicy;
import ai.neargo.shop.print.core.persistence.entity.PrnRequest;
import ai.neargo.shop.print.core.persistence.entity.PrnBatch;
import ai.neargo.shop.print.core.persistence.entity.PrnJob;
import ai.neargo.shop.print.core.persistence.entity.PrnAttempt;
import ai.neargo.shop.print.core.persistence.entity.PrnDeviceLog;

/**
 * 打印模块的表（平台服务库 n_service）：一表一个 Mapper。类名避开旧包的 PrintMappers，迁移期两套并存不撞 Bean 名。
 *
 * <p>由打印句柄（{@code ModuleDataSources.PRINT_SQL_SESSION_FACTORY}）按包扫描绑定。
 * 由 {@code backend/scripts/gen-print-entities.py} 从设计 DDL 生成，不要手改；条件更新另写在服务里的 Wrapper 或单独的 SQL Mapper。
 */
public final class PrnTableMappers {

    private PrnTableMappers() {
    }

    /** {@code prn_printer} */
    public interface PrinterMapper extends BaseMapper<PrnPrinter> {
    }

    /** {@code prn_agent} */
    public interface AgentMapper extends BaseMapper<PrnAgent> {
    }

    /** {@code prn_template_catalog} */
    public interface TemplateCatalogMapper extends BaseMapper<PrnTemplateCatalog> {
    }

    /** {@code prn_route_catalog} */
    public interface RouteCatalogMapper extends BaseMapper<PrnRouteCatalog> {
    }

    /** {@code prn_route_rule} */
    public interface RouteRuleMapper extends BaseMapper<PrnRouteRule> {
    }

    /** {@code prn_scene_policy} */
    public interface ScenePolicyMapper extends BaseMapper<PrnScenePolicy> {
    }

    /** {@code prn_request} */
    public interface RequestMapper extends BaseMapper<PrnRequest> {
    }

    /** {@code prn_batch} */
    public interface BatchMapper extends BaseMapper<PrnBatch> {
    }

    /** {@code prn_job} */
    public interface JobMapper extends BaseMapper<PrnJob> {
    }

    /** {@code prn_attempt} */
    public interface AttemptMapper extends BaseMapper<PrnAttempt> {
    }

    /** {@code prn_device_log} */
    public interface DeviceLogMapper extends BaseMapper<PrnDeviceLog> {
    }
}
