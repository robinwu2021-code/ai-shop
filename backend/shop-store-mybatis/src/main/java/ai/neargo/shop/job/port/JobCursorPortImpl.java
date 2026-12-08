package ai.neargo.shop.job.port;

import ai.neargo.shop.job.cursor.JobCursor;
import ai.neargo.shop.job.cursor.JobCursorMapper;

import ai.neargo.shop.spi.job.JobCursorPort;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** {@link JobCursorPort} 的实现：每次推进是一条单行语句（插入或按版本条件更新），不开事务。时间按 UTC 存。 */
@Component
public class JobCursorPortImpl implements JobCursorPort {
    private static final String SYSTEM = "JOB_CURSOR";

    private final JobCursorMapper cursors;

    public JobCursorPortImpl(JobCursorMapper cursors) {
        this.cursors = cursors;
    }

    @Override
    public Optional<Watermark> read(Key key) {
        var row = cursors.selectOne(where(key));
        return row == null
                ? Optional.empty()
                : Optional.of(new Watermark(
                        instant(row.getWatermarkAt()),
                        row.getWatermarkNo(),
                        row.getWatermarkSeq(),
                        row.getOverlapSeconds() == null ? 0 : row.getOverlapSeconds(),
                        instant(row.getLastSuccessAt()),
                        row.getVersion() == null ? 0 : row.getVersion()));
    }

    @Override
    public boolean advance(Key key, Long expectedVersion, Advance next) {
        var now = LocalDateTime.now(ZoneOffset.UTC);
        if (expectedVersion == null) {
            var row = new JobCursor();
            row.setTenantNo(key.tenantNo());
            row.setJobName(key.jobName());
            row.setScopeType(key.scopeType());
            row.setScopeNo(key.scopeNo());
            row.setEntityNo(next.entityNo());
            row.setStoreNo(next.storeNo());
            row.setWatermarkAt(local(next.at()));
            row.setWatermarkNo(next.no());
            row.setWatermarkSeq(next.seq());
            row.setOverlapSeconds(next.overlapSeconds());
            row.setLastSuccessAt(now);
            row.setStatus("ACTIVE");
            row.setVersion(0);
            row.setCreatedAt(now);
            row.setCreatedBy(SYSTEM);
            row.setUpdatedAt(now);
            row.setUpdatedBy(SYSTEM);
            try {
                return cursors.insert(row) == 1;
            } catch (DuplicateKeyException race) {
                return false;
            }
        }
        return cursors.update(
                        null,
                        new UpdateWrapper<JobCursor>()
                                .eq("tenant_no", key.tenantNo())
                                .eq("job_name", key.jobName())
                                .eq("scope_type", key.scopeType())
                                .eq("scope_no", key.scopeNo())
                                .eq("version", expectedVersion)
                                .set("watermark_at", local(next.at()))
                                .set("watermark_no", next.no())
                                .set("watermark_seq", next.seq())
                                .set("overlap_seconds", next.overlapSeconds())
                                .set("last_success_at", now)
                                .set("last_error_code", null)
                                .set("status", "ACTIVE")
                                .set("updated_at", now)
                                .set("updated_by", SYSTEM)
                                .setSql("version = version + 1"))
                == 1;
    }

    @Override
    public Map<String, Instant> lastSuccess(
            String tenantNo, String jobName, String scopeType, Collection<String> scopeNos) {
        var out = new HashMap<String, Instant>();
        if (scopeNos.isEmpty()) return out;
        for (var row :
                cursors.selectList(
                        new QueryWrapper<JobCursor>()
                                .select("scope_no", "last_success_at")
                                .eq("tenant_no", tenantNo)
                                .eq("job_name", jobName)
                                .eq("scope_type", scopeType)
                                .in("scope_no", scopeNos)))
            if (row.getLastSuccessAt() != null) out.put(row.getScopeNo(), instant(row.getLastSuccessAt()));
        return out;
    }

    private static QueryWrapper<JobCursor> where(Key key) {
        return new QueryWrapper<JobCursor>()
                .eq("tenant_no", key.tenantNo())
                .eq("job_name", key.jobName())
                .eq("scope_type", key.scopeType())
                .eq("scope_no", key.scopeNo());
    }

    private static Instant instant(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime local(Instant t) {
        return t == null ? null : LocalDateTime.ofInstant(t, ZoneOffset.UTC);
    }
}
