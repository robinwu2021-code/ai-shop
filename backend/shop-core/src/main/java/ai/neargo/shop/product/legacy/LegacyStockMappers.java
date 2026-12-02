package ai.neargo.shop.product.legacy;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 退役表的 Mapper（库存同步开关、写回明细、执行保留）。这几张表不在门店交易库（05-n_trade）里，
 * 随 C4 下线整包删除；仍走全局扫描、绑定主库工厂，与搬家前一致。新代码不要再引用。
 */
public final class LegacyStockMappers {

    private LegacyStockMappers() {
    }

    /** 门店库存同步开关与期初对齐（V346）。每店一行 */
    public interface StoreStockSyncMapper extends BaseMapper<PrdStoreStockSync> {
    }

    /** 写回明细（V346）。唯一键即幂等键 */
    public interface StockSyncLogMapper extends BaseMapper<PrdStockSyncLog> {
    }

    /** Links are queried under existing stock roots; deleted identity conflicts are never hidden. */
    public interface ExecutionRetentionMapper extends BaseMapper<PrdExecutionRetention> {
        @Select("""
                SELECT * FROM prd_execution_retention WHERE tenant_no='MAIN' AND retention_no=#{retentionNo}
                ORDER BY original_row_id FOR UPDATE
                """)
        List<PrdExecutionRetention> findExactOriginalSet(@Param("retentionNo") String retentionNo);

        @Select("""
                <script>SELECT * FROM prd_execution_retention WHERE tenant_no='MAIN' AND original_row_id IN
                <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
                ORDER BY original_row_id,retention_no FOR UPDATE</script>
                """)
        List<PrdExecutionRetention> lockOriginalLinks(@Param("ids") List<Long> ids);

        @Insert("""
                INSERT INTO prd_execution_retention (
                    tenant_no, created_at, created_by, updated_at,
                    updated_by, version, deleted, entity_no,
                    store_no, retention_no, execution_no, unit_no,
                    grant_no, attempt_no, reference_schema, reference_json,
                    reference_hash, original_binding_bytes_hash, prepared_grant_revision, original_row_id,
                    original_lock_no, stock_original_json, original_hash, original_manifest_hash,
                    confirmation_operation_no, source_confirmation_no, original_row_version, original_disposition,
                    original_row_json, owner_set_hash, owner_set_count, request_hash,
                    resource_command_no, resource_command_hash, plan_hash, creator_namespace_hash,
                    creator_personnel_hash, accepted_authority_json, accepted_authority_hash, state,
                    issue_observation_json, issue_observation_hash, no_effect_seal_json, no_effect_seal_no,
                    no_effect_seal_revision, no_effect_seal_hash
                ) VALUES (
                    #{row.tenantNo}, #{row.createdAt}, #{row.createdBy}, #{row.updatedAt},
                    #{row.updatedBy}, #{row.version}, #{row.deleted}, #{row.entityNo},
                    #{row.storeNo}, #{row.retentionNo}, #{row.executionNo}, #{row.unitNo},
                    #{row.grantNo}, #{row.attemptNo}, #{row.referenceSchema}, #{row.referenceJson},
                    #{row.referenceHash}, #{row.originalBindingBytesHash}, #{row.preparedGrantRevision}, \
                #{row.originalRowId},
                    #{row.originalLockNo}, #{row.stockOriginalJson}, #{row.originalHash}, #{row.originalManifestHash},
                    #{row.confirmationOperationNo}, #{row.sourceConfirmationNo}, #{row.originalRowVersion}, \
                #{row.originalDisposition},
                    #{row.originalRowJson}, #{row.ownerSetHash}, #{row.ownerSetCount}, #{row.requestHash},
                    #{row.resourceCommandNo}, #{row.resourceCommandHash}, #{row.planHash}, #{row.creatorNamespaceHash},
                    #{row.creatorPersonnelHash}, #{row.acceptedAuthorityJson}, #{row.acceptedAuthorityHash}, \
                #{row.state},
                    #{row.issueObservationJson}, #{row.issueObservationHash}, #{row.noEffectSealJson}, \
                #{row.noEffectSealNo},
                    #{row.noEffectSealRevision}, #{row.noEffectSealHash}
                )
                """)
        int insertRetained(@Param("row") PrdExecutionRetention row);

        /** Immutable issue observation changes only the link revision and never its RETAINED protection state. */
        @Update("""
                UPDATE prd_execution_retention SET issue_observation_json=#{observation}, \
                issue_observation_hash=#{hash},
                    version=version+1, updated_at=CURRENT_TIMESTAMP(3)
                WHERE tenant_no=#{row.tenantNo} AND id=#{row.id} AND entity_no=#{row.entityNo} AND \
                store_no=#{row.storeNo}
                    AND execution_no=#{row.executionNo} AND original_row_id=#{row.originalRowId}
                    AND retention_no=#{row.retentionNo} AND reference_hash=#{row.referenceHash}
                    AND original_hash=#{row.originalHash} AND request_hash=#{row.requestHash}
                    AND confirmation_operation_no=#{row.confirmationOperationNo}
                    AND version=#{row.version} AND version < 9223372036854775807 AND deleted=0
                    AND state='RETAINED' AND issue_observation_hash IS NULL AND issue_observation_json IS NULL
                """)
        int recordIssuedObservation(@Param("row") PrdExecutionRetention row,
                @Param("observation") String observation, @Param("hash") String hash);

    }
}
