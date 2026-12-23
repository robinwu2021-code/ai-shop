package ai.neargo.shop.storedvalue.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.PersonPort;
import ai.neargo.shop.spi.user.PersonPort.PersonView;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.AccountPageVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.AccountVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.MyRecordPageVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.MyRecordVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.MyStoreVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.RecordPageVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.RecordVO;
import ai.neargo.shop.storedvalue.entity.SvAccount;
import ai.neargo.shop.storedvalue.entity.SvVoucher;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.AccountMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.VoucherMapper;
import ai.neargo.shop.storedvalue.service.StoredValueCurrency;
import ai.neargo.shop.storedvalue.service.StoredValueCustomers;
import ai.neargo.shop.storedvalue.service.StoredValueLedger;
import ai.neargo.shop.storedvalue.service.StoredValueQueryService;
import ai.neargo.shop.storedvalue.service.StoredValueTimes;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

@Service
public class StoredValueQueryServiceImpl implements StoredValueQueryService {

    private static final String TENANT = StoredValueLedger.TENANT;

    private final AccountMapper accounts;
    private final VoucherMapper vouchers;
    private final StoredValueLedger ledger;
    private final StoredValueCustomers customers;
    private final StoredValueCurrency currencies;
    private final PersonPort people;
    private final MerchantQueryPort merchants;

    public StoredValueQueryServiceImpl(AccountMapper accounts, VoucherMapper vouchers, StoredValueLedger ledger,
            StoredValueCustomers customers, StoredValueCurrency currencies, PersonPort people,
            MerchantQueryPort merchants) {
        this.accounts = accounts;
        this.vouchers = vouchers;
        this.ledger = ledger;
        this.customers = customers;
        this.currencies = currencies;
        this.people = people;
        this.merchants = merchants;
    }

    // ---- 店员 ----

    @Override
    public AccountPageVO accounts(String entityNo, String storeNo, String phoneTail, String cursor, int size) {
        LambdaQueryWrapper<SvAccount> q = inStore(entityNo, storeNo);
        if (phoneTail != null && !phoneTail.isBlank()) {
            List<String> persons = people.findByPhoneTail(phoneTail);
            if (persons.isEmpty()) return new AccountPageVO(List.of(), null);
            q.in(SvAccount::getCustomerNo, persons);
        }
        Long before = before(cursor);
        List<SvAccount> rows = accounts.selectList(q.lt(before != null, SvAccount::getId, before)
                .orderByDesc(SvAccount::getId).last("LIMIT " + (size + 1)));
        List<SvAccount> page = rows.size() > size ? rows.subList(0, size) : rows;
        Map<String, String> phones = people.matchPhones(page.stream().map(SvAccount::getCustomerNo).toList(), null)
                .stream().collect(Collectors.toMap(PersonView::personNo, PersonView::phoneMasked));
        return new AccountPageVO(page.stream().map(a -> view(a, phones.get(a.getCustomerNo()))).toList(),
                rows.size() > size ? Long.toString(page.getLast().getId()) : null);
    }

