-- 打印请求受阻原因码列宽（TDD-打印模块迁移与受阻原因码列宽）：prn_request.block_code 原来 32 位，代码最长写 40 位
-- （print.sourceRefundCompositionUnsupported），严格模式下插入报错，打印请求落不下来。加宽到 64，与旧迁移 V582 一致。只改列宽，不改数据。
ALTER TABLE prn_request
  MODIFY COLUMN `block_code` varchar(64) DEFAULT NULL COMMENT '受阻原因码，如 NO_PRINTER 未配置打印机';
