# health-tracker-aws
Repo for the backend of my health tracker application running on an AWS environment.

## Tracing

Both Lambda functions and the API Gateway stage `dev` send traces to AWS X-Ray (`template.yaml`). See them
in the CloudWatch console, region `eu-north-1`: **X-Ray traces > Trace Map** for the service graph and
**X-Ray traces > Traces** for single requests. `ApiFunction` uses SnapStart, so a cold start shows a
`Restore` subsegment instead of `Initialization`. Reminder deliveries appear as separate traces of
`ReminderWorkerFunction`, because EventBridge Scheduler does not propagate the trace header.

List the traces of the last 10 minutes (PowerShell):

```powershell
$end = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
aws xray get-trace-summaries --start-time ($end - 600) --end-time $end --region eu-north-1 --query "TraceSummaries[].{id:Id,seconds:ResponseTime,url:Http.HttpURL}"
```
