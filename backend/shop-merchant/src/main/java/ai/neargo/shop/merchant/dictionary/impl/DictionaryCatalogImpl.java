package ai.neargo.shop.merchant.dictionary.impl;

import ai.neargo.shop.merchant.dictionary.DictionaryCatalog;
import ai.neargo.shop.merchant.dictionary.entity.SysAuthCode;
import ai.neargo.shop.merchant.dictionary.mapper.DictionaryMappers.SysAuthCodeMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class DictionaryCatalogImpl implements DictionaryCatalog {

    private final SysAuthCodeMapper authCodes;

    public DictionaryCatalogImpl(SysAuthCodeMapper authCodes) {
        this.authCodes = authCodes;
    }

    @Override
    public List<SysAuthCode> enabledAuthCodes() {
        return authCodes.selectList(Wrappers.<SysAuthCode>lambdaQuery()
                .eq(SysAuthCode::getEnabled, true).orderByAsc(SysAuthCode::getSort));
    }
}
