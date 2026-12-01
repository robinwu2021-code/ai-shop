package ai.neargo.shop.product.service;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.product.dto.SpuStdVO;
import java.util.List;

/** 平台标准品查询：商家扫码/搜索建品（{@code GET /biz/spu-std}）、运营端列表、建品时取单条。 */
public interface StandardGoodsService {

    /** 商家侧：只出启用的；条码精确、标题与关键词模糊；按被引用次数排序，limit 越界取 20 */
    List<SpuStdVO> search(String keyword, String categoryNo, int limit);

    /** 运营端分页：可含已归档，可按出处筛 */
    PageData<SpuStdVO> list(String keyword, String categoryNo, String source, boolean showArchived, long page, long size);

    /** 不存在返回 null */
    SpuStdVO find(String stdNo);
}
