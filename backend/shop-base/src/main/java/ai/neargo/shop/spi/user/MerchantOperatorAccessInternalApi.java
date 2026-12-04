package ai.neargo.shop.spi.user;

import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/**
 * 独立部署的行业服务向平台问操作人权限（机器凭证）。路径是对外契约，沿用原资源恢复接口上的那一条
 * （TDD-美业预约收口行业库 §2.6：资源恢复的命令查询随命令协议删除，权限查询留下）。
 */
public interface MerchantOperatorAccessInternalApi {
    String ACCESS_PATH = "/internal/merchant/recovery/operator-access";

    @PostExchange(ACCESS_PATH)
    Boolean operatorAccess(@RequestBody MerchantOperatorAccessPort.Query query);
}
