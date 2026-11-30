# M0-T2 Unified Response Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Execute this plan inline, task by task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** Implement the V1 `Result` response, business exception handling, and request-scoped traceId for M0-T2.

**Architecture:** `rc-common` owns an immutable response DTO and a business exception carrying an existing error code. `rc-server` supplies the Asia/Shanghai `Clock`, creates/clears an MDC traceId per servlet request, and maps confirmed errors through a Spring MVC advice; unknown or still-unconfirmed business mappings become the existing generic `50000`/HTTP 500 response.

**Tech Stack:** Java 17, Spring Boot 3.3.13, Spring MVC, JUnit 5, Spring Boot Test / MockMvc, SLF4J MDC.

**Spec:** `docs/superpowers/specs/2026-11-30-m0-t2-unified-response-design.md`

**Status:** Completed; final review follow-up closed the system-exception logging gap.

## Global Constraints

- Preserve the response fields `code`, `msg`, `data`, `traceId`, and `timestamp`; add no response fields or business codes.
- Use only confirmed HTTP mappings: 40001→400, 40100→401, 40300→403, 40900–40908→409, and 50000→500.
- Leave mappings for 40400, 42900, 50010, 50020, and 50030 unresolved; do not infer their HTTP statuses.
- Format timestamps as `yyyy-MM-dd HH:mm:ss` in `Asia/Shanghai` through an injected `Clock`; do not use the system default timezone.
- Do not add `javax.*`, tracing libraries, or unrelated dependencies. Add only Spring Web and the test-scoped Spring Boot Test dependency required by M0-T2.
- Write tests before production behavior. Never expose exception details in the error response; include traceId in the server error log.
- Do not edit `settings.json`, product PRD, audit reports, SRS, or development PRD.

## File Map

- Modify `docs/contracts/errors.md`: record the confirmed mapping for 50000; retain stars on all unconfirmed mappings.
- Create `docs/adr/0004-system-error-http-status.md`: record the owner's 50000→HTTP 500 decision and its scope.
- Modify `docs/adr/README.md`: index ADR-0004.
- Modify `docs/superpowers/specs/2026-11-30-m0-t2-unified-response-design.md`: mark the design accepted and replace the open 50000 mapping with the confirmed decision.
- Modify `docs/README.md`: add the documentation version entry for the contract decision and, after implementation, the M0-T2 completion.
- Modify `backend/rc-server/pom.xml`: add Spring Web and test-scoped Spring Boot Test.
- Create `backend/rc-common/src/main/java/com/yunchi/rc/common/api/Result.java`: immutable five-field response and factories accepting traceId and Clock.
- Create `backend/rc-common/src/main/java/com/yunchi/rc/common/exception/BizException.java`: runtime exception carrying the existing business code and message.
- Create `backend/rc-server/src/main/java/com/yunchi/rc/config/ClockConfig.java`: expose the explicit application `Clock` bean used by response timestamps.
- Create `backend/rc-server/src/main/java/com/yunchi/rc/web/TraceIdFilter.java`: generate a UUID traceId, place it in MDC for the request, and clear it in `finally`.
- Create `backend/rc-server/src/main/java/com/yunchi/rc/web/GlobalExceptionHandler.java`: translate confirmed business codes and unexpected exceptions to `ResponseEntity<Result<Void>>`.
- Create `backend/rc-server/src/test/java/com/yunchi/rc/ResultTest.java`: verify response values, deterministic timestamp, and JSON field names.
- Create `backend/rc-server/src/test/java/com/yunchi/rc/GlobalExceptionHandlerTest.java`: verify 409 business mapping and generic 50000/HTTP 500 without exception detail leakage.
- Create `backend/rc-server/src/test/java/com/yunchi/rc/TraceIdFilterTest.java`: verify an ID exists during the filter chain and MDC is cleared after normal and exceptional completion.
- Modify `docs/modules/M0.md`: record the focused test command and mark M0-T2 complete only after all acceptance checks pass.

---

### Task 1: Record the confirmed HTTP mapping

**Files:**
- Create: `docs/adr/0004-system-error-http-status.md`
- Modify: `docs/adr/README.md`
- Modify: `docs/contracts/errors.md`
- Modify: `docs/superpowers/specs/2026-11-30-m0-t2-unified-response-design.md`
- Modify: `docs/README.md`

