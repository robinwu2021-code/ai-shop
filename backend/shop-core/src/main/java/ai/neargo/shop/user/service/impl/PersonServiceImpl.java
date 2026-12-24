package ai.neargo.shop.user.service.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Phones;
import ai.neargo.shop.user.entity.UsrPerson;
import ai.neargo.shop.user.entity.UsrPersonMergeLog;
import ai.neargo.shop.user.mapper.UserMappers.PersonMapper;
import ai.neargo.shop.user.mapper.UserMappers.PersonMergeLogMapper;
import ai.neargo.shop.user.service.PersonService;
import ai.neargo.shop.user.service.PhoneCrypto;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** 见 {@link PersonService}。 */
@Service
public class PersonServiceImpl implements PersonService {

    private static final Logger log = LoggerFactory.getLogger(PersonServiceImpl.class);

    private final PersonMapper personMapper;
    private final PersonMergeLogMapper mergeLogMapper;
    private final PhoneCrypto crypto;
    private final ai.neargo.shop.user.mapper.UserMappers.UserMapper userMapper;
    /**
     * 绑定成功后通知会员域把线索转正。
     *
     * <p>走 spi 而不是直接依赖 member 包 —— 域间不得互相 import，这条由 ArchitectureTest 守着。
     * 用 ObjectProvider 是因为它可能还没实现（分阶段上线），缺了也不该让登录挂掉。
     */
    private final org.springframework.beans.factory.ObjectProvider<
            ai.neargo.shop.spi.member.MemberEventPort> memberEvents;

    /** 人档随账号注销一起作废。取值与 {@code UserServiceImpl.STATUS_DEREGISTERED} 一致 */
    /** 一条 IN 带多少个账号 */
    private static final int LINKED_CHUNK = 500;
    private static final String DEREGISTERED_ACCOUNT = "DEREGISTERED";
    /** 人档自己的状态：已随账号注销 */
    private static final String DEREGISTERED = "DEREGISTERED";

    public PersonServiceImpl(PersonMapper personMapper, PersonMergeLogMapper mergeLogMapper,
                             PhoneCrypto crypto,
                             ai.neargo.shop.user.mapper.UserMappers.UserMapper userMapper,
                             org.springframework.beans.factory.ObjectProvider<
                                     ai.neargo.shop.spi.member.MemberEventPort> memberEvents) {
        this.personMapper = personMapper;
        this.mergeLogMapper = mergeLogMapper;
        this.crypto = crypto;
        this.userMapper = userMapper;
        this.memberEvents = memberEvents;
    }

    /**
     * <b>刻意不加 {@code @Transactional}</b>：这里的「插入撞唯一键就回读」在事务里会把
     * 外层事务标成 rollback-only，于是方法正常返回、提交时却抛 UnexpectedRollbackException ——
     * 表现是登录 500，而日志里看不出跟人档有关。这一段本来也只有单条语句，不需要事务。
     */
    @Override
    public UsrPerson resolveOrCreateByPhone(String phone) {
        String hash = crypto.hash(phone);
        if (hash == null) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        UsrPerson exist = byPhone(phone);
        if (exist != null) {
            return exist;
        }
        UsrPerson p = new UsrPerson();
        p.setPersonNo(BizKey.next(BizKey.PERSON));
        p.setPhoneHash(hash);
        p.setPhoneEnc(crypto.encrypt(phone));
        p.setPhoneTail(crypto.tail(phone));
        p.setStatus(UsrPerson.ACTIVE);
        try {
            personMapper.insert(p);
        } catch (DuplicateKeyException e) {
            /*
             * 两个请求同时给同一个号建档 —— 唯一键挡下之后**回读那一份**，不是报错。
             * 商家在店里一边录一边有人下单，这个并发是常态。
             */
            UsrPerson raced = byPhone(phone);
            if (raced == null) {
                throw e;
            }
            return raced;
        }
        return p;
    }

    @Override
    public Optional<UsrPerson> findByPhone(String phone) {
        String hash=crypto.hash(phone);
        if(hash==null)throw BizException.of(ErrorCode.BAD_REQUEST);
        return ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(()->
                Optional.ofNullable(byPhone(phone)).filter(p->UsrPerson.ACTIVE.equals(p.getStatus())));
    }

