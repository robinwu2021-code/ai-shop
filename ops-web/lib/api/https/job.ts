// 覆盖范围：定时任务（P-17.1）。七个口，读三写四。
import type { JobLogRow, JobRow } from "@/lib/types";
import { client } from "../http-client";
import type { JobApi } from "../contracts/job";

export const jobHttp: JobApi = {
  listJobs: () => client.get<JobRow[]>("/ops/jobs"),
  getJob: (name) => client.get<JobRow>("/ops/job", { jobName: name }),
  listJobLogs: (q) =>
    client.get<JobLogRow[]>("/ops/job/logs", { jobName: q.name, page: q.page ?? 1, size: q.size ?? 50 }),
  enableJob: (name) => client.post<JobRow>("/ops/job/enable", { jobName: name }),
  disableJob: (name) => client.post<JobRow>("/ops/job/disable", { jobName: name }),
  updateJobCron: (name, cron) =>
    client.post<JobRow>("/ops/job/cron", { jobName: name, cron }),
  triggerJob: (name) => client.post<JobRow>("/ops/job/trigger", { jobName: name }),
};
