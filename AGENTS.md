# health-tracker-aws (backend on AWS)

A version of the Health Tracker backend meant to run on AWS, instead of the current one on Google Cloud
(`../health-tracker`: Firestore + Cloud Run). See `../CLAUDE.md` for the overall project.

It is at an early stage: `GET /ping`, weight measurements (`/api/v1/weights`, in DynamoDB) and reminders
(`/api/v1/reminders`, DynamoDB + EventBridge Scheduler + SQS, sent by email through SNS), deployed to AWS
Lambda behind API Gateway (REST API) with AWS SAM (`template.yaml`), with SnapStart. There is no
authentication yet (see `common/CurrentUser`): until Cognito arrives, the whole API needs an API key (see
below). CI (`.github/workflows/ci.yml`) runs `./mvnw -B verify` on every pull request.

## Stack

- Java 25, Spring Boot 4.2 (`spring-boot-starter-webmvc`, validation), Lombok, Maven wrapper.
- Runs on AWS Lambda (`java25`, arm64) behind API Gateway, through `aws-serverless-java-container-springboot4`
  (handler `SpringDelegatingLambdaContainerHandler`, `MAIN_CLASS` env var). Tomcat is excluded from the
  webmvc starter, so there is no embedded server. Decided services: Lambda + API Gateway + DynamoDB + SQS +
  EventBridge Scheduler + SNS + CloudWatch alarms; Cognito is planned for authentication.
