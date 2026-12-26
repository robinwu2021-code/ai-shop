package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.common.codec.Digests;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.AuthorizeCartSessionReq;
import ai.neargo.shop.food.dto.CartSessionGrantVO;
import ai.neargo.shop.food.dto.DiningSessionTableVO;
import ai.neargo.shop.food.dto.DiningSessionVO;
import ai.neargo.shop.food.dto.GetPolicyQuery;
import ai.neargo.shop.food.dto.OpenCheckReq;
import ai.neargo.shop.food.dto.OperationResultVO;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.dto.RevokeTableTokenReq;
import ai.neargo.shop.food.dto.RotateTableTokenReq;
import ai.neargo.shop.food.dto.SessionCommands;
import ai.neargo.shop.food.dto.SessionRejectionVO;
import ai.neargo.shop.food.dto.StartDiningSessionReq;
import ai.neargo.shop.food.dto.StoreSeatingOptions;
import ai.neargo.shop.food.dto.TableTokenVO;
import ai.neargo.shop.food.dto.TableVO;
import ai.neargo.shop.food.dto.TableVersionReq;
import ai.neargo.shop.food.dto.WaitingSessionVO;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.entity.FnbGuestSession;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.entity.FnbTableArea;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.entity.FnbTableToken;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.GuestSessionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableAreaMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableTokenMapper;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.service.CheckService;
import ai.neargo.shop.food.service.DiningSessionService;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.service.support.GuestSessionRenewal;
import ai.neargo.shop.food.service.support.ReleasingIdempotency;
import ai.neargo.shop.food.spi.FoodSessionChanged;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Conditional;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Restricted dining credentials; the platform remains the sole owner of customer login identity. */
@Service
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
public class DiningSessionServiceImpl implements DiningSessionService {
    private final TableMapper tables;
    private final TableTokenMapper tokens;
    private final GuestSessionMapper sessions;
    private final OperationReceiptMapper actions;
    private final RequestIdempotencyPort idem;
    private final TransactionTemplate tx;
    private static final SecureRandom RANDOM=new SecureRandom();
    /** 先付店的桌车会话，不用店员放行。 */
    private static final String TABLE_CART="TABLE_CART";
    /** 店员拒绝过：既是会话范围里的标记，也是事件动作与返回状态。 */
    private static final String REJECTED="REJECTED";
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private CheckMapper checks;
    private TableOccupancyMapper occupancies;

    private GuestSessionRenewal renewal;

    @Autowired(required=false)
    public void setSessionRenewal(GuestSessionRenewal renewal) { this.renewal=renewal; }

    private Supplier<StoreOperationService> policies=() -> null;
    private Supplier<CheckService> checkService=() -> null;

    /** 入桌方式、顾客可否开台看门店设定；首位开台经预点单服务去开（预点单表不归入桌写）。 */
    @Autowired(required=false)
    public void setSeating(ObjectProvider<StoreOperationService> policies,ObjectProvider<CheckService> checkService) {
        this.policies=policies::getIfAvailable;this.checkService=checkService::getIfAvailable;
    }
    /** 门店当前设定里和入桌有关的部分；门店还没有设定时按原来的行为（等店员确认、不许顾客开台）。 */
    private record Seating(String scene,boolean autoJoin,boolean guestOpens) {
        boolean postpay() { return "POSTPAY".equals(scene); }
        boolean prepay() { return "PREPAY".equals(scene); }
    }
    private Seating seating(String entity,String store) {
        var service=policies.get();
        if(service==null) return new Seating(null,false,false);
        try {
            var policy=service.getPolicy(entity,store,new GetPolicyQuery(null));
            return new Seating(policy.payPolicy(),policy.capabilities().contains(StoreSeatingOptions.GUEST_AUTO_JOIN),
                    policy.capabilities().contains(StoreSeatingOptions.GUEST_OPEN_CHECK));
        } catch(BizException missing) {
            if(missing.errorCode()!=ErrorCode.NOT_FOUND) throw missing;
            return new Seating(null,false,false);
        }
    }
    private List<FnbTableOccupancy> seatedAt(String entity,String table) {
        return occupancies==null ? List.of():occupancies.activeForTable(entity,table);
    }
    /** 这张桌上开着的预点单；拼桌时一张桌可以有几张，那就没法替顾客选，交给店员确认。 */
    private List<String> openChecksAt(String entity,String store,List<FnbTableOccupancy> seated) {
        var numbers=seated.stream().map(FnbTableOccupancy::getCheckNo)
                .filter(Objects::nonNull).distinct().toList();
        if(numbers.isEmpty()) return numbers;
        return checks.selectList(Wrappers.<FnbCheck>lambdaQuery().eq(FnbCheck::getEntityNo,entity)
                .eq(FnbCheck::getStoreNo,store).in(FnbCheck::getCheckNo,numbers).eq(FnbCheck::getStatus,"OPEN"))
                .stream().map(FnbCheck::getCheckNo).toList();
    }

    /** 确认入桌要看预点单是否开着、会话所在的桌是否在它名下：只读，不加锁。 */
    @Autowired(required=false)
    public void setCheckReads(CheckMapper checks,TableOccupancyMapper occupancies) {
        this.checks=checks;this.occupancies=occupancies;
    }

