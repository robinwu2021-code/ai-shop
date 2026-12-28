-- 只读。使用 mysql --batch --skip-column-names 导出，保留原始字段顺序。
SELECT t.table_schema, t.table_name, t.table_type,
       c.column_name, c.column_type, c.is_nullable, c.column_key
FROM information_schema.tables t
JOIN information_schema.columns c USING (table_schema, table_name)
WHERE t.table_schema IN ('n_base', 'n_trade_full', 'n_member', 'n_industry',
                         'n_mall', 'n_service', 'n_secret')
ORDER BY t.table_schema, t.table_name, c.ordinal_position;
