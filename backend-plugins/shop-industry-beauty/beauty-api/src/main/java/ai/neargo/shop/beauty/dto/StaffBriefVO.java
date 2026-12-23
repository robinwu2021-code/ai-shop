package ai.neargo.shop.beauty.dto;

import java.util.List;

/**
 * 本店一位技师，给能看预约的人；不含电话等个人资料。
 *
 * @param name     已不在本店任职的为空
 * @param services 会做的项目；没设过为空表
 * @param onDuty   此刻排了班，也没请假、没停约
 * @param schedulable 能不能派给这个人；不能的只在要求连他们一起列时才有，出现在本店单据上但没有排班资源或已不在本店
 */
public record StaffBriefVO(String personnelNo, String name, List<Skill> services, boolean onDuty,
        boolean schedulable) {
    public StaffBriefVO {
        services = List.copyOf(services);
    }

    public StaffBriefVO(String personnelNo, String name, List<Skill> services, boolean onDuty) {
        this(personnelNo, name, services, onDuty, true);
    }

    /** @param skuNo 空表示这个商品的每个规格都会 */
    public record Skill(String goodsNo, String skuNo) { }
}
