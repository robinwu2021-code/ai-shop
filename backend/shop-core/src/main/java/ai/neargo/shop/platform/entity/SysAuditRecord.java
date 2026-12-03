package ai.neargo.shop.platform.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 设计表结构的统一审计 {@code sys_audit_log}（n_base，与支付共用；TDD-审计按设计表读写）。
 *
 * <p>旧库的同名表是 {@link SysAuditLog} 那套列。哪一套由 {@code shop.audit.table-shape} 决定，
 * 读写只在 {@code AuditLogPortImpl} / {@code AuditLogServiceImpl}。只映射本仓库写的列，其余列（审批号、状态流转等）由支付写。
 */
@Getter
@Setter
@TableName("sys_audit_log")
public class SysAuditRecord {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String tenantNo;
    private String sourceSystem;
    private String recordType;
    private String operatorRef;
    private String operatorName;
    private String clientType;
    private String clientIp;
    private String resourceType;
    private String resourceNo;
    private String action;
    private Boolean critical;
    private String beforeMasked;
    private String afterMasked;
    private String result;
    private String reason;
    /** 发生时间，UTC */
    private LocalDateTime occurredAt;
}
