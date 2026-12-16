package ai.neargo.shop.numbering.store;

import ai.neargo.shop.numbering.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.Optional;
import java.util.Collection;
import java.util.Map;
import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 发号的唯一存储：游标在 {@code sys_sequence}，单据号登记在 {@code core_document_number}（n_base 叫 {@code sys_document_number}，见构造参数），两种归属共用这一对表
 * （TDD-基础能力库对齐 1d；V706 把支付原来那一对并了过来）。归属只决定两件事：能发哪些单据类型、
 * 登记号码要加入哪个事务管理器的业务事务。SQL 里只有固定表名与显式的租户条件。
 */
public final class JdbcDocumentNumberRepository implements DocumentNumberService {
    private static final String SEQUENCES="sys_sequence";
    /** 单据号登记表的旧名（旧版全量库、测试库）；n_base 设计名是 {@link #DESIGN_REGISTER}。 */
    public static final String LEGACY_REGISTER="core_document_number", DESIGN_REGISTER="sys_document_number";
    private static final List<String> REGISTERS=List.of(LEGACY_REGISTER,DESIGN_REGISTER);
    private final DocumentOwner owner;
    private final JdbcTemplate jdbc;
    private final DataSourceTransactionManager manager;
    private final String numbers;
    public JdbcDocumentNumberRepository(DocumentOwner owner, DataSourceTransactionManager manager) {
        this(owner,manager,LEGACY_REGISTER);
    }
    /**
     * 登记表名按库选（TDD-单据号登记表名可配）：两张表列与唯一键相同，只差名字。表名拼进 SQL，所以只认白名单里的两个，
     * 其它值拒绝启动，而不是让业务事务到写登记时才失败。
     */
    public JdbcDocumentNumberRepository(DocumentOwner owner, DataSourceTransactionManager manager, String registerTable) {
        this.owner=Objects.requireNonNull(owner); this.manager=Objects.requireNonNull(manager);
        this.jdbc=new JdbcTemplate(Objects.requireNonNull(manager.getDataSource()));
        String table=registerTable==null || registerTable.isBlank() ? LEGACY_REGISTER : registerTable.trim();
        if(!REGISTERS.contains(table))
            throw new IllegalStateException("shop.numbering.register-table="+registerTable+" 不认识：只能是 "+REGISTERS);
        this.numbers=table;
    }
    String registerTable() { return numbers; }
    void requireOwner(DocumentType type) {
        if(type==null || type.owner()!=owner)throw new IllegalArgumentException("Document type belongs to another service");
    }
    static void requireOutsideTransaction() {
        if(TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Reserve all document numbers before entering the business transaction");
    }
    long[] claim(DocumentType type,LocalDate date,int size) {
        requireOwner(type); requireOutsideTransaction();
        if(size<1 || size>100000)throw new IllegalArgumentException("Invalid segment size");
        return advance("doc:"+type.prefix()+":"+date.format(DateTimeFormatter.BASIC_ISO_DATE),size);
    }
    /**
     * 按名字领一段游标 {@code [lo, hi]}，供不走单据类型的号段（订单号 {@code ord_main}）。可以在业务事务里调：
     * 领段在独立事务里提交，外层回滚也不退回 —— 号段领了就不回收，否则内存里已发出的段会被再领一次，重号。
     */
    public long[] claimSegment(String name,int size) {
        if(name==null || name.isBlank() || name.length()>32 || name.startsWith("doc:"))throw new IllegalArgumentException("Invalid sequence name");
        if(size<1 || size>100000)throw new IllegalArgumentException("Invalid segment size");
        return advance(name,size);
    }
    /** 「前缀 + 当天」出号量超过它就告警（22 号 §2.2.1：业务单据每天不会超过 9999 笔，6 位留约 100 倍余量） */
    static final long CAPACITY_WARN=800_000L;
    private static final Logger log=LoggerFactory.getLogger(JdbcDocumentNumberRepository.class);
    /**
     * 新格式前缀（22 号 D1）领一段计数器原值：键 {@code doc:<前缀>} 不含日期、按前缀全局计数；同时给
     * {@code cnt:<前缀>:<yyMMdd>} 加同样的数作当天出号量统计，超过 {@link #CAPACITY_WARN} 告警。可以在业务事务里调（独立事务）。
     */
    long[] claimPrefix(String prefix,int size,LocalDate date) {
        if(prefix==null || !prefix.matches("[A-Z]{1,3}"))throw new IllegalArgumentException("Invalid prefix");
        if(size<1 || size>100000)throw new IllegalArgumentException("Invalid segment size");
        long[] range=advance("doc:"+prefix,size);
        try {
            long issued=advance("cnt:"+prefix+":"+date.format(DateTimeFormatter.ofPattern("yyMMdd")),size)[1];
            if(issued>CAPACITY_WARN)
                log.warn("[numbering] 容量告警：前缀 {} 在 {} 已领 {} 个号（> {}），同日回绕会重号",prefix,date,issued,CAPACITY_WARN);
        } catch (RuntimeException statsOnly) {
            // 统计失败不挡发号
            log.warn("[numbering] 出号量统计失败 prefix={} cause={}",prefix,statsOnly.toString());
        }
        return range;
    }
    private long[] advance(String key,int size) {
        var tx=new TransactionTemplate(manager);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return Objects.requireNonNull(tx.execute(status->{
            jdbc.update("INSERT IGNORE INTO "+SEQUENCES+"(seq_name,next_value) VALUES(?,0)",key);
            int changed=jdbc.update("UPDATE "+SEQUENCES+" SET next_value=next_value+?,updated_at=CURRENT_TIMESTAMP WHERE seq_name=? AND next_value>=0 AND next_value<=?",size,key,Long.MAX_VALUE-size);
            if(changed!=1)throw new IllegalStateException("Document sequence exhausted or corrupt: "+key);
            long hi=Objects.requireNonNull(jdbc.queryForObject("SELECT next_value FROM "+SEQUENCES+" WHERE seq_name=?",Long.class,key));
            return new long[]{hi-size+1,hi};
        }));
    }
    @Override public String bind(DocumentType type,DocumentSource source,ReservedDocumentNumber reserved) {
        requireOwner(type);Objects.requireNonNull(source);Objects.requireNonNull(reserved);
        if(type!=reserved.type())throw new IllegalArgumentException("Reservation type mismatch");
        requireBusinessTransaction();
        // A concurrent same-source request wins once; never overwrite its number or business date.
        jdbc.update("INSERT INTO "+numbers+"(tenant_no,document_type,source_system,source_resource_type,source_no,document_no,business_date) VALUES(?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE document_no=document_no",
            source.tenantNo(),type.name(),source.sourceSystem(),source.resourceType(),source.sourceNo(),reserved.value(),java.sql.Date.valueOf(reserved.businessDate()));
        return find(type,source,true).orElseThrow(()->new IllegalStateException("Document number collision with a different source"));
    }
    void requireBusinessTransaction() {
        if(!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.hasResource(Objects.requireNonNull(manager.getDataSource())))
            throw new IllegalStateException("Bind must join the owning service transaction");
    }
    @Override public Map<DocumentSource,String> findAll(DocumentType type,Collection<DocumentSource> sources) {
        requireOwner(type);Objects.requireNonNull(sources);
        var unique=new ArrayList<>(new LinkedHashSet<>(sources));
        if(unique.stream().anyMatch(Objects::isNull))throw new IllegalArgumentException("Null document source");
        var result=new LinkedHashMap<DocumentSource,String>();
        record Namespace(String tenant,String system,String resource) { }
        for(int offset=0;offset<unique.size();offset+=500) {
            var groups=new LinkedHashMap<Namespace,List<String>>();
            for(var source:unique.subList(offset,Math.min(offset+500,unique.size())))
                groups.computeIfAbsent(new Namespace(source.tenantNo(),source.sourceSystem(),source.resourceType()),key->new ArrayList<>()).add(source.sourceNo());
            var filters=new ArrayList<String>();var args=new ArrayList<Object>();args.add(type.name());
            for(var entry:groups.entrySet()) {
                var key=entry.getKey();
                filters.add("(tenant_no=? AND source_system=? AND source_resource_type=? AND source_no IN ("+String.join(",",java.util.Collections.nCopies(entry.getValue().size(),"?"))+"))");
                args.add(key.tenant());args.add(key.system());args.add(key.resource());args.addAll(entry.getValue());
            }
            jdbc.query("SELECT tenant_no,source_system,source_resource_type,source_no,document_no FROM "+numbers+" WHERE document_type=? AND ("+String.join(" OR ",filters)+")",
                rs->{result.put(new DocumentSource(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4)),rs.getString(5));},args.toArray());
        }
        return Map.copyOf(result);
    }
    @Override public Optional<String> findBySource(DocumentType type,DocumentSource source) {
        requireOwner(type); Objects.requireNonNull(source); return find(type,source,false);
    }
    private Optional<String> find(DocumentType type,DocumentSource source,boolean lock) {
        return jdbc.query("SELECT document_no FROM "+numbers+" WHERE tenant_no=? AND document_type=? AND source_system=? AND source_resource_type=? AND source_no=?"+(lock?" FOR UPDATE":""),
            (rs,n)->rs.getString(1),source.tenantNo(),type.name(),source.sourceSystem(),source.resourceType(),source.sourceNo()).stream().findFirst();
    }
    /** 这个号是否已登记过（新格式序号回绕后的撞号兜底） */
    boolean isRegistered(DocumentType type,String documentNo) {
        Integer n=jdbc.queryForObject("SELECT COUNT(*) FROM "+numbers+" WHERE document_type=? AND document_no=?",Integer.class,type.name(),documentNo);
        return n!=null && n>0;
    }
    @Override public Optional<DocumentSource> resolve(String tenantNo,DocumentType type,String documentNo) {
        requireOwner(type);
        if(tenantNo==null || tenantNo.isBlank())throw new IllegalArgumentException("Tenant required");
        if(!DocumentNumberFormatter.isValid(type,documentNo))return Optional.empty();
        return jdbc.query("SELECT tenant_no,source_system,source_resource_type,source_no FROM "+numbers+" WHERE tenant_no=? AND document_type=? AND document_no=?",
            (rs,n)->new DocumentSource(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4)),tenantNo,type.name(),documentNo).stream().findFirst();
    }
}
