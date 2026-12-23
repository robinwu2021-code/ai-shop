package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 整组覆盖技师会做的项目（商品号）；新加的须是本店已发布的服务。 */
public record UpdatePersonnelSkillsReq(@NotBlank @Size(max = 32) String personnelNo, @Min(0) long expectedRevision,
        @NotNull @Size(max = 200) List<@NotBlank @Size(max = 32) String> goodsNos) {}
