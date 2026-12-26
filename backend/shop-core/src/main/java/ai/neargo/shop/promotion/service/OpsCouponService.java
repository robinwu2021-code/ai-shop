package ai.neargo.shop.promotion.service;

import ai.neargo.shop.promotion.dto.CouponIssueVO;
import ai.neargo.shop.promotion.dto.CouponSaveCmd;
import ai.neargo.shop.promotion.dto.CouponVO;
import ai.neargo.shop.promotion.dto.OpsCouponVO;
import java.util.List;

/**
 * 运营端的券：平台券，以及商家「店铺券」活动生成的券。商家自己建的券不在这里，归商家管。
 *
 * <p>配了商家数据域的运营只看得到自己那几家的。返回形状沿用运营端老契约。
 */
public interface OpsCouponService {

    /**
     * @param status  ACTIVE / PAUSED / ENDED；为空取全部
     * @param keyword 券名包含，或券号完全相同；为空不筛
     */
    List<OpsCouponVO> list(String status, String keyword, boolean showArchived);

    /** 建、改平台券 */
    OpsCouponVO save(CouponSaveCmd cmd, String operatorNo);

    /** 0 为不限 */
    OpsCouponVO setBudget(String couponNo, long budgetMinor);

    /** 必须说明理由；已结束的不可恢复 */
    CouponVO setStatus(String couponNo, String status, String reason);

    /** @return 归档时刻（毫秒）；恢复时无意义 */
    long setArchived(String couponNo, boolean archived);

    /** 主动发给一个人。其余发放对象的收件人在入口处就给不出来，返回「还没做完」 */
    CouponIssueVO issue(String couponNo, String target, String targetDesc, String userNo, int count, String operatorNo);

    /** 主动发放的记录，新的在前。{@code couponNo} 为空取全部 */
    List<CouponIssueVO> issues(String couponNo);
}
