package ai.neargo.shop.spi.resource;

import ai.neargo.shop.spi.personnel.PersonnelFactsPort;
import java.util.List;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/**
 * Credentialed industry services read shared owner facts; no public directory or capacity permission is exposed.
 * 资源、班表、技能归美业行业库（TDD-美业预约收口行业库 §2.6），这里只剩人员任职。
 */
public interface MerchantFactsInternalApi {
    String PERSONNEL_PATH = "/internal/merchant/facts/personnel";
    @PostExchange(PERSONNEL_PATH)
    List<PersonnelFactsPort.PersonnelFact> personnel(@RequestBody PersonnelFactsPort.Query query);
}
