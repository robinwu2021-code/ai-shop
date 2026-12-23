package ai.neargo.shop.beauty.dto;

import java.util.List;

/**
 * 本店一位约得到的技师，给能看预约的人；不含电话等个人资料。
 *
 * @param services 会做的项目；没设过为空表
 * @param onDuty   此刻排了班，也没请假、没停约
 */
public record StaffBriefVO(String personnelNo, String name, List<Skill> services, boolean onDuty) {
    public StaffBriefVO {
        services = List.copyOf(services);
    }

    /** @param skuNo 空表示这个商品的每个规格都会 */
    public record Skill(String goodsNo, String skuNo) { }
}
