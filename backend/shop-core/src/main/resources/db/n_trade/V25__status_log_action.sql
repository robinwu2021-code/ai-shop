-- 操作纪录的固定代号与可变参数（TDD-线上单当面收款与备注取消 §2.10）：端上按代号翻译，label 原文照旧写。只加两列可空列，旧行不回填。
ALTER TABLE `ord_status_log`
  ADD COLUMN `action_code` varchar(40) DEFAULT NULL COMMENT '操作代号，取值见 OrderLogAction；这一列之前的旧行为空' AFTER `label`,
  ADD COLUMN `action_params` text DEFAULT NULL COMMENT '操作的可变参数，JSON 对象，键见代号表；没有参数为空' AFTER `action_code`;
