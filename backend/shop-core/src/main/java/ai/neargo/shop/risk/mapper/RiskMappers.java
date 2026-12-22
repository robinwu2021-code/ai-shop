package ai.neargo.shop.risk.mapper;

import ai.neargo.shop.common.config.RiskTableMapper;
import ai.neargo.shop.risk.entity.RiskBlacklist;
import ai.neargo.shop.risk.entity.RiskEvent;
import ai.neargo.shop.risk.entity.RiskRule;
import ai.neargo.shop.risk.entity.RiskSignalHit;

/** 风控域的 Mapper 集合：表在服务库，挂风控句柄。 */
public final class RiskMappers {

    private RiskMappers() {
    }

    public interface RiskEventMapper extends RiskTableMapper<RiskEvent> {
    }

    public interface RiskSignalHitMapper extends RiskTableMapper<RiskSignalHit> {
    }

    public interface RiskBlacklistMapper extends RiskTableMapper<RiskBlacklist> {
    }

    public interface RiskRuleMapper extends RiskTableMapper<RiskRule> {
    }
}
