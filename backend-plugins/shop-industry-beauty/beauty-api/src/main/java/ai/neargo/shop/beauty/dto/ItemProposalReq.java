package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 确认、拒绝或收回哪一条待确认的加项。 */
public record ItemProposalReq(@NotBlank @Size(max = 32) String proposalNo) {}