    public DiningSessionServiceImpl(TableAreaMapper areas,TableMapper tables,TableTokenMapper tokens,
            GuestSessionMapper sessions,OperationReceiptMapper actions,RequestIdempotencyPort idem,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager) {
        this.tables=tables;this.tokens=tokens;this.sessions=sessions;this.actions=actions;
        this.idem=ReleasingIdempotency.wrap(idem);this.areas=areas;
        this.tx=new TransactionTemplate(manager);tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }
    // 桌台、令牌与会话同在行业库。先动桌台行再动令牌行；开会话只读桌台、锁令牌行。
    private final TableAreaMapper areas;

    private FnbTable tableAt(String entity,String store,String table,Long version,boolean active) {
        var rows=tables.selectList(Wrappers.<FnbTable>lambdaQuery().eq(FnbTable::getEntityNo,entity)
                .eq(FnbTable::getStoreNo,store).eq(FnbTable::getTableNo,table).last("LIMIT 1"));
        if(rows.isEmpty()) throw BizException.of(ErrorCode.NOT_FOUND);
        var row=rows.getFirst();
        if(version!=null && !row.getVersion().equals(version)) throw BizException.of(ErrorCode.CONFLICT);
        if(active) {
            var area=areas.selectList(Wrappers.<FnbTableArea>lambdaQuery().eq(FnbTableArea::getEntityNo,entity)
                    .eq(FnbTableArea::getStoreNo,store).eq(FnbTableArea::getAreaNo,row.getAreaNo()).last("LIMIT 1"));
            if(area.isEmpty()) throw BizException.of(ErrorCode.NOT_FOUND);
            if(!"ACTIVE".equals(row.getStatus()) || !"ACTIVE".equals(area.getFirst().getStatus()))
                throw BizException.of(ErrorCode.CONFLICT);
        }
        return row;
    }

    /** 换码、撤码与桌台加版本同一个事务：别人先改了桌台就整个退回，旧码不动。返回加过的版本。 */
    private long bumpVersion(FnbTable row,String actor) {
        long expected=row.getVersion();
        if(tables.update(null,Wrappers.<FnbTable>lambdaUpdate().eq(FnbTable::getId,row.getId())
                .eq(FnbTable::getVersion,expected).set(FnbTable::getVersion,expected+1)
                .set(FnbTable::getUpdatedBy,actor).set(FnbTable::getUpdatedAt,LocalDateTime.now()))!=1)
            throw BizException.of(ErrorCode.CONFLICT);
        return expected+1;
    }

