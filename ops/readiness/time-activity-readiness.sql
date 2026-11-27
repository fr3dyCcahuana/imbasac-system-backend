-- Read-only preflight; execute against the intended database before enabling this optional module.
BEGIN READ ONLY;
SET LOCAL statement_timeout='5s';
SELECT current_database() AS database, current_user AS connection_user;
SELECT t.name, to_regclass(t.name) IS NOT NULL AS exists
FROM (VALUES ('time_activity_enrollment'),('time_activity_team_scope'),('time_activity_observation'),
 ('time_activity_policy'),('time_activity_enrollment_period'),('time_activity_change'),
 ('time_activity_note'),('time_activity_operation_event')) t(name);
SELECT p.name,p.domain FROM permissions p WHERE p.name IN
 ('VIEW_TIME_SELF','VIEW_TIME_TEAM','MANAGE_TIME_SETTINGS','EXPORT_TIME_ACTIVITY') ORDER BY p.name;
SELECT a.attname AS payment_column,format_type(a.atttypid,a.atttypmod) AS type
FROM pg_attribute a WHERE a.attrelid=to_regclass('accounts_receivable_payment')
 AND a.attnum>0 AND NOT a.attisdropped AND a.attname IN ('id','ar_id','amount','paid_at');
COMMIT;