**Interfaces:**
- Consumes: the owner confirmation that business code `50000` maps to HTTP 500.
- Produces: a traceable contract and ADR decision; 40400, 42900, 50010, 50020, and 50030 remain marked pending.

- [x] **Step 1: Write ADR-0004** with background (SRS 9.1 leaves 500 status unspecified), decision (`50000` maps to HTTP 500), alternatives (leave unresolved or infer every 500xx mapping), effects, and rollback (reopen the mapping in ADR and restore the star in errors.md).
- [x] **Step 2: Update errors.md** by removing the star only from the 50000 row and changing the pending note to list only `40400`, `42900`, `50010`, `50020`, and `50030`.
- [x] **Step 3: Index ADR-0004 and mark the design accepted** with the confirmed 50000 mapping; preserve the other pending mappings explicitly.
- [x] **Step 4: Add one docs README version row** recording the confirmed HTTP mapping.
- [x] **Step 5: Review the documentation diff** with `git diff --check` and verify no other mapping lost its pending marker.
- [x] **Step 6: Commit** as `docs(M0): confirm system error HTTP mapping`.

### Task 2: Add failing tests for the shared response and exception advice

**Files:**
- Modify: `backend/rc-server/pom.xml`
- Create: `backend/rc-server/src/test/java/com/yunchi/rc/ResultTest.java`
- Create: `backend/rc-server/src/test/java/com/yunchi/rc/GlobalExceptionHandlerTest.java`
- Create: `backend/rc-server/src/test/java/com/yunchi/rc/TraceIdFilterTest.java`
- Create: `backend/rc-common/src/main/java/com/yunchi/rc/common/api/Result.java` (compile-only shell after tests)
- Create: `backend/rc-common/src/main/java/com/yunchi/rc/common/exception/BizException.java` (compile-only shell after tests)
- Create: `backend/rc-server/src/main/java/com/yunchi/rc/web/GlobalExceptionHandler.java` (compile-only shell after tests)
- Create: `backend/rc-server/src/main/java/com/yunchi/rc/web/TraceIdFilter.java` (compile-only shell after tests)

**Interfaces:**
- Consumes: ADR-0004 and the error contract from Task 1.
- Produces: observable tests for `Result.success(T, String, Clock)`, `BizException(int, String)`, `GlobalExceptionHandler`, and request-scoped MDC behavior in `TraceIdFilter`.

- [x] **Step 1: Add only `spring-boot-starter-web` and test-scoped `spring-boot-starter-test`** to `rc-server/pom.xml`.
- [x] **Step 2: Write `ResultTest`** using `Clock.fixed(Instant.parse("2026-11-30T04:34:56Z"), ZoneId.of("Asia/Shanghai"))`; assert code `200`, message `success`, supplied data and traceId, timestamp `2026-11-30 12:34:56`, and JSON keys exactly `code`, `msg`, `data`, `traceId`, `timestamp`.
- [x] **Step 3: Write `GlobalExceptionHandlerTest`** with parameterized assertions for every confirmed mapping (40001, 40100, 40300, 40900–40908, 50000), and verify an unexpected exception returns HTTP 500/code 50000/message `系统异常` without `secret detail` in JSON.
- [x] **Step 4: Write `TraceIdFilterTest`** using a servlet `FilterChain` callback; assert MDC contains a non-empty traceId while downstream code runs and is empty afterward, including when the chain throws.
- [x] **Step 5: Extend exception tests** to assert each pending code (40400, 42900, 50010, 50020, 50030) becomes generic 50000/HTTP 500 and logs the original code; assert `BizException(50000, detail)` logs the exception with traceId while redacting it from the response.
- [x] **Step 6: Add compile-only production shells** with the exact record/class signatures referenced by the tests; each unfinished factory or handler returns a deliberately incorrect response, and the filter delegates without setting MDC.
- [x] **Step 7: Run `mvn -f backend/pom.xml '-Dtest=ResultTest,GlobalExceptionHandlerTest,TraceIdFilterTest' '-Dsurefire.failIfNoSpecifiedTests=false' test`** and confirm behavior assertions fail because the shells do not supply the required response values, HTTP statuses, or traceId lifecycle.

### Task 3: Implement response, clock, traceId, and exception mapping

