-- Target n_industry. Match the current default contract without rebuilding populated tables.
ALTER TABLE fnb_banquet_attendance_confirmation ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE fnb_banquet_plan ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE fnb_course ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE fnb_custody ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE fnb_custody_movement ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE fnb_kitchen_ticket ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE fnb_queue_ticket ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE fnb_service_entitlement ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE fnb_service_entitlement_event ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE fnb_table ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
ALTER TABLE fnb_table_area ALTER COLUMN tenant_no SET DEFAULT 'MAIN';
