# health-tracker-aws (backend on AWS)

A version of the Health Tracker backend meant to run on AWS, instead of the current one on Google Cloud
(`../health-tracker`: Firestore + Cloud Run). See `../CLAUDE.md` for the overall project.

It is at an early stage: `GET /ping`, weight measurements (`/api/v1/weights`, in DynamoDB) and reminders
(`/api/v1/reminders`, DynamoDB + EventBridge Scheduler + SQS, sent by email through SNS), deployed to AWS
Lambda behind API Gateway (REST API) with AWS SAM (`template.yaml`), with SnapStart. The whole API needs a
Cognito access token with the scope `health-tracker/api` (see below). CI (`.github/workflows/ci.yml`) runs `./mvnw -B verify` on every pull request.

## Stack

- Java 25, Spring Boot 4.2 (`spring-boot-starter-webmvc`, validation), Lombok, Maven wrapper.
- Runs on AWS Lambda (`java25`, arm64) behind API Gateway, through `aws-serverless-java-container-springboot4`
  (handler `SpringDelegatingLambdaContainerHandler`, `MAIN_CLASS` env var). Tomcat is excluded from the
  webmvc starter, so there is no embedded server. Decided services: Lambda + API Gateway + DynamoDB + SQS +
  EventBridge Scheduler + SNS + CloudWatch alarms + Cognito + X-Ray + CodeDeploy (canary deployments).
- SnapStart only works on published versions, so API Gateway calls `ApiFunction` through the alias `live`
  (`AutoPublishAlias`), never `$LATEST`. Keep `AutoPublishAliasAllProperties: true`: by default SAM publishes
  a new version only when the code, `Environment`, `MemorySize` or `SnapStart` change, so any other setting
  (`Tracing: Active`, for example) would stay in `$LATEST` while `live` keeps the previous version.
  `ReminderWorkerFunction` has no alias or SnapStart: it runs `$LATEST`.
- Canary deployments: `DeploymentPreference` on `ApiFunction` (`Canary10Percent5Minutes`) makes CodeDeploy
  move `live` to the new version: first the `PreTraffic` hook, then 10% of the requests for 5 minutes, then
  the rest. If the hook reports `Failed` or `ApiLiveErrorsAlarm` goes off, `live` goes back to the previous
  version and the stack rolls back. The worker has no canary (no alias).
- The hook is `PreTrafficHookFunction` (`deployment/PreTrafficHook`, same jar, plain `RequestHandler` without
  the Spring context). It invokes the new version (`NEW_VERSION_ARN`, from `!Ref ApiFunction.Version`) with an
  API Gateway event for `GET /ping`, expects `statusCode` 200 and always reports `Succeeded` or `Failed` with
  `codedeploy:PutLifecycleEventHookExecutionStatus`, also after an exception: otherwise CodeDeploy waits up to
  an hour. Keep its timeout (60 s) above its Lambda client's (35 s), and that above `ApiFunction`'s (30 s).
  Its name must start with `CodeDeployHook_`: the CodeDeploy role SAM creates can only invoke those. It must
  have no `AutoPublishAlias` or `DeploymentPreference`. If `GET /ping` changes, change the hook too.
- Authentication: Cognito user pool `UserPool` (tier `ESSENTIALS`, email as username, only admins create
  users, passwords of 12+ characters; don't change it: replacing the pool would lose the users and their
  `sub`) and app client `UserPoolClient` (no secret; flows `ALLOW_USER_SRP_AUTH` and
  `ALLOW_REFRESH_TOKEN_AUTH`; OAuth: only the `code` flow, scopes `openid`, `email` and
  `health-tracker/api`, identity provider `COGNITO`, callback URL `http://localhost:8765/callback`;
  `PreventUserExistenceErrors`; ID and access tokens last 60 minutes, the refresh token 1 day).
