package ai.neargo.shop.storedvalue.service;

import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.AccountPageVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.AccountVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.MyRecordPageVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.MyRecordVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.MyStoreVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.RecordPageVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.RecordVO;
import java.util.List;

/** 余额与流水。店员只看本店的，顾客只看自己的；充值、付款的开关关了也能看。 */
public interface StoredValueQueryService {

    /** @param phoneTail 手机号后四位，空 = 全部 */
    AccountPageVO accounts(String entityNo, String storeNo, String phoneTail, String cursor, int size);

    AccountVO account(String entityNo, String storeNo, String accountNo);

    /** 柜台上认出来的顾客在本店的账户；没办过储值也返回，余额为 0 */
    AccountVO accountOf(String entityNo, String storeNo, String actorNo, String customerRef, String memberNo);

    RecordPageVO records(String entityNo, String storeNo, String accountNo, String cursor, int size);

    RecordVO record(String entityNo, String storeNo, String recordNo);

    /** 我在哪些店有余额 */
    List<MyStoreVO> myStores(String userNo);

    MyRecordPageVO myRecords(String userNo, String storeNo, String cursor, int size);

    MyRecordVO myRecord(String userNo, String recordNo);
}