    @Override
    public int countLinked(Collection<String> userNos) {
        List<String> all = List.copyOf(userNos);
        long linked = 0;
        for (int i = 0; i < all.size(); i += LINKED_CHUNK) {
            linked += personMapper.selectCount(Wrappers.<UsrPerson>lambdaQuery()
                    .in(UsrPerson::getUserNo, all.subList(i, Math.min(i + LINKED_CHUNK, all.size())))
                    .eq(UsrPerson::getStatus, UsrPerson.ACTIVE));
        }
        return Math.toIntExact(linked);
    }

    @Override
    public Optional<UsrPerson> findByUser(String userNo) {
        if (userNo == null || userNo.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(personMapper.selectOne(Wrappers.<UsrPerson>lambdaQuery()
                .eq(UsrPerson::getUserNo, userNo)
                .eq(UsrPerson::getStatus, UsrPerson.ACTIVE)
                .last("limit 1")));
    }

    @Override
    public java.util.List<UsrPerson> findByUsers(Collection<String> userNos) {
        return userNos.isEmpty() ? java.util.List.of() : personMapper.selectList(Wrappers.<UsrPerson>lambdaQuery()
                .in(UsrPerson::getUserNo, userNos).eq(UsrPerson::getStatus, UsrPerson.ACTIVE));
    }

    @Override
    public java.util.List<String> findByPhoneTail(String phoneTail) {
        if (phoneTail == null || phoneTail.length() != 4) {
            return java.util.List.of();
        }
        return ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(() ->
                personMapper.selectList(com.baomidou.mybatisplus.core.toolkit.Wrappers
                                .<UsrPerson>lambdaQuery()
                                .eq(UsrPerson::getPhoneTail, phoneTail))
                        .stream().map(UsrPerson::getPersonNo).toList());
    }

    @Override
    public Optional<String> revealPhone(String personNo) {
        /*
         * **绕过数据域**：人档按定义就是跨商家的 —— 一个人在几家店都可能有会员身份，
         * 按商家裁一刀正好毁掉「查这个人是谁」这件事。归属由调用方的权限码保证。
         */
        return ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(() ->
                        Optional.ofNullable(personMapper.selectOne(Wrappers.<UsrPerson>lambdaQuery()
                                .eq(UsrPerson::getPersonNo, personNo).last("limit 1"))))
                .map(UsrPerson::getPhoneEnc)
                .map(crypto::decrypt)
                // 解不开时返回 empty 而不是空串：调用方要能分出「没这个人」和「解不开」
                .filter(x -> !x.isBlank());
    }

    @Override
    public String maskedPhone(UsrPerson p) {
        if (p == null) {
            return null;
        }
        String raw;
        try {
            raw = crypto.decrypt(p.getPhoneEnc());
        } catch (IllegalStateException e) {
            raw = null;
        }
        return raw == null || raw.isBlank()
                ? ai.neargo.shop.common.Masks.tail(p.getPhoneTail())
                : ai.neargo.shop.common.Masks.phone(raw);
    }

    @Override
    public java.util.List<UsrPerson> matchPhones(java.util.List<String> personNos,String query){
        if(personNos==null||personNos.isEmpty())return java.util.List.of();
        if(personNos.size()>200)throw ai.neargo.shop.common.BizException.of(ai.neargo.shop.common.ErrorCode.BAD_REQUEST);
        return personMapper.selectList(Wrappers.<UsrPerson>lambdaQuery().in(UsrPerson::getPersonNo,personNos).eq(UsrPerson::getStatus,UsrPerson.ACTIVE))
                .stream().filter(p->{
                    if(query==null)return true;
                    if(p.getPhoneTail()!=null&&p.getPhoneTail().startsWith(query))return true;
                    if(p.getPhoneEnc()==null)return false;
                    try{String phone=crypto.decrypt(p.getPhoneEnc());return phone!=null&&(phone.startsWith(query)||phone.endsWith(query));}catch(RuntimeException unavailable){return false;}
                }).toList();
    }

    @Override
    public Optional<UsrPerson> find(String personNo) {
        if (personNo == null || personNo.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(personMapper.selectOne(Wrappers.<UsrPerson>lambdaQuery()
                .eq(UsrPerson::getPersonNo, personNo).last("limit 1")));
    }

    @Override
    public Optional<UsrPerson> bindOnLogin(String userNo, String phone) {
        return bind(userNo, phone, false);
    }

    @Override
    public Optional<UsrPerson> bindPhone(String userNo, String phone) {
        return bind(userNo, phone, true);
    }

    /**
     * @param explicit 用户主动发起的绑定。冲突时抛；隐式（登录）时只告警并跳过 ——
     *                 登录是他要进门，不是他要绑号，不该为此把人关在外面
     */
    private Optional<UsrPerson> bind(String userNo, String phone, boolean explicit) {
        String hash = crypto.hash(phone);
        if (userNo == null || userNo.isBlank() || hash == null) {
            // 微信登录没授权手机号：没有人档，也就不是任何商家的会员。这不是错误
            return Optional.empty();
        }
        UsrPerson byPhone = byPhone(phone);

        // A 这个号还没有人档：建一份、直接绑上
        if (byPhone == null) {
            UsrPerson p = resolveOrCreateByPhone(phone);
            p.setUserNo(userNo);
            personMapper.updateById(p);
            claimMembers(p.getPersonNo());
            return Optional.of(p);
        }
        // 已经是他自己的：什么都不用做（每次登录都会走到这里）
        if (userNo.equals(byPhone.getUserNo())) {
            return Optional.of(byPhone);
        }
        // C 绑着另一个账号：拒绝。允许自动合并等于「知道你手机号就能把你的账号并过来」
        if (byPhone.getUserNo() != null && !byPhone.getUserNo().isBlank()) {
            /*
             * 例外：那个账号已经注销（或干脆不存在了）。
             * 正常路径下注销会主动解绑（见 deregister），这里是**兜底** ——
             * 有一条历史脏数据，就会有一个人永远登不进来，而错误长得像「系统开小差」。
             */
            if (accountGone(byPhone.getUserNo())) {
                log.info("[person] 手机号原绑的账号 {} 已注销，改绑到 {}", byPhone.getUserNo(), userNo);
                byPhone.setUserNo(userNo);
                personMapper.updateById(byPhone);
                return Optional.of(byPhone);
            }
            log.warn("[person] 手机号已绑账号 {}，账号 {} 想绑同一个号 —— 不改绑{}",
                    byPhone.getUserNo(), userNo, explicit ? "，告知用户" : "，跳过（登录不受影响）");
            if (explicit) {
                throw BizException.of(ErrorCode.PERSON_PHONE_TAKEN);
            }
            return Optional.empty();
        }
        // B 有人档、没绑过账号（商家早就录过他）：直接绑，**不需要合并任何会员关系**
        byPhone.setUserNo(userNo);
        personMapper.updateById(byPhone);
        log.info("[person] 线索档 {} 被本人认领（账号 {}）", byPhone.getPersonNo(), userNo);
        claimMembers(byPhone.getPersonNo());
        return Optional.of(byPhone);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public void deregister(String userNo) {
        findByUser(userNo).ifPresent(p -> {
            /*
             * 让出手机号：不让的话，他用同一个号回来会撞唯一键，
             * 而那个错误长得像「系统开小差」，跟注销一点关系都看不出来。
             */
            p.setPhoneHash("deregistered:" + p.getPersonNo());
            p.setPhoneEnc(null);
            p.setPhoneTail(null);
            p.setUserNo(null);
            p.setStatus(DEREGISTERED);
            personMapper.update(null, Wrappers.<UsrPerson>lambdaUpdate()
                    .eq(UsrPerson::getPersonNo, p.getPersonNo())
                    .set(UsrPerson::getPhoneHash, p.getPhoneHash())
                    // 显式 set null：updateById 默认跳过 null 字段，那样个人信息一个也抹不掉
                    .set(UsrPerson::getPhoneEnc, null)
                    .set(UsrPerson::getPhoneTail, null)
                    .set(UsrPerson::getUserNo, null)
                    .set(UsrPerson::getStatus, DEREGISTERED));
            log.info("[person] 账号 {} 注销，人档 {} 解绑并让出手机号", userNo, p.getPersonNo());
        });
    }

    /**
     * 通知会员域把这份人档下的线索会员转正。
     *
     * <p><b>失败只记日志</b>：转正是派生动作，而这里在登录链路上 ——
     * 会员没转正明天还能补，登录挂掉是事故。
     */
    private void claimMembers(String personNo) {
        try {
            var port = memberEvents.getIfAvailable();
            if (port != null) {
                port.onPersonBound(personNo);
            }
        } catch (RuntimeException e) {
            log.warn("[person] 线索转正失败 person={}：{}", personNo, e.toString());
        }
    }

    /** 那个账号还在不在、是不是已注销。查不到也当「没了」—— 兜底而不是纠结 */
    private boolean accountGone(String userNo) {
        var acc = userMapper.selectOne(Wrappers.<ai.neargo.shop.user.entity.UsrAccount>lambdaQuery()
                .eq(ai.neargo.shop.user.entity.UsrAccount::getUserNo, userNo).last("limit 1"));
        return acc == null || DEREGISTERED_ACCOUNT.equals(acc.getStatus());
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public void merge(String fromPersonNo, String toPersonNo, String reason,
                      int affectedMembers, String operatorNo) {
        if (fromPersonNo == null || fromPersonNo.equals(toPersonNo)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        UsrPerson from = find(fromPersonNo).orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        find(toPersonNo).orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        if (UsrPerson.MERGED.equals(from.getStatus())) {
            return;     // 幂等：重复合并是空操作
        }
        from.setStatus(UsrPerson.MERGED);
        from.setMergedInto(toPersonNo);
        /*
         * 源档的手机号哈希要**让出来**：否则那个号永远查不到新档，
         * 而唯一键也会挡住这个人日后换回旧号。留 phone_tail 供排查。
         */
        from.setPhoneHash("merged:" + from.getPersonNo());
        personMapper.updateById(from);

        UsrPersonMergeLog logRow = new UsrPersonMergeLog();
        logRow.setFromPersonNo(fromPersonNo);
        logRow.setToPersonNo(toPersonNo);
        logRow.setReason(reason);
        logRow.setAffectedMembers(affectedMembers);
        logRow.setOperatorNo(operatorNo);
        logRow.setMergedAt(System.currentTimeMillis());
        mergeLogMapper.insert(logRow);
        log.warn("[person] 人档合并 {} → {}（{}），影响会员关系 {} 条",
                fromPersonNo, toPersonNo, reason, affectedMembers);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public void changePhone(String userNo, String newPhone) {
        String hash = crypto.hash(newPhone);
        if (userNo == null || userNo.isBlank() || hash == null) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        UsrPerson mine = findByUser(userNo).orElse(null);
        UsrPerson target = byPhone(newPhone);
        if (target != null && target.getUserNo() != null && !target.getUserNo().isBlank()
                && !userNo.equals(target.getUserNo()) && !accountGone(target.getUserNo())) {
            throw BizException.of(ErrorCode.PERSON_PHONE_TAKEN);
        }
        if (mine == null) {
            bind(userNo, newPhone, true);
            return;
        }
        if (target != null && !target.getPersonNo().equals(mine.getPersonNo())) {
            // The lead's own phone hash is released by merge, so the account's person can take it.
            merge(target.getPersonNo(), mine.getPersonNo(), "PHONE_CHANGE", 0, userNo);
        }
        mine.setPhoneHash(hash);
        mine.setPhoneEnc(crypto.encrypt(newPhone));
        mine.setPhoneTail(crypto.tail(newPhone));
        personMapper.updateById(mine);
        claimMembers(mine.getPersonNo());
    }

    /**
     * 先按原样精确找，找不到再试同一个台湾号的其他写法。
     *
     * <p>店员在柜台输入 {@code 0912345678}，顾客自己注册时是 {@code +886912345678}，两种写法的哈希不同。
     * 只按原样找，同一个人会有两份人档：会员一直停在线索，发不了券，也停用不了。
     * 不改哈希口径：库里已有的行都按原样算过，一改就全对不上。
     */
    private UsrPerson byPhone(String phone) {
        UsrPerson exact = byHash(crypto.hash(phone));
        if (exact != null) {
            return exact;
        }
        for (String alias : Phones.taiwanAliases(phone)) {
            UsrPerson found = byHash(crypto.hash(alias));
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private UsrPerson byHash(String hash) {
        return personMapper.selectOne(Wrappers.<UsrPerson>lambdaQuery()
                .eq(UsrPerson::getPhoneHash, hash).last("limit 1"));
    }
}
