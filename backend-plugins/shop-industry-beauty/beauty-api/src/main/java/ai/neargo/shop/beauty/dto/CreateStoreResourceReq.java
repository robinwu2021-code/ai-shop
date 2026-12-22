package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 新建房间（座位、设备）；{@code capacity} 是同时能用的人数。 */
public record CreateStoreResourceReq(@NotNull @Pattern(regexp = "ROOM|SEAT|DEVICE") String type,
        @NotBlank @Size(max = 64) String name, @Min(1) @Max(100) int capacity) {}
