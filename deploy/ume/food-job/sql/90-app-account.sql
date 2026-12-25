-- 应用帐号：商城（ai-shop-v2-beauty）与调度进程（ai-shop-v2-job）共用，两个都在 .81。
-- __JOB_APP_PASSWORD__ 由 db.sh 换成现场生成的口令，仓库里不放真口令。
-- 只给 n_job 的读写，不给建表改表：表由执行人用 root 建，应用两边都关 Flyway。DELETE 只用于清 30 天前的 job_log。
CREATE USER 'job_app'@'192.168.3.81' IDENTIFIED BY '__JOB_APP_PASSWORD__';
GRANT SELECT, INSERT, UPDATE, DELETE ON n_job.* TO 'job_app'@'192.168.3.81';