**Files:**
- Modify: `backend/rc-server/src/main/java/com/yunchi/rc/web/TraceIdFilter.java` (replace test-first shell)
- Modify: `backend/rc-server/src/main/java/com/yunchi/rc/web/GlobalExceptionHandler.java` (replace test-first shell)
- Modify: `backend/rc-common/src/main/java/com/yunchi/rc/common/api/Result.java` (replace test-first shell)
- Modify: `backend/rc-common/src/main/java/com/yunchi/rc/common/exception/BizException.java` (replace test-first shell)
- Create: `backend/rc-server/src/main/java/com/yunchi/rc/config/ClockConfig.java`

**Interfaces:**
- Consumes: the constructors and factories specified in Task 2.
- Produces:
  - `Result<T>(int code, String msg, T data, String traceId, String timestamp)`.
  - `Result.success(T data, String traceId, Clock clock)` and `Result.failure(int code, String msg, String traceId, Clock clock)`.
  - `BizException(int code, String message)`, with `getCode()` and the inherited message.
  - `GlobalExceptionHandler(Clock clock)` with `handleBusinessException(BizException ex)` and `handleUnexpectedException(Exception ex)`, both returning `ResponseEntity<Result<Void>>`.
  - `TraceIdFilter` binds a UUID under MDC key `traceId` only for the active request and always removes it afterward.
  - `GlobalExceptionHandler` returns HTTP 409 for 40900–40908 and HTTP 500/body 50000 for unexpected exceptions; it logs the traceId with the exception and returns only `系统异常` to the client.

- [x] **Step 1: Replace the `Result` shell** with the immutable five-field record and deterministic factories; preserve the assertions written in Task 2.
- [x] **Step 2: Replace the `BizException` shell** with the minimal exception carrying an existing code and message.
- [x] **Step 3: Add `ClockConfig`** exposing `Clock.system(ZoneId.of("Asia/Shanghai"))` for injection.
- [x] **Step 4: Replace the filter shell** with `UUID.randomUUID().toString()`, `MDC.put("traceId", id)`, and `MDC.remove("traceId")` in `finally`; do not trust an undocumented incoming header.
- [x] **Step 5: Replace the advice shell** with explicit mappings for 40001, 40100, 40300, 40900–40908, and 50000. If a `BizException` carries an unmapped or still-pending code, log it and return the generic 50000/HTTP 500 response; do not infer a pending HTTP mapping.
- [x] **Step 6: Run `mvn -f backend/pom.xml '-Dtest=ResultTest,GlobalExceptionHandlerTest' '-Dsurefire.failIfNoSpecifiedTests=false' test`** and fix production behavior until both tests pass without changing their expectations.
- [x] **Step 7: Run `mvn -f backend/pom.xml '-Dtest=TraceIdFilterTest' '-Dsurefire.failIfNoSpecifiedTests=false' test`** and fix filter behavior until both traceId tests pass.
- [x] **Step 8: Run the full backend package command** `mvn -f backend/pom.xml -DskipTests package` and `git diff --check`.
- [x] **Step 9: Commit** as `feat(M0): add unified response and exception handling`.

### Task 4: Record M0-T2 completion

**Files:**
- Modify: `docs/modules/M0.md`
- Modify: `docs/README.md`

**Interfaces:**
- Consumes: passing test and package outputs from Task 3.
- Produces: an auditable M0-T2 status and recorded verification commands.

- [x] **Step 1: Record the focused test command and actual result** in the M0 card; mark M0-T2 complete only if both tests and package succeed.
- [x] **Step 2: Add a docs README version row** for M0-T2 completion.
- [x] **Step 3: Review `git diff --check` and the final status**; ensure the separate untracked handoff document is untouched.
- [x] **Step 4: Commit** as `docs(M0): record unified response task completion`.

## Verification Commands

```powershell
mvn -f backend/pom.xml '-Dtest=ResultTest,GlobalExceptionHandlerTest,TraceIdFilterTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
mvn -f backend/pom.xml '-Dtest=TraceIdFilterTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
mvn -f backend/pom.xml -DskipTests package
git diff --check
```

## Self-Review

- Spec coverage: five response fields, fixed Asia/Shanghai time formatting, traceId lifecycle, business exceptions, system exception redaction, HTTP 500 for code 50000, and pending status mappings are addressed by Tasks 1–4.
- Placeholder scan: no TBD steps; every task lists exact paths, observable assertions, commands, and commit intent.
- Type consistency: the `Result`, `BizException`, filter, and handler APIs are named in Task 2 and implemented in Task 3 with the same signatures.
- Scope check: one M0 task plus its required contract decision; no unrelated modules, API schemas, database work, or new business codes.
