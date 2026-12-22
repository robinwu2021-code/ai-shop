package ai.neargo.shop.beauty.dto;

import java.util.List;

/** 一位技师在本店能做的项目；还没有资源行时 {@code revision} 为 0。 */
public record PersonnelSkillsVO(String personnelNo, long revision, List<Skill> skills) {
    public PersonnelSkillsVO {
        skills = List.copyOf(skills);
    }

    /** {@code storeNo} 空 = 全主体有效；{@code skuNo} 空 = 商品的全部规格。 */
    public record Skill(String goodsNo, String skuNo, String storeNo) {}
}
