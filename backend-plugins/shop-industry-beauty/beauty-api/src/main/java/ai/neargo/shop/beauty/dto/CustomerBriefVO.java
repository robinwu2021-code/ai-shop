package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 顾客的称呼与遮罩过的电话，只给有顾客资料权限的人。
 *
 * @param name        登记的称呼或账号昵称；都没有为空
 * @param phoneMasked 遮罩过的电话；没留为空
 * @param member      是不是本主体的会员；暂时查不到为空
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CustomerBriefVO(String name, String phoneMasked, Boolean member) {
    @Override
    public String toString() {
        return "CustomerBriefVO[REDACTED]";
    }
}
