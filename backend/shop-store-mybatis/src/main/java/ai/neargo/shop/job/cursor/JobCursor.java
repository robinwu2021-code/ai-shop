package ai.neargo.shop.job.cursor;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 任务游标（设计表 {@code n_job.job_cursor}，14-n_job.sql）。不继承 {@code BaseEntity}：设计表没有逻辑删除列。 */
@Getter
@Setter
@TableName("job_cursor")
public class JobCursor {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String tenantNo;
    private String jobName;
    private String scopeType;
    private String scopeNo;
    private String entityNo;
    private String storeNo;
    private Long watermarkSeq;
    private LocalDateTime watermarkAt;
    private String watermarkNo;
    private Integer overlapSeconds;
    private LocalDateTime lastFullScanAt;
    private LocalDateTime lastSuccessAt;
    private String lastErrorCode;
    private String status;
    private Integer version;
    private LocalDateTime createdAt;
    private String createdBy;
    private LocalDateTime updatedAt;
    private String updatedBy;
}
