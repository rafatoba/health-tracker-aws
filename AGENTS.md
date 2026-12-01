# health-tracker-aws (backend on AWS)

A version of the Health Tracker backend meant to run on AWS, instead of the current one on Google Cloud
(`../health-tracker`: Firestore + Cloud Run). See `../CLAUDE.md` for the overall project.

It is at a very early stage: a Spring Boot skeleton with only a `GET /ping` endpoint
(`ping/PingController`), deployed to AWS Lambda behind API Gateway (REST API) with AWS SAM
(`template.yaml`). There is no persistence or security yet. CI
(`.github/workflows/ci.yml`) runs `./mvnw -B verify` on every pull request.

## Stack

- Java 25, Spring Boot 4.2 (`spring-boot-starter-webmvc`, validation), Lombok, Maven wrapper.
- Runs on AWS Lambda (`java25`, arm64) behind API Gateway, through `aws-serverless-java-container-springboot4`
  (handler `SpringDelegatingLambdaContainerHandler`, `MAIN_CLASS` env var). Tomcat is excluded from the
  webmvc starter, so there is no embedded server. Decided services: Lambda + API Gateway, DynamoDB next.
- Base package: `dev.rafatoba.health_tracker_aws`.

## Commands

- Build and test: `./mvnw verify` (on Windows PowerShell: `.\mvnw.cmd verify`).
- No local server (Tomcat is excluded): test through `@WebMvcTest` and `LambdaHandlerTest`.
- Deploy: `sam build && sam deploy` (first time `sam deploy --guided`; needs JDK 25 locally), then
  `GET <ApiUrl>ping`. Logs: `sam logs --stack-name <stack> --tail`. Tear down: `sam delete`.

## Conventions

- Unless a decision for this repo says otherwise, follow the conventions of `../health-tracker/CLAUDE.md`
  (one package per feature, uid from the JWT, Problem Details errors, `/api/v1/...`, cursor pagination,
  three tests per resource), replacing the Firestore/GCP specifics with their AWS equivalents.
  Ask the user before choosing AWS services (database, compute, auth), since they are not decided yet.
- Controller tests use `@WebMvcTest` with `MockMvc` (see `PingControllerTest`).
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
