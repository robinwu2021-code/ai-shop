package ai.neargo.shop.invbridge.port;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 美业执行留存的线上结构（TDD-进销存独立服务与多业态 §2.33、§2.36）：商城与库存服务之间的 JSON 往返体，
 * 字段名与服务端逐个相同。商城不再依赖库存的领域实体。
 */
public final class ExecutionRetentionWire {

    private ExecutionRetentionWire() {
    }

    /** 留存的一行（服务 {@code /execution-retentions} 回的 {@code links[]}）：字段与服务端一致，JSON 原样往返 */
    @Getter
    @Setter
    public static class RetentionLink {
        private Long id;
        private LocalDateTime createdAt;
        private String createdBy;
        private LocalDateTime updatedAt;
        private String updatedBy;
        private String retentionNo;
        private String componentNo;
        private String componentDescriptorHash;
        private String requestHash;
        private String referenceHash;
        private String sourceTenantNo;
        private String sourceEntityNo;
        private String sourceStoreNo;
        private String executionNo;
        private String unitNo;
        private String grantNo;
        private Integer attemptNo;
        private Long preparedGrantRevision;
        private String referenceSchema;
        private String referenceJson;
        private String parentOriginalJson;
        private String parentOriginalHash;
        private String parentManifestHash;
        private String componentDescriptorJson;
        private String componentManifestHash;
        private String proofMode;
        private String sourceConfirmationNo;
        private String externalStockConfirmationOperationNo;
        private String mirrorProofJson;
        private String mirrorProofHash;
        private String acceptedEvidenceHash;
        private String acceptedAuthorityJson;
        private String acceptedAuthorityHash;
        private String resourceCommandNo;
        private String resourceCommandHash;
        private String planHash;
        private String ownerSetHash;
        private Integer ownerSetCount;
        private String state;
        private String issueObservationJson;
        private String issueObservationHash;
        private String noEffectSealJson;
        private String noEffectSealNo;
        private Long noEffectSealRevision;
        private String noEffectSealHash;
        private Long retentionRevision;
        private String ownerId;
        private String reservationId;
        private Long originalLineId;
        private Integer originalLineNo;
        private String itemId;
        private String locationId;
        private String sourceSkuNo;
        private String fulfillmentRef;
        private Integer lifecycleVersion;
        private Integer originalQty;
        private String nativeConfirmationOperationNo;
        private Long retainedDispositionRevision;
        private String retainedDisposition;
        private String originalRowJson;
    }

    /** 留存的认领头（服务 {@code /execution-retentions} 收发的 {@code claim}）：字段与服务端一致，JSON 原样往返 */
    @Getter
    @Setter
    public static class RetentionClaim {
        private Long id;
        private LocalDateTime createdAt;
        private String createdBy;
        private LocalDateTime updatedAt;
        private String updatedBy;
        private String retentionNo;
        private String componentNo;
        private String componentDescriptorHash;
        private String requestHash;
        private String referenceHash;
        private String sourceTenantNo;
        private String sourceEntityNo;
        private String sourceStoreNo;
        private String executionNo;
        private String unitNo;
        private String grantNo;
        private Integer attemptNo;
        private Long preparedGrantRevision;
        private String referenceSchema;
        private String referenceJson;
        private String parentOriginalJson;
        private String parentOriginalHash;
        private String parentManifestHash;
        private String componentDescriptorJson;
        private String componentManifestHash;
        private String proofMode;
        private String sourceConfirmationNo;
        private String externalStockConfirmationOperationNo;
        private String mirrorProofJson;
        private String mirrorProofHash;
        private String acceptedEvidenceHash;
        private String acceptedAuthorityJson;
        private String acceptedAuthorityHash;
        private String resourceCommandNo;
        private String resourceCommandHash;
        private String planHash;
        private String ownerSetHash;
        private Integer ownerSetCount;
        private String state;
        private String issueObservationJson;
        private String issueObservationHash;
        private String noEffectSealJson;
        private String noEffectSealNo;
        private Long noEffectSealRevision;
        private String noEffectSealHash;
        private Long claimRevision;
        private String ownerSetJson;
    }
}
