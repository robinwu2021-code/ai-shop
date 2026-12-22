package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 改房间（座位、设备）的名称、容量、启停；类型不能改。 */
public record UpdateStoreResourceReq(@NotBlank @Size(max = 32) String resourceNo, @Min(0) long expectedRevision,
        @NotBlank @Size(max = 64) String name, @Min(1) @Max(100) int capacity,
        @NotNull @Pattern(regexp = "ACTIVE|SUSPENDED") String status) {}
