package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.dto.ApproveServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.CloseServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.CreateServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.RejectServiceAftersaleReq;
import ai.neargo.shop.beauty.dto.ServiceAftersaleActionReq;
import ai.neargo.shop.beauty.dto.ServiceAftersaleQuoteVO;
import ai.neargo.shop.beauty.dto.ServiceAftersaleVO;

import java.util.List;

/** 做过的服务项目退款或补做（TDD-美业售后与按量退）。都在事务外调用：退款要调零售。 */
public interface ServiceAftersaleService {
    /** 10409 明细：这一项还没做完也没提前结束。 */
    String TASK_UNFINISHED = BeautyReasons.TASK_UNFINISHED;
    /** 10409 明细：这一项已有没了结的售后。 */
    String AFTERSALE_OPEN = BeautyReasons.AFTERSALE_OPEN;
    /** 10409 明细：超过这一项还能退的。 */
    String REFUND_EXCEEDS = BeautyReasons.REFUND_EXCEEDS;
    /** 10409 明细：自己提的不能自己批。 */
    String OWN_APPLICATION = BeautyReasons.OWN_APPLICATION;

    ServiceAftersaleQuoteVO quote(String entityNo, String storeNo, String actorNo, String workOrderNo, String taskNo);

    /** 有「处理售后」权限的人提了就生效，别人提的等他们批。 */
    ServiceAftersaleVO create(String entityNo, String storeNo, String actorNo, CreateServiceAftersaleReq request,
            String requestKey);

    /** 新的在前，最多 100 条。{@code open} 为真只给还要处理的；{@code workOrderNo} 为空给全店。技师只看得到自己提的。 */
    List<ServiceAftersaleVO> list(String entityNo, String storeNo, String actorNo, boolean open, String workOrderNo);

    /** 退款还没有结果的，顺便向零售查一次。 */
    ServiceAftersaleVO get(String entityNo, String storeNo, String actorNo, String aftersaleNo);

    ServiceAftersaleVO approve(String entityNo, String storeNo, String actorNo, ApproveServiceAftersaleReq request);

    ServiceAftersaleVO reject(String entityNo, String storeNo, String actorNo, RejectServiceAftersaleReq request);

    /** 没退成的再退一次剩下的。 */
    ServiceAftersaleVO retry(String entityNo, String storeNo, String actorNo, ServiceAftersaleActionReq request);

    /**
     * 没退成的不再处理，要写原因。先问零售：其实已经退成或还在退的不标，照真实进度返回。标了以后同一项可以再申请，只扣真正
     * 退掉的。
     */
    ServiceAftersaleVO close(String entityNo, String storeNo, String actorNo, CloseServiceAftersaleReq request);

    /** 已补做。 */
    ServiceAftersaleVO complete(String entityNo, String storeNo, String actorNo, ServiceAftersaleActionReq request);
}
