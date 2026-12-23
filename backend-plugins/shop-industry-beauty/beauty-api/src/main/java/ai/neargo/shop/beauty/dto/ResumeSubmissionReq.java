package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 接着做一次结账。 */
public record ResumeSubmissionReq(@NotBlank @Size(max = 32) String submissionNo) { }
