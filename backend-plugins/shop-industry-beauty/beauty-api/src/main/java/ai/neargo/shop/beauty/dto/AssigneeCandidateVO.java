package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 能不能接手一项服务的技师；提交换人时会再核一次。
 *
 * @param unavailableReason 现在接不了的原因；能接手的没有这一格
 */
public record AssigneeCandidateVO(String personnelNo, String displayName,
        @JsonInclude(JsonInclude.Include.NON_NULL) AssigneeUnavailableReason unavailableReason) {}
