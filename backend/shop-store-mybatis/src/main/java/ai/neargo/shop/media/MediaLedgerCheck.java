package ai.neargo.shop.media;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.stereotype.Component;

/**
 * 启动时读一次图片记账表：绑错库、没建表、缺列都当场起不来，不等到商家上传才失败
 * （TDD-图片记账换到服务库 AC4）。
 */
@Component
public class MediaLedgerCheck implements InitializingBean {

    private final SysMediaAssetMapper assets;

    public MediaLedgerCheck(SysMediaAssetMapper assets) {
        this.assets = assets;
    }

    @Override
    public void afterPropertiesSet() {
        try {
            // 列出实体的全部列，一行都不取
            assets.selectList(Wrappers.<SysMediaAsset>lambdaQuery().last("LIMIT 0"));
        } catch (BadSqlGrammarException e) {
            throw new IllegalStateException("图片记账表 file_media_asset 读不了，上传图片会全部失败："
                    + "shop.modules.media.datasource 要绑到有这张表的平台服务库（默认 service）", e);
        }
    }
}