- API key: `Auth.ApiKeyRequired` covers the whole API, so every call needs the header `x-api-key`
  (otherwise 403). SAM creates a `PER_API` usage plan (200 requests per day, rate 5 / burst 10, on top of
  the stage's `MethodSettings` throttling) and one key, logical id `ApiApiKey`; the stack outputs its id
  (`ApiKeyId`), never its value. `scripts/aws-vars.ps1` reads the value into `$ApiKey` and `$Headers`
  (`Invoke-RestMethod ... -Headers $Headers`). It is temporary protection, not authentication: a key
  meters and throttles, it identifies no user.
- Reminders: `POST /api/v1/reminders` saves the item and creates one EventBridge Scheduler one-time schedule
  (`at(...)` in UTC, named after the reminder id, group `SCHEDULER_GROUP`, deleted after it runs) that at
  `dueAt` sends `{"reminderId", "userId"}` to the SQS queue `RemindersQueue` with the role `SchedulerRole`;
  deliveries it cannot make go to `SchedulerDlq`. A second Lambda, `reminder/ReminderWorker`, consumes the
  queue (dead-letter queue `RemindersDlq` after 3 receives). It is a plain `RequestHandler` without the
  Spring context (Jackson 3 mapper in a static field) and reports bad messages through `batchItemFailures`
  (`ReportBatchItemFailures`) instead of throwing.
- Worker flow, per message: `find(userId, reminderId)`; missing (deleted after it was scheduled) or
  already `SENT` (duplicate delivery: SQS is at least once) -> logged, done, no email; `SCHEDULED` ->
  `ReminderNotifier.send` (`SnsReminderNotifier`: publish to `NotificationsTopic`, ASCII subject
  "Health Tracker reminder", body with the text and `dueAt` in `DISPLAY_TIME_ZONE`), then
  `ReminderRepository.markSent` (conditional: exists and `SCHEDULED`; sets `SENT`, `sentAt`, version + 1).
  Send first, then mark: a failure in between gives a duplicate email, never a lost one. If `markSent`'s
  condition fails, another delivery already marked it: logged, done. Any other error (DynamoDB, SNS) goes to
  `batchItemFailures`, so the message is retried and ends in `RemindersDlq` after 3 receives. Logs carry
  ids only, never the reminder text.
- The worker builds its own clients (`DynamoDbClient`, `SnsClient`, `url-connection-client`, region from
  `AWS_REGION`), `ReminderRepository` and `SnsReminderNotifier` in its public no-arg constructor, once per
  execution environment; it reads `REMINDERS_TABLE`, `NOTIFICATIONS_TOPIC_ARN` and `DISPLAY_TIME_ZONE`
  there and never in static initializers. Tests use the package-private constructor (repository, notifier,
  `Clock`). Its IAM role has only `dynamodb:GetItem` / `UpdateItem` on `RemindersTable` and `sns:Publish` on
  the topic.
- Notifications: `NotificationsTopic` (SNS, no KMS key: CloudWatch alarms cannot publish to a topic
  encrypted with `aws/sns`) with one email subscription to the address in the SSM parameter
  `/health-tracker/notification-email` (template parameter `NotificationEmail`; the address is never in
  the repo, and SNS sends a confirmation email that must be clicked once). The same topic gets reminder
  emails and the alarms `RemindersDlqAlarm` and `SchedulerDlqAlarm` (maximum of
  `ApproximateNumberOfMessagesVisible` above 0 in that DLQ over 5 minutes; missing data is not breaching;
  `ALARM` and `OK` both notify).
- Item and schedule cannot be written atomically, so `ReminderService` orders the steps: create writes the
  item, then the schedule, and if the schedule fails deletes the item again (compensation) and returns 503;
  delete removes the item, then the schedule, and only logs a failure to cancel it (still 204: the worker
  must ignore reminders that no longer exist).
- DynamoDB through the AWS SDK v2 low-level client (`DynamoDbClient`, `url-connection-client`), one bean in
  `common/DynamoDbConfig`; EventBridge Scheduler the same way (`SchedulerClient`, `common/SchedulerConfig`).
  Table names, ARNs and the schedule group come from environment variables set in `template.yaml`.
- "Now" comes from the `Clock` bean (`common/ClockConfig`), so tests fix it instead of using the real time.
- Base package: `dev.rafatoba.health_tracker_aws`.

## Commands

- Build and test: `./mvnw verify` (on Windows PowerShell: `.\mvnw.cmd verify`).
- No local server (Tomcat is excluded): test through MockMvc and `LambdaHandlerTest`.
- Repository tests run against DynamoDB Local in-process (`DynamoDBLocal` test dependency, no Docker); the
  build copies its sqlite4java native libraries to `target/native-libs`.
- Configuration has no defaults in `application.properties` (`AWS_REGION`, `WEIGHTS_TABLE`,
  `REMINDERS_TABLE`, `REMINDERS_QUEUE_ARN`, `SCHEDULER_GROUP`, `SCHEDULER_ROLE_ARN`, `SCHEDULER_DLQ_ARN`): a
  missing variable stops the app at startup. On Lambda they come from the environment (`template.yaml`);
  tests get them from `systemPropertyVariables` of `maven-surefire-plugin` in `pom.xml`. The worker does
  not use Spring: it reads its own variables (see above) and fails at init if one is missing.
- Deploy: `sam build && sam deploy` (first time `sam deploy --guided`; needs JDK 25 locally; the SSM
  parameter `/health-tracker/notification-email` must exist first), then `GET <ApiUrl>ping` with the
  `x-api-key` header (`. .\scripts\aws-vars.ps1` loads `$ApiUrl` and `$Headers`). Logs:
  `sam logs --stack-name <stack> --tail`. Tear down: `sam delete`.

## Data model (DynamoDB)

- One table per resource, provisioned capacity (Always Free covers 25 RCU / 25 WCU per region, shared by
  all tables; the weights and reminders tables use 5 / 5 each).
- Partition key `userId`, sort key `id` (random UUID): get, update and delete by key. Lists by date use a
  local secondary index with sort key on the date (`byMeasuredAt` for weights, queried newest first;
  `byDueAt` for reminders, soonest first).
- Dates are stored as ISO-8601 UTC text with fixed millis (`common/SortableInstant`), so text order is
  time order. The list cursor (`common/PageCursor`) is the base64 of `sortKey|id`; the partition key always
  comes from the caller, never from the cursor.
- Code shape per resource: `XRepository` has one method per access pattern and only builds requests;
  `XItemMapper` translates between the record and the DynamoDB item (attribute names, types, keys, cursor).
  Lists take `(uid, common/ListQuery)`; key conditions are built with `common/KeyCondition`, which keeps the
  expression, names and values consistent.
- Update and delete use `attribute_exists(id)` conditions, so a missing id gives 404 instead of an upsert or
  a silent success.
- Optimistic locking: every item has a numeric `version` (1 on create, +1 on each update). `PUT` is a single
  conditional `UpdateItem` (`version = :expected`, no read before) with `ReturnValuesOnConditionCheckFailure`
  to tell 404 (no item) from 412 (item changed). Items without `version` (written before this) read as
  version 0 and are matched with `attribute_not_exists(version)`.
- Writes return the item as stored, not as received (dates are truncated to millis when stored, for
  example): `UpdateItem` with `ReturnValues.ALL_NEW` (no read capacity), and `create` maps back the exact
  item it wrote, since `PutItem` cannot return the new item.
- Reminders have an optional `sentAt` (stored only once sent; `null` in the API while `SCHEDULED`).
- Until authentication exists, `CurrentUser` returns the fixed uid `demo-user`; anyone with the API key acts
  as that user, so the API must not hold real health data.

## Conventions

- Unless a decision for this repo says otherwise, follow the conventions of `../health-tracker/CLAUDE.md`
  (one package per feature, uid from the JWT, Problem Details errors, `/api/v1/...`, cursor pagination,
  three tests per resource), replacing the Firestore/GCP specifics with their AWS equivalents.
  Ask the user before choosing new AWS services (authentication is still undecided).
- Every resource has three tests, mirroring `weight`: `XServiceTest` (Mockito, the caller's uid is passed
  through), `XControllerTest` (standalone MockMvc with `ApiExceptionHandler` and a mocked `CurrentUser`)
  and `XRepositoryTest` (DynamoDB Local, including cross-user isolation, order and pagination).
- Versions travel as standard HTTP headers, not in the body: `GET`, `POST` and `PUT` return `ETag: "<version>"`;
  `PUT` must send `If-Match: "<version>"` (`common/ETags`). Missing header gives 428, a stale version 412.
  A browser client will need the API to expose `ETag` in CORS (`Access-Control-Expose-Headers`).
- `POST` returns 201 with a relative `Location` (`weights/{id}`): behind API Gateway Spring sees neither
  the real host nor the stage, so an absolute URL built in the app would be wrong.
- Git: repo `rafatoba/health-tracker-aws`. Work on a branch and open a PR; don't push to `main`.

## Agent files

- `AGENTS.md` (this file) holds the instructions for every coding agent (Claude Code, Mistral Vibe, ...).
  `CLAUDE.md` only imports it (`@AGENTS.md`); put shared instructions here, not there.
- Skills live in `.agents/skills/<name>/SKILL.md` (read by Mistral Vibe). Claude Code only reads
  `.claude/skills/`, so each skill there is a short stub pointing to the `.agents/` one.
- Before saying a change is done, follow the `verification` skill.
- Hooks run `scripts/verify.sh` at the end of each agent turn: the `Stop` hook in `.claude/settings.json`
  (Claude Code) and the `post_agent` hook in `.vibe/hooks.toml` (Mistral Vibe). If there are uncommitted
  changes to `src/`, `pom.xml` or the Maven wrapper, it runs `./mvnw verify` and, if it fails, sends the
  end of the log back to the agent. Keep both hook files pointing to the same script.
