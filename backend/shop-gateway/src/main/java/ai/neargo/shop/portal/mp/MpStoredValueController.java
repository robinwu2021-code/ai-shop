package ai.neargo.shop.portal.mp;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.MyRecordPageVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.MyRecordVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.MyStoreVO;
import ai.neargo.shop.storedvalue.service.StoredValueQueryService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 顾客自己的储值余额与流水。 */
@Validated
@Profile("api")
@RestController
public class MpStoredValueController {

    private final StoredValueQueryService queries;

    public MpStoredValueController(StoredValueQueryService queries) {
        this.queries = queries;
    }

    @GetMapping("/mp/stored-value/store/list")
    public List<MyStoreVO> stores() {
        return queries.myStores(SecurityUtils.currentUserNo());
    }

    @GetMapping("/mp/stored-value/record/list")
    public MyRecordPageVO records(@RequestParam @NotBlank @Size(max = 32) String storeNo,
                                  @RequestParam(required = false) @Size(max = 20) String cursor,
                                  @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return queries.myRecords(SecurityUtils.currentUserNo(), storeNo, cursor, size);
    }

    @GetMapping("/mp/stored-value/record/get")
    public MyRecordVO record(@RequestParam @NotBlank @Size(max = 32) String recordNo) {
        return queries.myRecord(SecurityUtils.currentUserNo(), recordNo);
    }
}