    @Override public TableTokenVO rotateTableToken(String entity,String store,String table,String actor,
            RotateTableTokenReq req,String key) {
        if(req==null || req.expiresAt()==null || !req.expiresAt().isAfter(Instant.now())) bad();
        if(req.expiresAt().isAfter(Instant.parse("9999-12-31T23:59:59.999Z"))) bad();
        version(req.version());id(table);
        var expiry=req.expiresAt().truncatedTo(ChronoUnit.MILLIS);
        var secret=new AtomicReference<String>();
        command("ROTATE_TABLE_TOKEN",entity,store,actor,key,
                FoodCommandFingerprint.hash(table,req.version().toString(),expiry.toString()), () -> {
                    var row=tableAt(entity,store,table,req.version(),true);
                    var before=view(row);var now=UtcTime.nowTruncatedToMillis();long version=bumpVersion(row,actor);
                    revoke(entity,store,table,now,"ROTATED",actor);
                    String raw=randomToken("ft_");
                    var token=new FnbTableToken();token.setEntityNo(entity);token.setTokenNo(BizKey.next("FTOK"));
                    token.setTableNo(table);token.setTokenHash(Digests.sha256(raw.getBytes(StandardCharsets.UTF_8)));
                    token.setExpiresAt(UtcTime.of(expiry));token.setActiveSlot(1);
                    token.setVersion(0L);tokens.insert(token);
                    String op=tableEvent(row,actor,"ROTATE_TABLE_TOKEN",null,before,key);
                    secret.set(raw);
                    return new OperationResultVO(new OperationVO(op,"SUCCEEDED",version,table));
                });
        if(secret.get()==null) throw BizException.of(ErrorCode.CONFLICT);
        return new TableTokenVO(secret.get(),expiry);
    }
    @Override public OperationResultVO revokeTableToken(String entity,String store,String table,String actor,
            RevokeTableTokenReq req,String key) {
        if(req==null) bad();version(req.version());id(table);String reason=text(req.reason(),255);
        return command("REVOKE_TABLE_TOKEN",entity,store,actor,key,
                FoodCommandFingerprint.hash(table,req.version().toString(),reason), () -> {
                    var row=tableAt(entity,store,table,req.version(),false);
                    var before=view(row);long version=bumpVersion(row,actor);
                    revoke(entity,store,table,UtcTime.nowTruncatedToMillis(),reason,actor);
                    String op=tableEvent(row,actor,"REVOKE_TABLE_TOKEN",reason,before,key);
                    return new OperationResultVO(new OperationVO(op,"SUCCEEDED",version,table));
                });
    }
    @Override public DiningSessionTableVO resolveTableToken(String raw) {
        // A valid hashed credential is the authority here, not a platform SELF account column.
        return DataScopeContext.executeWithoutScope(() -> resolveCredentialTable(raw));
    }
    private DiningSessionTableVO resolveCredentialTable(String raw) {
        var token=validToken(raw,false);
        var found=tables.selectList(Wrappers.<FnbTable>lambdaQuery().eq(FnbTable::getEntityNo,token.getEntityNo())
                .eq(FnbTable::getTableNo,token.getTableNo()).eq(FnbTable::getStatus,"ACTIVE").last("LIMIT 1"));
        if(found.isEmpty()) throw BizException.of(ErrorCode.FOOD_TABLE_CODE_INVALID);
        var row=found.getFirst();
        return new DiningSessionTableVO(row.getEntityNo(),row.getStoreNo(),row.getTableNo(),
                token.getExpiresAt().toInstant(ZoneOffset.UTC));
    }
    @Override public DiningSessionVO startSession(String entity,String store,String buyer,StartDiningSessionReq req,
            String key) {
        return DataScopeContext.executeWithoutScope(() -> startCredentialSession(entity,store,buyer,req,key));
    }
    private DiningSessionVO startCredentialSession(String entity,String store,String buyer,StartDiningSessionReq req,
            String key) {
        if(req==null) bad();
        if(req.deviceCredential()!=null && !req.deviceCredential().isBlank()) throw BizException.of(ErrorCode.FORBIDDEN);
        if(buyer!=null) id(buyer);
        var target=resolveTableToken(req.tableToken());
        if(!target.entityNo().equals(entity) || !target.storeNo().equals(store)) throw BizException.of(ErrorCode.NOT_FOUND);
        String actor=buyer==null ? "GUEST":buyer;
        var seating=seating(entity,store);
        var raw=new AtomicReference<String>();var expiry=new AtomicReference<Instant>();
        var label=new AtomicReference<String>();
        var joined=new AtomicReference<String>();var result0=new AtomicReference<String>();
        var result=command("START_DINING_SESSION",entity,store,actor,key,
                FoodCommandFingerprint.hash(req.tableToken(),buyer==null ? "":buyer), () -> {
                    var table=tableAt(entity,store,target.tableNo(),null,true);
                    // 待清的桌子还没准备好，等店员确认已清台再让客人入桌；码是好的，不回「桌码失效」
                    if(FnbTable.TO_CLEAN.equals(table.getTurnoverState())) throw BizException.of(ErrorCode.CONFLICT);
                    label.set(table.getName()==null || table.getName().isBlank() ? table.getCode():table.getName());
                    var token=validToken(req.tableToken(),true);
                    if(!token.getEntityNo().equals(entity) || !token.getTableNo().equals(target.tableNo()))
                        throw BizException.of(ErrorCode.NOT_FOUND);
                    Instant end=Instant.now().plus(30,ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS);
                    if(end.isAfter(target.expiresAt())) end=target.expiresAt();
                    var session=new FnbGuestSession();session.setEntityNo(entity);session.setStoreNo(store);
                    session.setTableNo(target.tableNo());session.setSessionNo(BizKey.next("FGSS"));session.setBuyerNo(buyer);
                    String access=randomToken("fs_");
                    session.setTokenHash(Digests.sha256(access.getBytes(StandardCharsets.UTF_8)));session.setExpiresAt(UtcTime.of(end));
                    session.setScope("[\"TABLE_MENU\"]");session.setVersion(0L);
                    // 先付后吃不建预点单：同桌扫码的人共用一辆挂在桌上的车（TDD-餐饮先付堂食 §2.1）。
                    if(seating.prepay()) session.setScope("[\"TABLE_MENU\",\"TABLE_CART\"]");
                    if(seating.postpay()) {
                        // 只读不锁：读完后预点单被关，挂上去的会话使用时会被拒，关单事件也会撤它。
                        var seated=seatedAt(entity,target.tableNo());
                        var open=openChecksAt(entity,store,seated);
                        // 占着桌却没有开着的单：正在结账，或付清了人还没走。这时开台必定被占台挡下，不能说是空桌。
                        if(open.isEmpty()) result0.set(seated.isEmpty() ? "NO_CHECK":"TABLE_BUSY");
                        else if(seating.autoJoin() && open.size()==1) {
                            session.setCheckNo(open.getFirst());session.setScope("[\"TABLE_MENU\",\"CHECK_CART\"]");
                            joined.set(open.getFirst());result0.set("JOINED");
                        } else result0.set("WAITING_STAFF");
                    }
                    sessions.insert(session);
                    sessionChanged(session,session.getCheckNo(),"JOINED");
                    String op=sessionEvent(session,actor,"START_DINING_SESSION",key);
                    raw.set(access);expiry.set(end);
                    return new OperationResultVO(new OperationVO(op,"SUCCEEDED",0L,session.getSessionNo()));
                });
        if(raw.get()==null) throw BizException.of(ErrorCode.CONFLICT);
        return new DiningSessionVO(result.operation().resultRef(),raw.get(),expiry.get(),joined.get(),seating.scene(),
                result0.get(),"NO_CHECK".equals(result0.get()) && seating.guestOpens(),
                store,null,target.tableNo(),label.get());
    }
    @Override public OperationResultVO endSession(String session,String access,String buyer,String key) {
        return DataScopeContext.executeWithoutScope(() -> endCredentialSession(session,access,buyer,key));
    }
    @Override public CartSessionGrantVO authorizeSession(String entity,String store,String checkNo,String actor,
            AuthorizeCartSessionReq req,String key) {
        id(checkNo);if(req==null) bad();
        id(req.sessionNo());version(req.version());
        return DataScopeContext.executeWithoutScope(() -> command("GRANT_CART",entity,store,actor,key,
                FoodCommandFingerprint.hash(checkNo,req.sessionNo(),Long.toString(req.version())),
                CartSessionGrantVO.class,() -> grant(entity,store,checkNo,actor,req,key)));
    }
    /**
     * 只写会话表。读完预点单后它可能刚好被关：那样授权出去的会话在使用时会被拒
     * （购物车每次都再看预点单状态），关单事件也会把它撤掉，所以这里不为此去锁预点单。
     */
    private CartSessionGrantVO grant(String entity,String store,String checkNo,String actor,
            AuthorizeCartSessionReq req,String key) {
        var guest=sessions.selectOne(Wrappers.<FnbGuestSession>lambdaQuery().eq(FnbGuestSession::getEntityNo,entity)
                .eq(FnbGuestSession::getStoreNo,store).eq(FnbGuestSession::getSessionNo,req.sessionNo()));
        if(guest==null || guest.getTableNo()==null || guest.getRevokedAt()!=null || guest.getExpiresAt()==null
                || !guest.getExpiresAt().isAfter(UtcTime.nowTruncatedToMillis())) throw BizException.of(ErrorCode.NOT_FOUND);
        var check=checks.selectOne(Wrappers.<FnbCheck>lambdaQuery().eq(FnbCheck::getEntityNo,entity)
                .eq(FnbCheck::getStoreNo,store).eq(FnbCheck::getCheckNo,checkNo));
        if(check==null) throw BizException.of(ErrorCode.NOT_FOUND);
        if(!"OPEN".equals(check.getStatus()) || guest.getCheckNo()!=null && !checkNo.equals(guest.getCheckNo())
                || !Objects.equals(guest.getVersion(),req.version())
                || occupancies.activeForCheck(entity,checkNo).stream()
                        .noneMatch(o -> guest.getTableNo().equals(o.getTableNo())))
            throw BizException.of(ErrorCode.CONFLICT);
        var scope=new ArrayList<String>();
        JSON.readTree(guest.getScope()).forEach(node -> scope.add(node.asText()));
        if(!scope.contains("TABLE_MENU")) throw BizException.of(ErrorCode.NOT_FOUND);
        if(!scope.contains("CHECK_CART")) scope.add("CHECK_CART");
        int changed=sessions.update(null,Wrappers.<FnbGuestSession>lambdaUpdate()
                .eq(FnbGuestSession::getEntityNo,entity).eq(FnbGuestSession::getStoreNo,store)
                .eq(FnbGuestSession::getSessionNo,req.sessionNo()).eq(FnbGuestSession::getVersion,req.version())
                .isNull(FnbGuestSession::getRevokedAt)
                .set(FnbGuestSession::getCheckNo,checkNo).set(FnbGuestSession::getScope,JSON.writeValueAsString(scope))
                .set(FnbGuestSession::getVersion,req.version()+1).set(FnbGuestSession::getUpdatedBy,actor)
                .set(FnbGuestSession::getUpdatedAt,UtcTime.nowTruncatedToMillis()));
        if(changed!=1) throw BizException.of(ErrorCode.CONFLICT);
        audit(entity,store,"GUEST_SESSION",req.sessionNo(),actor,"GRANT_CART",null,key);
        sessionChanged(guest,checkNo,"JOINED");
        return new CartSessionGrantVO(req.sessionNo(),checkNo,req.version()+1);
    }
    @Override public PageData<WaitingSessionVO> waitingSessions(String entity,String store,
            SessionCommands.WaitingList query) {
        int page=query.page()==null ? 1:query.page();int size=query.size()==null ? 20:query.size();
        // 会话最长 30 分钟，只看近一天动过的，历史会话再多也走得上门店索引
        var filter=Wrappers.<FnbGuestSession>lambdaQuery().eq(FnbGuestSession::getEntityNo,entity)
                .eq(FnbGuestSession::getStoreNo,store).ge(FnbGuestSession::getUpdatedAt,LocalDateTime.now().minusDays(1))
                .isNotNull(FnbGuestSession::getTableNo).isNull(FnbGuestSession::getCheckNo)
                .isNull(FnbGuestSession::getRevokedAt).gt(FnbGuestSession::getExpiresAt,UtcTime.nowTruncatedToMillis())
                .notLike(FnbGuestSession::getScope,TABLE_CART).orderByAsc(FnbGuestSession::getId);
        var result=DataScopeContext.executeWithoutScope(() -> sessions.selectPage(new Page<>(page,size),filter));
        return PageData.of(result.getRecords().stream().map(DiningSessionServiceImpl::waiting).toList(),
                result.getTotal(),page,size);
    }
    /** 创建时间由公共填充按本机时区写入，到期时间则是 UTC，两者换算不同。 */
    private static WaitingSessionVO waiting(FnbGuestSession row) {
        return new WaitingSessionVO(row.getSessionNo(),row.getVersion(),row.getTableNo(),
                row.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant());
    }
    @Override public SessionRejectionVO rejectSession(String entity,String store,String actor,
            SessionCommands.Reject req,String key) {
        return DataScopeContext.executeWithoutScope(() -> command("REJECT_SESSION",entity,store,actor,key,
                FoodCommandFingerprint.hash(req.sessionNo(),req.version().toString()),
                SessionRejectionVO.class,() -> reject(entity,store,actor,req,key)));
    }
    /** 作废会话并把范围记成已拒绝：和清台、换码撤掉的区分开，换人换键再拒绝也得到同一结果。 */
    private SessionRejectionVO reject(String entity,String store,String actor,SessionCommands.Reject req,String key) {
        var guest=guest(entity,store,req.sessionNo());
        if(guest!=null && hasScope(guest.getScope(),REJECTED)) return rejection(guest);
        if(guest==null || guest.getTableNo()==null || guest.getRevokedAt()!=null || !guest.getExpiresAt().isAfter(UtcTime.nowTruncatedToMillis())
                || hasScope(guest.getScope(),TABLE_CART)) throw BizException.of(ErrorCode.NOT_FOUND);
        int changed=sessions.update(null,Wrappers.<FnbGuestSession>lambdaUpdate()
                .eq(FnbGuestSession::getEntityNo,entity).eq(FnbGuestSession::getSessionNo,req.sessionNo())
                .eq(FnbGuestSession::getVersion,req.version()).isNull(FnbGuestSession::getCheckNo)
                .isNull(FnbGuestSession::getRevokedAt)
                .set(FnbGuestSession::getRevokedAt,UtcTime.nowTruncatedToMillis())
                .set(FnbGuestSession::getScope,JSON.writeValueAsString(List.of(REJECTED)))
                .set(FnbGuestSession::getVersion,req.version()+1).set(FnbGuestSession::getUpdatedBy,actor)
                .set(FnbGuestSession::getUpdatedAt,LocalDateTime.now()));
        var latest=guest(entity,store,req.sessionNo());
        if(changed!=1) {
            // 两个店员同时拒绝：后到的看到的已经是拒绝结果
            if(hasScope(latest.getScope(),REJECTED)) return rejection(latest);
            throw BizException.of(ErrorCode.CONFLICT);
        }
        audit(entity,store,"GUEST_SESSION",req.sessionNo(),actor,"REJECT_SESSION",null,key);
        sessionChanged(latest,null,REJECTED);
        return rejection(latest);
    }
    private FnbGuestSession guest(String entity,String store,String session) {
        return sessions.selectOne(Wrappers.<FnbGuestSession>lambdaQuery().eq(FnbGuestSession::getEntityNo,entity)
                .eq(FnbGuestSession::getStoreNo,store).eq(FnbGuestSession::getSessionNo,session));
    }
    private static SessionRejectionVO rejection(FnbGuestSession row) {
        return new SessionRejectionVO(row.getSessionNo(),row.getVersion(),REJECTED);
    }
    @Override public CartSessionGrantVO openCheck(String session,String access,String buyer,int partySize,String key) {
        id(session);text(access,128);text(key,128);
        if(partySize<1 || partySize>99) bad();
        if(TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Dining command cannot join transaction");
        return DataScopeContext.executeWithoutScope(() -> openGuestCheck(session,access,buyer,partySize,key));
    }
    /**
     * 两步，中间不包事务：① 预点单服务开台（它自己先占台、再建预点单、失败回退，按键防重）；② 把会话挂上去。
     * ② 没做成（会话刚好被撤）时预点单已经开着，和店员开了台、客人还没扫码是同一个状态，不用回退。
     */
    private CartSessionGrantVO openGuestCheck(String session,String access,String buyer,int partySize,String key) {
        var row=sessions.selectOne(Wrappers.<FnbGuestSession>lambdaQuery().eq(FnbGuestSession::getSessionNo,session)
                .eq(FnbGuestSession::getTokenHash,Digests.sha256(access.getBytes(StandardCharsets.UTF_8))));
        if(row==null || row.getBuyerNo()!=null && !Objects.equals(row.getBuyerNo(),buyer) || row.getTableNo()==null
                || row.getRevokedAt()!=null || !row.getExpiresAt().isAfter(UtcTime.nowTruncatedToMillis())) throw BizException.of(ErrorCode.NOT_FOUND);
        if(renewal!=null) renewal.renew(row);
        if(row.getCheckNo()!=null) return new CartSessionGrantVO(session,row.getCheckNo(),row.getVersion());
        String entity=row.getEntityNo();String store=row.getStoreNo();
        var seating=seating(entity,store);
        if(!seating.postpay() || !seating.guestOpens() || checkService.get()==null) throw BizException.of(ErrorCode.FORBIDDEN);
        var table=tableAt(entity,store,row.getTableNo(),null,true);
        String actor=buyer==null ? session:buyer;
        // 桌上已经有人开了台：开台那一步会因占台冲突被拒，顾客重新扫码走加入。
        String checkNo=checkService.get().openCheck(entity,store,actor,new OpenCheckReq(List.of(table.getTableNo()),
                partySize,"POSTPAY",null,List.of(new TableVersionReq(table.getTableNo(),table.getVersion())),
                "EXCLUSIVE",List.of(),null),key).check().checkNo();
        var scope=new ArrayList<String>();
        JSON.readTree(row.getScope()).forEach(node -> scope.add(node.asText()));
        if(!scope.contains("CHECK_CART")) scope.add("CHECK_CART");
        tx.executeWithoutResult(status -> {
            int changed=sessions.update(null,Wrappers.<FnbGuestSession>lambdaUpdate()
                    .eq(FnbGuestSession::getEntityNo,entity).eq(FnbGuestSession::getSessionNo,session)
                    .eq(FnbGuestSession::getVersion,row.getVersion()).isNull(FnbGuestSession::getRevokedAt)
                    .isNull(FnbGuestSession::getCheckNo)
                    .set(FnbGuestSession::getCheckNo,checkNo)
                    .set(FnbGuestSession::getScope,JSON.writeValueAsString(scope))
                    .set(FnbGuestSession::getVersion,row.getVersion()+1).set(FnbGuestSession::getUpdatedBy,actor)
                    .set(FnbGuestSession::getUpdatedAt,UtcTime.nowTruncatedToMillis()));
            if(changed!=1) throw BizException.of(ErrorCode.CONFLICT);
            audit(entity,store,"GUEST_SESSION",session,actor,"GUEST_OPEN_CHECK",null,key);
            sessionChanged(row,checkNo,"JOINED");
        });
        return new CartSessionGrantVO(session,checkNo,row.getVersion()+1);
    }
    @Override public String startBuyerSession(String entity,String store,String buyer,String key) {
        id(buyer);
        return DataScopeContext.executeWithoutScope(() -> command("START_BUYER_SESSION",entity,store,buyer,key,
                FoodCommandFingerprint.hash(buyer), () -> {
                    var session=new FnbGuestSession();session.setEntityNo(entity);session.setStoreNo(store);
                    session.setSessionNo(BizKey.next("FGST"));session.setBuyerNo(buyer);
                    // 凭证是随机数的摘要、原文不外发：这条会话只认登录买家，凭证这一栏只是不留空。
                    session.setTokenHash(Digests.sha256(randomToken("fs_").getBytes(StandardCharsets.UTF_8)));
                    session.setScope("[\"CART_H5\"]");
                    session.setExpiresAt(UtcTime.nowTruncatedToMillis().plusMinutes(30));
                    session.setVersion(0L);
                    sessions.insert(session);
                    String op=sessionEvent(session,buyer,"START_BUYER_SESSION",key);
                    return new OperationResultVO(new OperationVO(op,"SUCCEEDED",0L,session.getSessionNo()));
                }).operation().resultRef());
    }
    /** 桌空出来（清台、换台后）：还没挂到预点单的会话不能再留着等下一桌客人用。 */
    @Override public List<String> tableCartSessions(String entity,String store,String tableNo) {
        id(entity);id(store);id(tableNo);
        var now=UtcTime.now();
        return DataScopeContext.executeWithoutScope(() -> sessions.selectList(Wrappers.<FnbGuestSession>lambdaQuery()
                        .eq(FnbGuestSession::getEntityNo,entity).eq(FnbGuestSession::getStoreNo,store)
                        .eq(FnbGuestSession::getTableNo,tableNo).isNull(FnbGuestSession::getCheckNo)
                        .isNull(FnbGuestSession::getRevokedAt).gt(FnbGuestSession::getExpiresAt,now)))
                .stream().filter(row -> hasScope(row.getScope(),TABLE_CART)).map(FnbGuestSession::getSessionNo).toList();
    }
    private static boolean hasScope(String scope,String code) {
        if(scope==null) return false;
        var tree=JSON.readTree(scope);
        // 有的库把 JSON 列读回成带引号的字符串，再解一层
        if(tree.isString()) tree=JSON.readTree(tree.asString());
        for(var node:tree) if(code.equals(node.asString())) return true;
        return false;
    }
    private static final String MOVE_SESSIONS="MOVE_PREPAY_SESSIONS";
    @Override public void moveUnseatedSessions(String entity,String store,String from,String to,String actor,
            String operationNo) {
        id(from);id(to);
        DataScopeContext.executeWithoutScope(() -> command(MOVE_SESSIONS,entity,store,actor,operationNo,
                FoodCommandFingerprint.hash(from,to),() -> {
                    // 上次其实搬成了、只是没等到结果：再撤一次会把刚搬过去的客人踢掉
                    if(sessionsMoved(entity,store,to,operationNo)) return moved(operationNo,to);
                    // 新桌原来扫了码的人不是这一桌的，不能看到换过来的单
                    sessions.update(null,unseated(entity,store,to,actor).set(FnbGuestSession::getRevokedAt,UtcTime.nowTruncatedToMillis()));
                    sessions.update(null,unseated(entity,store,from,actor).set(FnbGuestSession::getTableNo,to));
                    audit(entity,store,"TABLE",to,actor,MOVE_SESSIONS,null,operationNo);
                    publishSession(entity,store,null,to,null,"MOVED");
                    return moved(operationNo,to);
                }));
    }
    private boolean sessionsMoved(String entity,String store,String to,String operationNo) {
        return actions.selectCount(Wrappers.<FnbOperationReceipt>lambdaQuery()
                .eq(FnbOperationReceipt::getEntityNo,entity).eq(FnbOperationReceipt::getStoreNo,store)
                .eq(FnbOperationReceipt::getObjectType,"TABLE").eq(FnbOperationReceipt::getObjectNo,to)
                .eq(FnbOperationReceipt::getAction,MOVE_SESSIONS)
                .eq(FnbOperationReceipt::getRequestNo,requestNo(MOVE_SESSIONS,entity,store,operationNo)))>0;
    }
    private static OperationResultVO moved(String operationNo,String to) {
        return new OperationResultVO(new OperationVO(operationNo,"SUCCEEDED",0L,to));
    }
    private static LambdaUpdateWrapper<FnbGuestSession> unseated(String entity,String store,String table,String actor) {
        return Wrappers.<FnbGuestSession>lambdaUpdate().eq(FnbGuestSession::getEntityNo,entity)
                .eq(FnbGuestSession::getStoreNo,store).eq(FnbGuestSession::getTableNo,table)
                .isNull(FnbGuestSession::getCheckNo).isNull(FnbGuestSession::getRevokedAt)
                .set(FnbGuestSession::getUpdatedBy,actor).set(FnbGuestSession::getUpdatedAt,LocalDateTime.now());
    }
    @Override public int revokeUnseatedSessions(String entity,String store,String tableNo,String actor) {
        id(entity);id(store);id(tableNo);
        return revoked(entity,store,null,tableNo,() -> sessions.update(null,
                Wrappers.<FnbGuestSession>lambdaUpdate().eq(FnbGuestSession::getEntityNo,entity)
                        .eq(FnbGuestSession::getStoreNo,store).eq(FnbGuestSession::getTableNo,tableNo)
                        .isNull(FnbGuestSession::getCheckNo).isNull(FnbGuestSession::getRevokedAt)
                        .set(FnbGuestSession::getRevokedAt,UtcTime.nowTruncatedToMillis())
                        .set(FnbGuestSession::getUpdatedBy,actor==null ? "SYSTEM":actor)
                        .set(FnbGuestSession::getUpdatedAt,LocalDateTime.now())));
    }
    /** 一条带条件的更新，只动还没撤的；重复投递的事件再来一次也只是撤到零条。 */
    @Override public int revokeCheckSessions(String entity,String store,String checkNo,String actor) {
        id(entity);id(store);id(checkNo);
        return revoked(entity,store,checkNo,null,() -> sessions.update(null,
                Wrappers.<FnbGuestSession>lambdaUpdate().eq(FnbGuestSession::getEntityNo,entity)
                        .eq(FnbGuestSession::getStoreNo,store).eq(FnbGuestSession::getCheckNo,checkNo)
                        .isNull(FnbGuestSession::getRevokedAt).set(FnbGuestSession::getRevokedAt,UtcTime.nowTruncatedToMillis())
                        .set(FnbGuestSession::getUpdatedBy,actor==null ? "SYSTEM":actor)
                        .set(FnbGuestSession::getUpdatedAt,LocalDateTime.now())));
    }
    private OperationResultVO endCredentialSession(String session,String access,String buyer,String key) {
        id(session);text(access,128);
        var rows=sessions.selectList(Wrappers.<FnbGuestSession>lambdaQuery().eq(FnbGuestSession::getSessionNo,session)
                .eq(FnbGuestSession::getTokenHash,Digests.sha256(access.getBytes(StandardCharsets.UTF_8))).last("LIMIT 1"));
        if(rows.isEmpty() || rows.getFirst().getBuyerNo()!=null && !Objects.equals(rows.getFirst().getBuyerNo(),buyer)) throw BizException.of(ErrorCode.NOT_FOUND);
        var snapshot=rows.getFirst();String actor=buyer==null ? session:buyer;
        return command("END_DINING_SESSION",snapshot.getEntityNo(),snapshot.getStoreNo(),actor,key,
                FoodCommandFingerprint.hash(session,access), () -> {
                    var row=sessions.selectList(Wrappers.<FnbGuestSession>lambdaQuery()
                            .eq(FnbGuestSession::getEntityNo,snapshot.getEntityNo())
                            .eq(FnbGuestSession::getSessionNo,session)
                            .eq(FnbGuestSession::getTokenHash,Digests.sha256(access.getBytes(StandardCharsets.UTF_8)))
                            .last("LIMIT 1 FOR UPDATE")).getFirst();
                    if(row.getRevokedAt()!=null || !row.getExpiresAt().isAfter(UtcTime.nowTruncatedToMillis()))
                        throw BizException.of(ErrorCode.NOT_FOUND);
                    if(row.getRevokedAt()==null) {
                        row.setRevokedAt(UtcTime.nowTruncatedToMillis());
                        if(sessions.updateById(row)!=1) throw BizException.of(ErrorCode.CONFLICT);
                    }
                    sessionChanged(row,row.getCheckNo(),"LEFT");
                    String op=sessionEvent(row,actor,"END_DINING_SESSION",key);
                    return new OperationResultVO(new OperationVO(op,"SUCCEEDED",row.getVersion(),session));
                });
    }
    private FnbTableToken validToken(String raw,boolean lock) {
        text(raw,128);
        var rows=tokens.selectList(Wrappers.<FnbTableToken>lambdaQuery()
                .eq(FnbTableToken::getTokenHash,Digests.sha256(raw.getBytes(StandardCharsets.UTF_8)))
                .last(lock ? "LIMIT 1 FOR UPDATE":"LIMIT 1"));
        if(rows.isEmpty()) throw BizException.of(ErrorCode.NOT_FOUND);
        var token=rows.getFirst();
        // 换过、撤过、到期的码客人重扫也没用，和「不是我们的码」分开说
        if(token.getRevokedAt()!=null || !token.getExpiresAt().isAfter(UtcTime.nowTruncatedToMillis()))
            throw BizException.of(ErrorCode.FOOD_TABLE_CODE_INVALID);
        return token;
    }
    private void revoke(String entity,String store,String table,LocalDateTime now,String reason,String actor) {
        tokens.update(null,Wrappers.<FnbTableToken>lambdaUpdate().eq(FnbTableToken::getEntityNo,entity)
                .eq(FnbTableToken::getTableNo,table).isNull(FnbTableToken::getRevokedAt)
                .set(FnbTableToken::getRevokedAt,now).set(FnbTableToken::getActiveSlot,null).set(FnbTableToken::getRevokedReason,reason).set(FnbTableToken::getUpdatedAt,LocalDateTime.now())
                .set(FnbTableToken::getUpdatedBy,actor));
        sessions.update(null,Wrappers.<FnbGuestSession>lambdaUpdate().eq(FnbGuestSession::getEntityNo,entity)
                .eq(FnbGuestSession::getStoreNo,store).eq(FnbGuestSession::getTableNo,table)
                .isNull(FnbGuestSession::getRevokedAt).set(FnbGuestSession::getRevokedAt,now).set(FnbGuestSession::getUpdatedAt,LocalDateTime.now())
                .set(FnbGuestSession::getUpdatedBy,actor));
    }
    private OperationResultVO command(String action,String entity,String store,String actor,String key,String hash,
            Supplier<OperationResultVO> work) {
        return command(action,entity,store,actor,key,hash,OperationResultVO.class,work);
    }
    private <T> T command(String action,String entity,String store,String actor,String key,String hash,
            Class<T> type,Supplier<T> work) {
        id(entity);id(store);id(actor);text(key,128);
        if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Dining command cannot join transaction");
        try {
            return idem.execute(key,FoodCommandFingerprint.scope(action,entity,store),actor,hash,
                    type,() -> tx.execute(status -> work.get()));
        } catch(ConcurrencyFailureException | DuplicateKeyException conflict) { throw BizException.of(ErrorCode.CONFLICT); }
    }
    private String tableEvent(FnbTable row,String actor,String action,String reason,TableVO before,String key) {
        String op=audit(row.getEntityNo(),row.getStoreNo(),"TABLE",row.getTableNo(),actor,action,reason,key);
        return op;
    }
    private OutboxPublisher events;
    /** 装上后，入桌、离桌、撤会话发「入桌变了」（{@link FoodSessionChanged}），给同步推送用；没装配时不发。 */
    @Autowired(required=false)
    public void setSessionEvents(@Qualifier("foodOutboxPublisher") OutboxPublisher publisher) {
        events=publisher;
    }
    /** 在调用方的事务里发；有预点单的按预点单排序，没有的按桌。 */
    private void sessionChanged(FnbGuestSession row,String checkNo,String action) {
        publishSession(row.getEntityNo(),row.getStoreNo(),checkNo,row.getTableNo(),row.getSessionNo(),action);
    }
    private void publishSession(String entity,String store,String checkNo,String tableNo,String session,String action) {
        if(events==null) return;
        events.publish(new FoodSessionChanged(entity,store,checkNo,tableNo,session,action),
                new PublishOptions(checkNo!=null ? "FOOD_CHECK:"+checkNo : "FOOD_TABLE:"+tableNo,1));
    }
    /** 批量撤会话：撤到了才发一条 {@code REVOKED}（不带会话号），和撤销同一个事务。 */
    private int revoked(String entity,String store,String checkNo,String tableNo,Supplier<Integer> update) {
        return DataScopeContext.executeWithoutScope(() -> {
            if(events==null) return update.get();
            return Objects.requireNonNull(tx.execute(status -> {
                int count=update.get();
                if(count>0) publishSession(entity,store,checkNo,tableNo,null,"REVOKED");
                return count;
            }));
        });
    }
    private String sessionEvent(FnbGuestSession row,String actor,String action,String key) {
        String op=audit(row.getEntityNo(),row.getStoreNo(),"GUEST_SESSION",row.getSessionNo(),actor,action,null,key);
        return op;
    }
    private String audit(String entity,String store,String type,String object,String actor,String action,String reason,String key) {
        var row=new FnbOperationReceipt();row.setEntityNo(entity);row.setStoreNo(store);row.setOperationNo(BizKey.next("FACT"));
        row.setObjectType(type);row.setObjectNo(object);row.setOperatorNo(actor);row.setAction(action);row.setReason(reason);
        row.setRequestNo(requestNo(action,entity,store,key));
        actions.insert(row);return row.getOperationNo();
    }
    private static String requestNo(String action,String entity,String store,String key) {
        return FoodCommandFingerprint.hash(FoodCommandFingerprint.scope(action,entity,store),key);
    }
    private static TableVO view(FnbTable row) {
        return new TableVO(row.getTableNo(),row.getStoreNo(),row.getAreaNo(),row.getCode(),row.getName(),row.getCapacity(),
                row.getSortNo(),row.getStatus(),row.getTurnoverState(),row.getResourceNo(),row.getVersion());
    }
    private static String randomToken(String prefix) {
        byte[] bytes=new byte[32];RANDOM.nextBytes(bytes);
        return prefix+Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    private static void version(Long value) { if(value==null || value<0) bad(); }
    private static void id(String value) { text(value,32); }
    private static String text(String value,int max) {
        if(value==null || value.isBlank() || value.length()>max) bad();return value.trim();
    }
    private static void bad() { throw BizException.of(ErrorCode.BAD_REQUEST); }
}
