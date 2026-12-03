package ai.neargo.shop.platform.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.platform.AuditLogService;
import ai.neargo.shop.platform.dto.OpsVOs.AuditLogVO;
import ai.neargo.shop.platform.entity.SysAuditLog;
import ai.neargo.shop.platform.entity.SysAuditRecord;
import ai.neargo.shop.platform.mapper.PlatformMappers.AuditLogMapper;
import ai.neargo.shop.platform.mapper.PlatformMappers.AuditRecordMapper;
import ai.neargo.shop.platform.port.AuditLogPortImpl;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class AuditLogServiceImpl implements AuditLogService {

    private final AuditLogMapper auditLogs;
    private final AuditRecordMapper records;
    private final boolean design;

    /** 表结构见 {@link AuditLogPortImpl}（shop.audit.table-shape） */
    public AuditLogServiceImpl(AuditLogMapper auditLogs, AuditRecordMapper records,
            @Value("${shop.audit.table-shape:legacy}") String shape) {
        this.auditLogs = auditLogs;
        this.records = records;
        this.design = AuditLogPortImpl.design(shape);
    }

    @Override
    public PageData<AuditLogVO> page(String target, String keyword, Boolean critical, long page, long size) {
        if (design) {
            return designPage(target, keyword, critical, page, size);
        }
        var w = Wrappers.<SysAuditLog>lambdaQuery();
        if (target != null && !target.isBlank()) {
            w.eq(SysAuditLog::getTarget, target);
        }
        if (critical != null) {
            w.eq(SysAuditLog::getCritical, critical);
        }
        if (keyword != null && !keyword.isBlank()) {
            w.and(x -> x.like(SysAuditLog::getStaffNo, keyword)
                    .or().like(SysAuditLog::getStaffName, keyword)
                    .or().like(SysAuditLog::getOpAction, keyword)
                    .or().like(SysAuditLog::getTarget, keyword)
                    .or().like(SysAuditLog::getDetail, keyword));
        }
        w.orderByDesc(SysAuditLog::getId);
        Page<SysAuditLog> p = DataScopeContext.executeWithoutScope(() -> auditLogs.selectPage(Page.of(page, size), w));
        List<AuditLogVO> rows = p.getRecords().stream().map(AuditLogServiceImpl::vo).toList();
        return PageData.of(rows, p.getTotal(), p.getCurrent(), p.getSize());
    }

    /** 设计表：只列本仓库写的行（source_system=SHOP），筛选列换成设计列名，出参仍是原来的结构 */
    private PageData<AuditLogVO> designPage(String target, String keyword, Boolean critical, long page, long size) {
        var w = Wrappers.<SysAuditRecord>lambdaQuery().eq(SysAuditRecord::getSourceSystem, AuditLogPortImpl.SOURCE);
        if (target != null && !target.isBlank()) {
            w.eq(SysAuditRecord::getResourceType, AuditLogPortImpl.RESOURCE_TYPE).eq(SysAuditRecord::getResourceNo, target);
        }
        if (critical != null) {
            w.eq(SysAuditRecord::getCritical, critical);
        }
        if (keyword != null && !keyword.isBlank()) {
            w.and(x -> x.like(SysAuditRecord::getOperatorRef, keyword)
                    .or().like(SysAuditRecord::getOperatorName, keyword)
                    .or().like(SysAuditRecord::getAction, keyword)
                    .or().like(SysAuditRecord::getResourceNo, keyword)
                    .or().like(SysAuditRecord::getReason, keyword));
        }
        w.orderByDesc(SysAuditRecord::getId);
        Page<SysAuditRecord> p = DataScopeContext.executeWithoutScope(() -> records.selectPage(Page.of(page, size), w));
        List<AuditLogVO> rows = p.getRecords().stream().map(AuditLogPortImpl::toLegacy).map(AuditLogServiceImpl::vo)
                .toList();
        return PageData.of(rows, p.getTotal(), p.getCurrent(), p.getSize());
    }

    private static AuditLogVO vo(SysAuditLog l) {
        return new AuditLogVO(l.getId(), l.getStaffNo(), l.getStaffName(), l.getOpAction(),
                l.getTarget(), l.getDetail(), l.getAt() == null ? 0L : l.getAt(),
                l.getIp(), l.getClientType(), Boolean.TRUE.equals(l.getCritical()),
                l.getBeforeJson(), l.getAfterJson());
    }
}
