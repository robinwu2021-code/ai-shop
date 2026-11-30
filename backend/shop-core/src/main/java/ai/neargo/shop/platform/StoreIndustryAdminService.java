package ai.neargo.shop.platform;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * 运营端「门店行业」：维护经营类型下的子行业（统一字典 {@code sys_dict_item} 的 {@code BUSINESS_TYPE / SUB}）。
 *
 * <p>经营类型本身（顶层）归商城维护，这里只读展示；子行业决定的经营类型就是它的上级，不另填
 * （TDD-基础能力库对齐 §2.2 1b 续二）。与进件行业 {@code ONBOARD_INDUSTRY} 是两个字典类型。
 */
public interface StoreIndustryAdminService {

    /**
     * @param subIndustryCode 空串 = 经营类型本身那一行
     * @param businessTypeCode 恒等于 {@code industryCode}（经营类型即行业），保留给界面展示
     */
    record View(String industryCode, String subIndustryCode, String businessTypeCode,
                String nameZh, String nameTw, String nameEn, int sort, boolean enabled, long version) {}

    /**
     * @param industryCode    所属经营类型
     * @param expectedVersion 为空 = 新建；否则按版本更新
     */
    record Save(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9_.:-]{1,32}") String industryCode,
            @NotBlank @Pattern(regexp = "[A-Za-z0-9_.:-]{1,32}") String subIndustryCode,
            @NotBlank @Size(max = 32) String nameZh,
            @NotBlank @Size(max = 32) String nameTw,
            @Size(max = 64) String nameEn,
            @NotNull @Min(0) Integer sort,
            @NotNull Boolean enabled,
            @PositiveOrZero Long expectedVersion,
            @NotBlank @Size(max = 1024) String reason) {}

    /** 该租户的经营类型与子行业，按经营类型分组、顶层在前 */
    List<View> list(String tenantNo);

    View save(String tenantNo, String operatorNo, Save command);
}