- OAuth: `UserPoolResourceServer` (identifier `health-tracker`) defines a single scope, `api`: the API has
  a single route (`{proxy+}` ANY), and with several scopes on a method one match is enough, so more scopes
  would restrict nothing. `UserPoolDomain` (prefix `rafatoba-health-tracker-dev`, `ManagedLoginVersion: 2`)
  serves managed login and the `/oauth2/*` endpoints at the stack output `LoginBaseUrl`
  (`https://<prefix>.auth.<region>.amazoncognito.com`). `ManagedLoginBranding` assigns Cognito's default
  style to the client (`UseCognitoProvidedValues`): without a style, the sign-in page does not work. A new
  callback URL (for example the web app's) goes in `CallbackURLs`.
- The API's `DefaultAuthorizer` is a Cognito authorizer on the pool with `AuthorizationScopes:
  [health-tracker/api]`, so every route needs `Authorization: Bearer <access token>` with that scope
  (otherwise 401 from API Gateway, before Lambda runs; an ID token is rejected too). The stage's
  `MethodSettings` still throttle.
- API Gateway validates the token and passes its claims in the request context. `common/CurrentUser`
  reads them from the request attribute `RequestReader.API_GATEWAY_CONTEXT_PROPERTY`
  (`AwsProxyRequestContext` -> `getAuthorizer().getClaims().getSubject()`): the uid is the `sub` claim,
  the same in the access and the ID token (`CognitoClaimsLambdaTest` covers both). The access token has no
  `email` or `aud` (it has `client_id`, `scope` and `username`): don't read the email from the claims.
  `getUserPrincipal()` is always null with `SpringDelegatingLambdaContainerHandler`, so don't use it. If the
  context, the authorizer, the claims or the `sub` is missing, it throws `UnauthenticatedException` (401
  Problem Details); there is never a default user. No Spring Security: the app trusts API Gateway, so the
  function must only be invoked through it.
- Users: `aws cognito-idp admin-create-user` (Cognito emails a temporary password; the first sign-in gets
  the `NEW_PASSWORD_REQUIRED` challenge until a permanent password is set, for example with
  `admin-set-user-password --permanent`; managed login also asks for the new password). `scripts/aws-vars.ps1`
  loads `$UserPoolId`, `$ClientId` and `$LoginUrl`; `Connect-HealthTracker` (no parameters, no AWS
  credentials; Windows PowerShell 5.1 and PowerShell 7) signs in with authorization code + PKCE: random
  `code_verifier` (32 bytes, base64url) and `S256` challenge, random `state`, an `HttpListener` on
  `http://localhost:8765/` opened before the browser goes to `/oauth2/authorize` (with `prompt=login`, so
  it can switch users), waits up to 3 minutes for `/callback` (other paths get 404), checks `state` and
  `error`, always closes the listener, then posts the code and verifier to `/oauth2/token`. It leaves the
  token response in `$Tokens` (`access_token`, `id_token`, `refresh_token`, `expires_in`) and the access
  token header in `$Headers` (`Invoke-RestMethod ... -Headers $Headers`), printing no token, code or
  verifier.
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
  `ApproximateNumberOfMessagesVisible` above 0 in that DLQ over 5 minutes) and `ApiLiveErrorsAlarm` (any
  Lambda `Errors` on the alias `live` in 1 minute: exceptions and timeouts, not the 5xx responses Spring
  returns). In all of them missing data is not breaching, and `ALARM` and `OK` both notify.
- Tracing: AWS X-Ray, set only in `template.yaml`: `Tracing: Active` in `Globals.Function` (every function;
  SAM adds `AWSXrayWriteOnlyAccess` to each role, so add no X-Ray policy by hand) and `TracingEnabled: true`
  on `Api` (the `dev` stage records its segment and passes the trace header to Lambda). No X-Ray SDK,
  OpenTelemetry or CloudWatch Transaction Search. `ApiFunction` traces show a `Restore` subsegment (SnapStart)
  instead of `Initialization`; worker traces are separate, as EventBridge Scheduler does not propagate the
  trace header. Where to see them: README, section "Tracing".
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
  parameter `/health-tracker/notification-email` must exist first), then `GET <ApiUrl>ping` with a Cognito
  access token (`. .\scripts\aws-vars.ps1` loads `$ApiUrl`; `Connect-HealthTracker` sets `$Headers`). Logs:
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
- `userId` is the Cognito `sub` of the caller (stable for the life of the user, unlike the email). Items
  written with the old fixed uid `demo-user` (before Cognito) belong to no user and are no longer reachable.

## Conventions

- Unless a decision for this repo says otherwise, follow the conventions of `../health-tracker/CLAUDE.md`
  (one package per feature, uid from the JWT, Problem Details errors, `/api/v1/...`, cursor pagination,
  three tests per resource), replacing the Firestore/GCP specifics with their AWS equivalents.
  Ask the user before choosing new AWS services.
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
