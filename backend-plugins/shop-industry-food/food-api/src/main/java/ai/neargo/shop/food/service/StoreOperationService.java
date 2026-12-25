package ai.neargo.shop.food.service;

import ai.neargo.shop.food.dto.CreatePolicyReq;
import ai.neargo.shop.food.dto.GetPolicyQuery;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.dto.SaveCalendarReq;
import ai.neargo.shop.food.dto.SaveTradingOptionsReq;
import ai.neargo.shop.food.dto.ServiceCalendarDaysVO;
import ai.neargo.shop.food.dto.StoreOperationPolicyResultVO;
import java.time.LocalDate;

/** Restaurant policy operations; add later write methods only with their actual accepted implementation. */
public interface StoreOperationService {
    /** Reads the latest policy effective at the requested instant within the already authorized store scope. */
    StoreOperationPolicyResultVO getPolicy(String entityNo, String storeNo, GetPolicyQuery query);
    /** Appends a policy atomically after comparing the latest published version, with actor-bound replay. */
    OperationVO createPolicy(String entityNo, String storeNo, String actorNo, CreatePolicyReq req,
            String idempotencyKey);
    /** 平台改这家店的交易开关；门店还没有营业设定时回 NOT_FOUND，商家自己的设定原样保留。 */
    OperationVO saveTradingOptions(String entityNo, String storeNo, String actorNo, SaveTradingOptionsReq req,
            String idempotencyKey);
    /** Saves one business-day exception without modifying shared store hours. */
    OperationVO saveCalendar(String entityNo, String storeNo, LocalDate localDate, String actorNo,
            SaveCalendarReq req, String idempotencyKey);
    /** 今天（按门店时区与切日算的营业日）起设过的日子；门店还没有营业设定时回 NOT_FOUND。 */
    ServiceCalendarDaysVO calendar(String entityNo, String storeNo);
    /** 那天改回照平常营业：拿掉设定，留操作记录；没设过回 NOT_FOUND，版本对不上回 CONFLICT。 */
    OperationVO removeCalendar(String entityNo, String storeNo, LocalDate localDate, String actorNo, Long version,
            String idempotencyKey);
}
