package ai.neargo.shop.member.service.impl;

import ai.neargo.shop.idem.IdempotencyScope;

/** 等级规则号：由租户与主体推出，同一主体永远是同一个号。已发布的规则按它取，算法不能改。 */
final class LevelRuleNo {
    private LevelRuleNo() {
    }

    static String of(String tenantNo, String entityNo) {
        return "GR" + IdempotencyScope.requestHash(tenantNo, entityNo).substring(0, 20);
    }
}