    @Override
    public AccountVO account(String entityNo, String storeNo, String accountNo) {
        SvAccount a = accounts.selectOne(inStore(entityNo, storeNo).eq(SvAccount::getAccountNo, accountNo));
        if (a == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return view(a, phone(a.getCustomerNo()));
    }

    @Override
    public AccountVO accountOf(String entityNo, String storeNo, String actorNo, String customerRef, String memberNo) {
        String person = customers.require(entityNo, storeNo, actorNo, customerRef, memberNo);
        String currency = currencies.of(storeNo).currency();
        SvAccount a = ledger.find(person, entityNo, storeNo, currency);
        return a == null ? new AccountVO(null, phone(person), SvAccount.ACTIVE, currency, 0, 0, 0, 0)
                : view(a, phone(person));
    }

    @Override
    public RecordPageVO records(String entityNo, String storeNo, String accountNo, String cursor, int size) {
        account(entityNo, storeNo, accountNo);
        List<SvVoucher> rows = page(List.of(accountNo), cursor, size);
        List<SvVoucher> page = rows.size() > size ? rows.subList(0, size) : rows;
        return new RecordPageVO(page.stream().map(StoredValueQueryServiceImpl::view).toList(),
                next(rows, page));
    }

    @Override
    public RecordVO record(String entityNo, String storeNo, String recordNo) {
        SvVoucher v = voucher(recordNo);
        if (!v.getEntityNo().equals(entityNo) || !v.getStoreNo().equals(storeNo)) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return view(v);
    }

    // ---- 顾客 ----

    @Override
    public List<MyStoreVO> myStores(String userNo) {
        List<SvAccount> mine = mine(userNo, null);
        Map<String, String> names = storeNames(mine.stream().map(SvAccount::getStoreNo).distinct().toList());
        return mine.stream().map(a -> new MyStoreVO(a.getStoreNo(), names.get(a.getStoreNo()), a.getCurrency(),
                a.balance())).toList();
    }

    @Override
    public MyRecordPageVO myRecords(String userNo, String storeNo, String cursor, int size) {
        List<String> accountNos = mine(userNo, storeNo).stream().map(SvAccount::getAccountNo).toList();
        if (accountNos.isEmpty()) return new MyRecordPageVO(List.of(), null);
        List<SvVoucher> rows = page(accountNos, cursor, size);
        List<SvVoucher> page = rows.size() > size ? rows.subList(0, size) : rows;
        String name = storeNames(List.of(storeNo)).get(storeNo);
        return new MyRecordPageVO(page.stream().map(v -> mine(v, name)).toList(), next(rows, page));
    }

    @Override
    public MyRecordVO myRecord(String userNo, String recordNo) {
        SvVoucher v = voucher(recordNo);
        if (mine(userNo, v.getStoreNo()).stream().noneMatch(a -> a.getAccountNo().equals(v.getAccountNo()))) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return mine(v, storeNames(List.of(v.getStoreNo())).get(v.getStoreNo()));
    }

    // ---- 公共 ----

    /** 没绑手机号的人没有人档，也就没有账户 */
    private List<SvAccount> mine(String userNo, String storeNo) {
        return people.findByUser(userNo).map(PersonView::personNo).map(person -> accounts.selectList(
                Wrappers.<SvAccount>lambdaQuery().eq(SvAccount::getTenantNo, TENANT)
                        .eq(SvAccount::getCustomerNo, person).eq(storeNo != null, SvAccount::getStoreNo, storeNo)
                        .orderByDesc(SvAccount::getId))).orElseGet(List::of);
    }

    private List<SvVoucher> page(List<String> accountNos, String cursor, int size) {
        Long before = before(cursor);
        return vouchers.selectList(Wrappers.<SvVoucher>lambdaQuery().eq(SvVoucher::getTenantNo, TENANT)
                .in(SvVoucher::getAccountNo, accountNos).lt(before != null, SvVoucher::getId, before)
                .orderByDesc(SvVoucher::getId).last("LIMIT " + (size + 1)));
    }

    private static String next(List<SvVoucher> rows, List<SvVoucher> page) {
        return rows.size() > page.size() ? Long.toString(page.getLast().getId()) : null;
    }

    private static Long before(String cursor) {
        if (cursor == null || cursor.isBlank()) return null;
        try {
            return Long.valueOf(cursor);
        } catch (NumberFormatException e) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    private SvVoucher voucher(String recordNo) {
        SvVoucher v = vouchers.selectOne(Wrappers.<SvVoucher>lambdaQuery().eq(SvVoucher::getTenantNo, TENANT)
                .eq(SvVoucher::getVoucherNo, recordNo));
        if (v == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return v;
    }

    private static LambdaQueryWrapper<SvAccount> inStore(String entityNo, String storeNo) {
        return Wrappers.<SvAccount>lambdaQuery().eq(SvAccount::getTenantNo, TENANT)
                .eq(SvAccount::getEntityNo, entityNo).eq(SvAccount::getStoreNo, storeNo);
    }

    private Map<String, String> storeNames(List<String> storeNos) {
        return storeNos.isEmpty() ? Map.of() : merchants.storeNames(storeNos);
    }

    private String phone(String personNo) {
        return people.find(personNo).map(PersonView::phoneMasked).orElse(null);
    }

    private static AccountVO view(SvAccount a, String phone) {
        return new AccountVO(a.getAccountNo(), phone, a.getStatus(), a.getCurrency(), a.balance(), a.available(),
                a.getPrincipalAmount(), a.getBonusAmount());
    }

    private static RecordVO view(SvVoucher v) {
        return new RecordVO(v.getVoucherNo(), v.getAccountNo(), v.getBizType(), v.getTitle(), v.getBizNo(),
                v.getOrderNo(), v.getOperatorNo(), v.getCurrency(), delta(v), v.getPrincipalDeltaAmount(),
                v.getBonusDeltaAmount(), after(v), StoredValueTimes.millis(v.getOccurredAt()));
    }

    private static MyRecordVO mine(SvVoucher v, String storeName) {
        return new MyRecordVO(v.getVoucherNo(), v.getBizType(), v.getTitle(), v.getStoreNo(), storeName,
                v.getOrderNo(), v.getCurrency(), delta(v), after(v), StoredValueTimes.millis(v.getOccurredAt()));
    }

    private static long delta(SvVoucher v) {
        return v.getPrincipalDeltaAmount() + v.getBonusDeltaAmount();
    }

    private static long after(SvVoucher v) {
        return v.getAfterPrincipalAmount() + v.getAfterBonusAmount();
    }
}
