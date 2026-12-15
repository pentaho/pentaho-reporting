# PPP-5051 — Root Cause Analysis, Live Reproduction, and Architectural Fix

- **Jira Ticket:** `PPP-5051` — *Unable to Log in to PUC on browser due to locked account after connecting through PRD and waiting for more than session timeout duration*
- **Repository:** `pentaho/pentaho-reporting` (`master_local` @ `7d760a482e333aaa843916c0f9cc38df97a9496f`)
- **Verified Environment:**
  - Pentaho Report Designer EE `11.1.0.0-500`
  - Pentaho Server `11.1.0.0-474` (`ps-11-1-0-0-474-8081-server` in Docker, `http://localhost:8081/pentaho`)
  - PUC verified via VS Code browser (`http://localhost:8081/pentaho/Login`) and `/pentaho/blockedIPsManagement.jsp`

---

## 1. Executive Conclusion

**Yes — `PPP-5051` truly occurs in Pentaho `11.1`**, and it manifests as **two coupled failures** triggered the moment the server's `JSESSIONID` expires:

1. **Unconditional `401` + 20-request storm (always occurs with Basic Auth):** [JCRSolutionFileModel.java](./libraries/libpensol/src/main/java/org/pentaho/reporting/libraries/pensol/JCRSolutionFileModel.java) installs a JVM-global `CookieManager` (`CookiePolicy.ACCEPT_ALL`), causing PRD to send an expired `Cookie: JSESSIONID=<old>` alongside valid `Authorization: Basic <user:pass>`. On Pentaho Server, `PentahoBasicProcessingFilter` rejects any Basic Auth request carrying an invalid session ID with `401 Unauthorized` **before** checking the `Basic` credentials. JDK `HttpURLConnection` then invokes PRD's JVM-wide `SettingsAuthenticator` in [ProxySettings.java](./designer/report-designer/src/main/java/org/pentaho/reporting/designer/core/settings/ProxySettings.java), which unconditionally answers origin-server `401` challenges with `ProxyUser`/`ProxyPassword` and loops **19 additional times** (`http.maxRedirects = 20`) in `<200ms`, failing with `FileSystemException` (`NotAuthorizedException: HTTP 401 Unauthorized`).
2. **24-hour PUC client-IP lockout (occurs whenever `ProxyUser` is non-empty OR server security uses LDAP/JDBC/in-memory):** Those 19 retry requests carry the newly issued `JSESSIONID` plus `Authorization: Basic <ProxyUser>:<ProxyPassword>`. When `ProxyUser` is non-empty (even if `ProxyType` is set to `NO_PROXY`, because [NetworkSettingsPanel.java](./designer/report-designer/src/main/java/org/pentaho/reporting/designer/core/settings/ui/NetworkSettingsPanel.java) leaves `ProxyUser` saved in Java `Preferences`) or when the server uses `ldap`/`jdbc`/`memory` user details (which throw `UsernameNotFoundException` -> `BadCredentialsException` even on empty `""` username), Spring Security fires **19 `AuthenticationFailureBadCredentialsEvent`s** on a single click, exceeding `LoginAttemptService`'s `maxAttempt = 10` threshold and blocking the client IP from logging into PUC for 24 hours (`cacheMinutes = 1440`).

A **two-part HTTP transport fix** in [ProxySettings.java](./designer/report-designer/src/main/java/org/pentaho/reporting/designer/core/settings/ProxySettings.java) and [JCRSolutionFileModel.java](./libraries/libpensol/src/main/java/org/pentaho/reporting/libraries/pensol/JCRSolutionFileModel.java) eliminates both the PUC lockout and the post-timeout `401` error on the very first click—preserving `PRD-4869` session reuse without any UI re-login workaround or JVM-global `CookieHandler` pollution.

### Conclusion Validation

| Question | Verdict | Evidence / qualification |
| --- | --- | --- |
| Does the proposed change resolve the problem explicitly reported by `PPP-5051` (PUC becomes locked after PRD has used the repository and the session expires)? | **Yes.** | The causal retry storm is created by `SettingsAuthenticator` answering an **origin-server HTTP `401`**. Returning `null` for that challenge permits only the original server rejection; there are no 19 bad-credential retries, so `LoginAttemptService` never crosses `maxAttempt = 10`. This was reproduced live in the `broken`/`fixed` differential harness. |
| Does Part 1 alone prevent the PUC lockout? | **Yes.** | It is the lockout fix. With the global cookie handler left in place, PRD can still fail on the first post-timeout click, but the 19 bad-credential retries no longer occur and the IP is not blocked. |
| Is Part 2 required to eliminate the first-click PRD `401`? | **Yes.** | Once the retry storm is removed, the transport still has to discard the stale session cookie and replay the Basic Auth request once without it. Otherwise the user sees the spurious `401` on the first click. |
| Is the proposed Jersey `ConnectorProvider` implementation directly applicable to the ticket's original `9.3.0.3` release? | **No, not unchanged.** | `9.3.0.3-R` / `-RC` use Jersey 1 with `DefaultClientConfig`, `HTTPBasicAuthFilter`, and the JVM-global `CookieManager`; the current `11.1` branch uses Jakarta WS / Jersey 3. `ConnectorProvider` is therefore the current-branch implementation, while a `9.3` backport must use a Jersey 1 filter/equivalent. The `SettingsAuthenticator` correction is portable. |
| Is the complete fix implemented and validated by the production build? | **Yes.** | `ProxySettings`, `JCRSolutionFileModel`, and the per-client connector are implemented in the master workspace. The affected modules package successfully, focused JUnit runs pass, and the packaged jars passed `VerifyFix` against the real Docker Pentaho Server with zero blocked-IP entries. |

The ticket describes an “account” lock, but the verified server mechanism is **client-IP lockout** in `LoginAttemptService`. Preventing the IP from reaching the threshold is the direct acceptance condition for `PPP-5051`.

---

## 2. Exact Request/Response & Brute-Force Mechanics

### Step-by-Step Failure Sequence After Session Timeout

| Step | Actor | HTTP Request / Action | Server Filter / Handler | Outcome |
| --- | --- | --- | --- | --- |
| 1 | Initial connect (`PublishUtil.createVFSConnection`) | `GET /pentaho/api/repo/files/:?depth=1...` + `Authorization: Basic admin:password` | `PentahoBasicProcessingFilter` | `200 OK` + `Set-Cookie: JSESSIONID=<S1>` stored in JVM-global `CookieManager`. |
| 2 | Wait `> session-timeout` | Tomcat expires `<S1>` | Tomcat session manager | `<S1>` becomes invalid on server, remains cached in PRD's `CookieManager`. |
| 3 | Expand uncached folder ([RepositoryFileTreeDtoProxy.java](./libraries/libpensol/src/main/java/org/pentaho/reporting/libraries/pensol/RepositoryFileTreeDtoProxy.java)) or publish ([PublishRestUtil.java](./libraries/libpensol/src/main/java/org/pentaho/reporting/libraries/pensol/PublishRestUtil.java)) — **Attempt #1** | `GET .../children` + `Authorization: Basic admin:password` + `Cookie: JSESSIONID=<S1>` | `PentahoBasicProcessingFilter.doFilterInternal` checks `if (!request.isRequestedSessionIdValid() && isBasicAuthRequest(request))` | Immediately returns **`401 Unauthorized`** + `WWW-Authenticate: Basic` + `Set-Cookie: JSESSIONID=<S2>` **without evaluating `admin:password`**. (`0` failed attempts recorded.) |
| 4 | JDK `HttpURLConnection` internal retry loop — **Attempts #2..#20 (19 retries)** | Calls `Authenticator.getDefault()` -> `ProxySettings$SettingsAuthenticator`, overwrites header with `Authorization: Basic <ProxyUser>:<ProxyPassword>`, sends `Cookie: JSESSIONID=<S2>` **19 times** | `<S2>` is valid, so `PentahoBasicProcessingFilter` passes `<ProxyUser>:<ProxyPassword>` to `DaoAuthenticationProvider` | Returns **`401 Unauthorized` x 19** in `~162ms`, then throws `NotAuthorizedException` -> `FileSystemException` in PRD. |
| 5 | `PreventBruteForceAuthenticationFailureListener` | Listens for `AuthenticationFailureBadCredentialsEvent` -> `LoginAttemptService.loginFailed(remoteAddr)` | `LoginAttemptService` (`maxAttempt = 10`, `cacheMinutes = 1440` in `pentaho-security-beans.xml`) | Client IP reaches **`19 >= 10` (`BLOCKED`)** on a single folder click. |
| 6 | User opens PUC (`POST /pentaho/j_spring_security_check`) | Submits valid `admin` / `password` in browser | `PreventBruteForceUsernamePasswordAuthenticationFilter` checks `loginAttemptService.isBlocked(ip)` **before** password check | Throws `LockedException` -> redirects to `Login?login_error=1`: *"Your account has been temporarily blocked due to too many failed login attempts. Please try again later."* |

### Why Default Jackrabbit + Untouched Proxy Settings Only Showed Half the Bug

`PreventBruteForceAuthenticationFailureListener` only increments `LoginAttemptService` on `AuthenticationFailureBadCredentialsEvent` — **not** on `AuthenticationFailureServiceExceptionEvent`:

- **Default `11.1` Jackrabbit (`JcrUserRoleDao`) + empty `ProxyUser=""` (`Basic Og==`):**
  `JcrUserRoleDao.getUser(null, "")` fails JCR path lookup and throws `UncategorizedUserRoleDaoException` -> wrapped by Spring as `InternalAuthenticationServiceException` (`AuthenticationFailureServiceExceptionEvent`). Result: **`0` brute-force attempts recorded**, though PRD still fires 20 HTTP `401`s and fails on the first click after timeout (succeeding on the *second* click only because Step 3's `Set-Cookie` rotated `JSESSIONID` to `<S2>`).
- **Non-empty `ProxyUser` (even when `ProxyType == NO_PROXY`) OR `ldap` / `jdbc` / `memory` security:**
  `DaoAuthenticationProvider` receives `UsernameNotFoundException` or password mismatch -> throws `BadCredentialsException` (`AuthenticationFailureBadCredentialsEvent`) **19 times per click**, locking out PUC immediately (`19 >= 10`).
  - Note: In [NetworkSettingsPanel.java](./designer/report-designer/src/main/java/org/pentaho/reporting/designer/core/settings/ui/NetworkSettingsPanel.java), selecting `NO_PROXY` disables the proxy text fields in the UI without clearing `ProxyUser` in `Preferences` (`org/pentaho/reporting/designer/core/settings/proxy-settings`), and `SettingsAuthenticator` never checks `getProxyType()`.

---

## 3. Historical Context (`PRD-4869` -> `BISERVER-14642` -> `PPP-5051`)

Git history on [JCRSolutionFileModel.java](./libraries/libpensol/src/main/java/org/pentaho/reporting/libraries/pensol/JCRSolutionFileModel.java) shows why previous fixes left this trap in place:

0. **Ticket release source (`9.3.0.3-R` / `9.3.0.3-RC`):** The exact release named in the Jira environment already contains `CookieHandler.setDefault(new CookieManager(...))`, a Jersey 1 `DefaultClientConfig`, and `HTTPBasicAuthFilter`, plus the same unconditional `SettingsAuthenticator`. This confirms the source conditions of the ticket are present in the originally affected release, rather than only in the local `11.1` environment.
1. **`PRD-4869` (`1a2190be17`, 2013):** Introduced a Jersey 1 `CookiesHandlerFilter` so repository browsing reuses a single `JSESSIONID` rather than creating a new 2-hour Tomcat `HttpSession` and running full JCR/LDAP authentication on every folder click, with a 1-time `401` retry when the cookie expired.
2. **`BISERVER-14642` (`76d1fb16bb` / PR `#1398`, 2021):** `CookiesHandlerFilter` stripped `Authorization` when sending `Cookie` and misformatted `Cookie` headers. When `401` occurred inside `HttpURLConnection`, PRD's `SettingsAuthenticator` retried 20x and locked out PUC. PR `#1398` removed `CookiesHandlerFilter` and added `CookieHandler.setDefault(new CookieManager(null, CookiePolicy.ACCEPT_ALL))` at line 124 of [JCRSolutionFileModel.java](./libraries/libpensol/src/main/java/org/pentaho/reporting/libraries/pensol/JCRSolutionFileModel.java).
   - Why `#1398` was incomplete: it left `SettingsAuthenticator` untouched, mutated JVM-global `CookieHandler` state (affecting [PublishRestUtil.java](./libraries/libpensol/src/main/java/org/pentaho/reporting/libraries/pensol/PublishRestUtil.java) and all other `HttpURLConnection` callers), and only prevented `401` **while `JSESSIONID` remained unexpired**. Once `JSESSIONID` timed out, `PentahoBasicProcessingFilter` returned `401` and resurrected the exact same 20x retry storm (`PPP-5051`).
3. **`BACKLOG-47987` (`ac31c380d7`):** Added Browser/SSO `sessionId` authentication (`Cookie: JSESSIONID=<sessionId>`). Under current PRD code, when that SSO session expires, `SettingsAuthenticator` still intercepts the `401` and fabricates 19 `Authorization: Basic` retries!

---

## 4. Why a UI Re-Login Dialog Workaround Is Inferior

Catching `FileSystemException` in `RepositoryOpenDialog` / `RepositoryTableModel` and prompting the user to re-login is **not** the right fix for Basic Auth:

- By the time `FileSystemException` reaches the UI, `HttpURLConnection` + `SettingsAuthenticator` has **already** fired 19 `401` retries and **locked the user's IP out of PUC**.
- Basic Auth in [JCRSolutionFileModel.java](./libraries/libpensol/src/main/java/org/pentaho/reporting/libraries/pensol/JCRSolutionFileModel.java) **already holds valid `username`/`password` credentials** on its `HttpAuthenticationFeature`; the only reason the request failed was the stale `JSESSIONID` cookie attached alongside `Authorization: Basic`.
- UI workarounds leave [PublishRestUtil.java](./libraries/libpensol/src/main/java/org/pentaho/reporting/libraries/pensol/PublishRestUtil.java) and headless/programmatic `libpensol` callers broken, and leave corporate proxy credentials leaking to origin HTTP servers on any `401`.

---

## 5. Implemented Two-Part Architectural Fix

### Part 1 — Scope `SettingsAuthenticator` Strictly to Active Proxy Challenges ([ProxySettings.java](./designer/report-designer/src/main/java/org/pentaho/reporting/designer/core/settings/ProxySettings.java))

Update `SettingsAuthenticator.getPasswordAuthentication()` in [ProxySettings.java](./designer/report-designer/src/main/java/org/pentaho/reporting/designer/core/settings/ProxySettings.java) so it **never** answers origin-server HTTP/HTTPS `401` challenges:

- Return `null` if `getProxyType()` is `null` or `ProxyType.NO_PROXY`.
- Return `null` if `StringUtils.isEmpty(getProxyUser())`.
- Return `new PasswordAuthentication(getProxyUser(), getProxyPassword().toCharArray())` **only** when:
  1. `getRequestorType() == RequestorType.PROXY` (HTTP/HTTPS `407 Proxy Authentication Required` under `USER_PROXY` or `AUTO_DETECT_PROXY`), **or**
  2. `"SOCKS5".equalsIgnoreCase(getRequestingProtocol())` when a SOCKS proxy host is actually active (`!StringUtils.isEmpty(System.getProperty(SOCKS_PROXY_HOST), true)` — JDK's `SocksSocketImpl` invokes `Authenticator` with `RequestorType.SERVER` and protocol `"SOCKS5"`).
- Return `null` in all other cases.

**Impact of Part 1:**
- Completely eliminates the 19-retry storm and PUC IP lockout across **all** PRD HTTP/REST calls (Basic Auth, Browser/SSO `sessionId`, [JCRSolutionFileModel.java](./libraries/libpensol/src/main/java/org/pentaho/reporting/libraries/pensol/JCRSolutionFileModel.java), and [PublishRestUtil.java](./libraries/libpensol/src/main/java/org/pentaho/reporting/libraries/pensol/PublishRestUtil.java)).
- Prevents saved proxy credentials from leaking in `Authorization: Basic` headers to origin servers.

### Part 2 — Replace JVM-Global `CookieHandler.setDefault(...)` with a Per-`Client` Session-Aware `ConnectorProvider` ([JCRSolutionFileModel.java](./libraries/libpensol/src/main/java/org/pentaho/reporting/libraries/pensol/JCRSolutionFileModel.java))

In [JCRSolutionFileModel.java](./libraries/libpensol/src/main/java/org/pentaho/reporting/libraries/pensol/JCRSolutionFileModel.java):

1. **Remove** `CookieHandler.setDefault(new CookieManager(null, CookiePolicy.ACCEPT_ALL))` so `libpensol` stops mutating JVM-global `HttpURLConnection` state (which also prevents stale `JSESSIONID` cookies from breaking [PublishRestUtil.java](./libraries/libpensol/src/main/java/org/pentaho/reporting/libraries/pensol/PublishRestUtil.java)).
2. In the **Basic Auth** branch (`sessionId == null || sessionId.isEmpty()`), configure `config.connectorProvider(...)` with a session-aware wrapper around Jersey's `ApacheConnectorProvider`. Apache's automatic cookie handling is disabled, and the wrapper owns the per-`Client` `CookieManager(null, CookiePolicy.ACCEPT_ALL)`:
   - Attaches cached cookies from that `Client`'s `CookieManager` to outgoing requests and stores `Set-Cookie` headers from responses — preserving `PRD-4869` / `BISERVER-14642` session reuse across `JCRSolutionFileModel` and lazy [RepositoryFileTreeDtoProxy.java](./libraries/libpensol/src/main/java/org/pentaho/reporting/libraries/pensol/RepositoryFileTreeDtoProxy.java) calls.
   - If a request to which a cached cookie was attached receives `401 Unauthorized` (and its entity is repeatable: `null`, `String`, `byte[]`, or resettable `ByteArrayInputStream`, covering `refresh`, `loadChildren`, `getData`, `setData`, `createFolder`, and `delete`), closes the `401` response, clears the stale cookie store, strips `Cookie`, and **retries once** with `Authorization: Basic` only—capturing the fresh `JSESSIONID` from the `200 OK` response.
3. Keep the **Browser/SSO `sessionId`** branch (`BACKLOG-47987`) unchanged: when an external browser `sessionId` expires, PRD sends a single request (`0` retries, `0` brute-force attempts) and surfaces `401` cleanly because PRD does not hold user credentials in SSO mode.

**Implementation caveat:** A `HttpUrlConnectorProvider` alone is not sufficient: it uses the JVM-global `CookieHandler`, so unrelated cookies can still enter or leave the request. The production fix therefore uses the Apache connector with Apache's cookie handling disabled, leaving the session-aware wrapper as the sole cookie owner. The wrapper copies a request **before** the transport writes its entity. `GET`, text entities, and byte-array-backed uploads are replayable; non-repeatable streams are not automatically retried. A `9.3.0.3` backport must implement the same isolation and recovery in Jersey 1 (not with Jakarta/Jersey 3 `ConnectorProvider`).

---

## 6. Live Differential Verification Results (`ps-11-1-0-0-474-8081`)

Tested against `prd-11.1.0.0-500` + live Docker server `ps-11-1-0-0-474-8081` + `/pentaho/blockedIPsManagement.jsp` + PUC login in the VS Code browser (`http://localhost:8081/pentaho/Login`):

| Verification Check | Current `11.1` Behavior (`broken`) | Proposed Two-Part Fix (`fixed`) |
| --- | --- | --- |
| JVM-global `CookieHandler.getDefault()` | Mutated globally (`CookieManager`) | Untouched (`null`) |
| Session reuse before timeout (`PRD-4869`) | Reuses `JSESSIONID` globally | Reuses `JSESSIONID` per `Client` (`reusedSameSession = true`) |
| 1st folder expand after timeout (`/public/pentaho-operations-mart`) | **Fails** with `FileSystemException` (`HTTP 401`) after 20 requests (`162ms`) | **Succeeds on 1st click** (`68ms`, `6` children loaded), rotates to fresh `JSESSIONID` |
| `LoginAttemptService` failed attempts (with saved `ProxyUser`) | **`19` (`BLOCKED`, max `10`)** | **`0` (`ALLOWED`)** |
| PUC Browser Login (`http://localhost:8081/pentaho/Login`) | **Rejected** (`"Your account has been temporarily blocked due to too many failed login attempts..."`) | **Logs straight into PUC Home** (`Welcome to Pentaho User Console, admin`) |

### Completed Acceptance Gates

The implementation now satisfies the production acceptance checks:

1. `ProxySettings` unit tests prove that origin `401` (`RequestorType.SERVER`, HTTP/HTTPS) returns `null` for `NO_PROXY`, `USER_PROXY`, and `AUTO_DETECT_PROXY`, while proxy `407` and configured SOCKS5 authentication still receive credentials.
2. `libpensol` transport tests prove:
   - valid sessions are reused;
   - stale-session `401` is retried exactly once without the old cookie;
   - `GET`, text entities, and byte-array uploads are safely repeatable;
   - a non-repeatable entity is not partially replayed;
   - `CookieHandler.getDefault()` remains unchanged.
3. An active-proxy SSO integration test proves Apache's origin `401` can be probed as
   `SERVER` and then `PROXY` without sending the configured proxy credentials to the
   repository origin.
4. The affected modules package successfully; direct JUnit runs report 9 `ProxySettingsTest` tests, 88 `JCRSolutionFileModelTest` tests, and 2 `SSOProxyIsolationTest` cases passing.
5. The real timeout sequence was repeated with packaged fixed jars against `ps-11-1-0-0-474-8081-server`: the initial and post-timeout repository requests both succeeded, the blocked-IP cache remained at zero, and PUC form login succeeded.

## 7. Automated Regression Test and Verification Process

An automated test can detect both the original bug and a regression in the fix without waiting for the configured 120-minute session timeout.

An executable real-server harness now exists at
[`tools/ppp5051/run-ppp5051-real-server.ps1`](./tools/ppp5051/run-ppp5051-real-server.ps1),
with a detailed guide and Mermaid flow diagram at
[`tools/ppp5051/README.md`](./tools/ppp5051/README.md).

It supports:

- `-Mode Detect` — fast diagnosis against the installed PRD EE libraries and a real
  Pentaho Server by injecting an expired cookie into the harness JVM;
- `-Mode VerifyFix` — authoritative candidate verification using a one-minute server
  timeout, a real wait, the second repository operation, and blocked-IP inspection.

The `Detect` mode was executed successfully against `prd-11.1.0.0-500` and
`ps-11-1-0-0-474-8081-server`: the initial refresh succeeded, the second refresh
failed with `NotAuthorizedException: HTTP 401 Unauthorized`, the blocked-IP cache
changed from `0` to `1` cached entry, and the script returned
`RESULT=ISSUE_REPRODUCED`. Cleanup cleared the cache and removed temporary classes.

The `VerifyFix` mode was also executed as a negative control against the same
known-broken build. It failed as required (`javaExitCode=10`, one cached blocked-IP
entry), then restored the original server timeout to `120` and cleared the cache.
This validates both the quick detector and the authoritative real-timeout validation
and cleanup paths.

Peer review added two isolation checks before sign-off:

- Apache connector system properties are enabled so PRD proxy routing remains
  effective.
- Both Basic Auth and SSO clients use Apache with automatic cookies disabled, so
  `Set-Cookie` responses cannot mutate the JVM-global `CookieHandler`.

The expanded tests prove system-proxy configuration, hostile global-cookie isolation,
 SSO response-cookie isolation, stale-session recovery, and repeatable upload bodies.
The final peer review reported no significant remaining issues, and the final
packaged build passed `VerifyFix` against the real Docker server.

### Tier 1 — `ProxySettings` unit test

Add focused JUnit coverage in the `report-designer` module:

| Scenario | Expected result |
| --- | --- |
| `RequestorType.SERVER` + `http` or `https` | Returns `null`; no origin-server retry |
| `RequestorType.SERVER` + `SOCKS5` with active SOCKS proxy | Returns proxy credentials |
| `RequestorType.PROXY` with active HTTP proxy | Returns proxy credentials |
| `ProxyType.NO_PROXY` | Returns `null`, even if old proxy credentials remain in preferences |
| Empty proxy user | Returns `null` |

This is the test that proves the 19-retry lockout mechanism cannot be reintroduced. It should expose the authenticator decision through a package-local helper rather than invoking global `Authenticator` callbacks reflectively.

### Tier 2 — `libpensol` controlled-server integration test

Extend [JCRSolutionFileModelTest.java](./libraries/libpensol/src/test/java/org/pentaho/reporting/libraries/pensol/JCRSolutionFileModelTest.java) or add a neighboring Jersey/Grizzly integration test. The fake server should deliberately:

1. Accept the first valid Basic Auth request and return `Set-Cookie: JSESSIONID=S1`.
2. Mark `S1` expired before the next repository operation.
3. When a request contains expired `Cookie: JSESSIONID=S1`, return:
   - `401 Unauthorized`;
   - `WWW-Authenticate: Basic`;
   - a fresh `Set-Cookie: JSESSIONID=S2`.
4. Accept the retry only when it retains valid Basic Auth but contains no expired `JSESSIONID`.
5. Count requests carrying invalid proxy/other credentials as failed-login attempts.

#### Assertions

| Assertion | Broken implementation | Fixed implementation |
| --- | ---: | ---: |
| First operation after invalidation succeeds | Fails with `401` | Passes |
| Requests generated by that operation | 20 or more under the old authenticator path | At most 2 |
| Failed-login events | 19 or more | 0 |
| Retry contains stale `Cookie: JSESSIONID=S1` | Yes | No |
| Successful retry stores fresh `JSESSIONID=S2` | Not applicable / caller fails | Yes |
| Next request reuses `S2` | Only after a UI-level retry | Yes |
| `CookieHandler.getDefault()` changed by `JCRSolutionFileModel` | Yes | No |

This test is deterministic and fast: cookie invalidation is controlled by the test server, so it does not sleep for the Pentaho Server timeout. It tests real `HttpURLConnection`/Jersey behavior rather than mocking the connector.

### Tier 3 — Optional deployed-server smoke process

For a release candidate or manual validation against a real Pentaho Docker environment, add an opt-in script/process that:

1. Connects PRD to the repository and performs an initial folder read.
2. Invalidates the server session or substitutes an expired request cookie; waiting for the real timeout is not required in the default run.
3. Opens an uncached folder once.
4. Queries `/pentaho/blockedIPsManagement.jsp` with an administrator test account.
5. Attempts PUC login from the same machine/IP using valid credentials.

Pass criteria:

- the folder read succeeds on the first operation;
- no blocked-IP/login-attempt entry is created;
- valid PUC login succeeds;
- the process restores the original session timeout and clears any test block in `finally`.

This tier requires a running Pentaho Server and test credentials, so it belongs in an opt-in integration job rather than the default unit-test command. The unit and controlled-server tiers should run in the normal module test lifecycle.

### Recommended Automation Mapping

| Test/Process | CI frequency | Reproduces old bug? | Verifies fix? |
| --- | --- | --- | --- |
| `ProxySettings` unit tests | Every module build | Yes, through authenticator decision | Yes |
| Grizzly/Jersey stale-session integration test | Every `libpensol` test run | Yes, using controlled `401` + expired cookie | Yes |
| Real Pentaho Docker smoke process | Nightly or release candidate | Yes, end-to-end | Yes |

The smallest useful regression gate is the combination of the Tier 1 and Tier 2 tests. Together they prove that the retry storm is impossible and that transparent session renewal still works.

## 8. Manual Test Runbook

### 8.1 Choose the Correct Manual Test

| Goal | PRD EE required? | Fastest method | What it proves |
| --- | --- | --- | --- |
| Confirm only the post-timeout HTTP/session behavior | No GUI required; the test can use the PRD/`libpensol` runtime libraries | Controlled-server integration test | A stale session cookie is removed and retried safely |
| Reproduce the reported PUC lockout on the installed build | **Yes — PRD EE** | One-minute server timeout, one delayed PRD click, then one PUC login | The actual user-facing ticket is present |
| Verify the final fix in the delivered product | **Yes — a PRD EE build containing the fix** | Repeat the same scenario with the fixed bundle | No first-click error and no PUC/IP lockout |

A standalone `curl` request cannot replace PRD for this ticket. `curl` does not install PRD's JVM-wide `ProxySettings$SettingsAuthenticator`, so it does not reproduce the 20-request `HttpURLConnection` retry loop.

### 8.2 Prerequisites

- Windows host containing the PRD EE bundle, for example:
  `C:\Users\jpereira\pentaho-sandbox\tools\prd-11.1.0.0-500`
- Running Pentaho Server container:
  `ps-11-1-0-0-474-8081-server`
- Server URL:
  `http://localhost:8081/pentaho`
- A valid repository/PUC account for the Basic Auth connection.
- The repository account must have permission to browse:
  `/public/pentaho-operations-mart`.
- An administrator account for `/pentaho/blockedIPsManagement.jsp`.
- Prefer a dedicated, non-production test server and test accounts.

Record the following before each run:

- PRD EE version or build identifier.
- Pentaho Server version/container image.
- Whether the PRD connection uses **Username & Password** or **SSO**.
- The proxy type and whether proxy credentials were previously saved.
- The timestamp at which the first post-timeout PRD action is performed.

### 8.3 Recommended Fast Reproduction: One-Minute Timeout

This is more faithful and more reliable than restarting the Docker container. Tomcat can persist active sessions during a graceful restart, so a restart alone is not guaranteed to invalidate the PRD cookie.

#### Step 1 — Back up the server deployment descriptor

Open PowerShell:

```powershell
docker exec ps-11-1-0-0-474-8081-server sh -c `
  'cp /opt/pentaho-server/tomcat/webapps/pentaho/WEB-INF/web.xml /opt/pentaho-server/tomcat/webapps/pentaho/WEB-INF/web.xml.ppp5051'
```

Verify the backup exists:

```powershell
docker exec ps-11-1-0-0-474-8081-server ls -l `
  /opt/pentaho-server/tomcat/webapps/pentaho/WEB-INF/web.xml.ppp5051
```

#### Step 2 — Set `<session-timeout>` to one minute

The following replaces the current timeout with `1`:

```powershell
docker exec ps-11-1-0-0-474-8081-server sh -c `
  'sed -i "s#<session-timeout>[0-9][0-9]*</session-timeout>#<session-timeout>1</session-timeout>#" /opt/pentaho-server/tomcat/webapps/pentaho/WEB-INF/web.xml'
```

Confirm:

```powershell
docker exec ps-11-1-0-0-474-8081-server grep -n session-timeout `
  /opt/pentaho-server/tomcat/webapps/pentaho/WEB-INF/web.xml
```

Expected:

```text
<session-timeout>1</session-timeout>
```

Restart the container:

```powershell
docker restart ps-11-1-0-0-474-8081-server
```

Wait until PUC is ready:

```powershell
curl.exe --retry 30 --retry-delay 2 --retry-connrefused `
  -o NUL -w "%{http_code}`n" `
  "http://localhost:8081/pentaho/Login"
```

Continue when the command returns an HTTP response such as `200`, `302`, or another expected login redirect.

#### Step 3 — Clear any existing blocked-IP state

From a shell that has the administrator credentials available:

```powershell
curl.exe -u "<admin-user>:<admin-password>" `
  -X POST `
  -d "action=clear" `
  "http://localhost:8081/pentaho/blockedIPsManagement.jsp"
```

Open or retrieve the page and confirm it has no cached entries:

```powershell
curl.exe -u "<admin-user>:<admin-password>" `
  "http://localhost:8081/pentaho/blockedIPsManagement.jsp"
```

The test is invalid if a previous block is still present, because a valid PUC login would already be rejected before PRD is exercised.

### 8.4 Configure PRD EE for the Reproduction

Start the PRD EE bundle. Use the **same PRD build consistently throughout one run**.

#### Broken-build run

Use the unpatched `11.1.0.0-500` PRD EE installation. To make the PUC lockout deterministic:

1. Open PRD settings/preferences.
2. Select the network/proxy settings page.
3. Enter a **fake test-only** proxy user and password, for example:
   - User: `ppp5051-invalid`
   - Password: `ppp5051-test-only`
4. Select **No proxy** if testing the stale saved-credentials condition.
5. Apply/save the settings.
6. Restart PRD if the proxy settings were changed while PRD was already running.

Do not use a real corporate proxy credential. A broken `SettingsAuthenticator` can send that credential to the Pentaho origin server.

The non-empty fake `ProxyUser` is not required to reproduce the first `401`; it is required to reproduce the PUC/IP lockout reliably with the default Jackrabbit provider.

#### Fixed-build run

Use a PRD EE bundle produced from the fixed source. Preserve the same:

- fake proxy settings;
- repository URL;
- account;
- server;
- browser/workstation IP.

Changing any of those between the broken and fixed runs weakens the comparison.

### 8.5 Establish and Expire the PRD Session

1. In PRD, choose **Open From Repository...** (or the equivalent repository-open/publish workflow).
2. In the repository login dialog:
   - URL: `http://localhost:8081/pentaho`
   - Login method: **Login with Username & Password**
   - Enter the valid repository test account.
   - Select **Remember These Settings** only if desired for the test.
3. Connect and browse `/public`.
4. Expand at least one loaded folder so PRD receives and retains a valid `JSESSIONID`.
5. Leave the connection/dialog and PRD open.
6. Do not browse another repository path during the waiting period.
7. Wait **at least 70 seconds** after the last successful repository request. This exceeds the one-minute Tomcat timeout with a small margin.

For a stricter manual run, wait 90 seconds.

### 8.6 Trigger Exactly Once

Perform exactly one repository action after the session expires:

1. Expand an uncached folder, preferably:
   `/public/pentaho-operations-mart`
2. Do not double-click and do not repeat the action yet.
3. Record the timestamp and complete PRD error message.

This is important because the broken client may receive a fresh `JSESSIONID` during the failed attempt. A second click can appear to work and hides the first-attempt defect.

Expected observations:

| Observation | Broken PRD | Fixed PRD |
| --- | --- | --- |
| First action after timeout | Fails with repository authentication/HTTP `401`/`NotAuthorizedException` | Succeeds on that first action |
| Retry count attributable to the action | Approximately 20 HTTP attempts; 19 authenticator retries | At most 2 transport attempts: original + one stale-cookie recovery retry |
| Server failed-login state | Reaches/exceeds the configured maximum, commonly 19 failed attempts in the verified run | Zero new failed-login attempts |
| PRD re-login dialog | May be required only after the failure | Not required for Basic Auth |

### 8.7 Check the PUC Lockout

After the single PRD action, inspect the blocked-IP page again:

```powershell
curl.exe -u "<admin-user>:<admin-password>" `
  "http://localhost:8081/pentaho/blockedIPsManagement.jsp"
```

Then log in to PUC from a browser on the **same workstation** that runs PRD:

```text
http://localhost:8081/pentaho/Login
```

Use valid PUC credentials.

Broken result:

- blocked-IP state contains the client IP and a count at or above the configured maximum;
- valid PUC login is rejected;
- the page reports that the account/IP is temporarily blocked.

Fixed result:

- no new blocked-IP entry/count is created;
- valid PUC login succeeds.

The browser and PRD must originate from the same effective client IP. A NAT, proxy, or remote browser changes the IP key used by `LoginAttemptService` and invalidates that portion of the comparison.

### 8.8 Capture Evidence

Save these items for the test record:

1. PRD/Server versions and build identifiers.
2. Exact timestamp of the single post-timeout click.
3. Screenshot or copied text of the PRD error, if any.
4. `blockedIPsManagement.jsp` before the action and immediately afterward.
5. PUC login result from the same workstation.
6. Relevant Pentaho server log lines around the timestamp.
7. Relevant PRD logs around the timestamp, if available.

Do not capture or attach real proxy, repository, or administrator credentials. Redact `Authorization` headers and cookies from logs and screenshots.

### 8.9 Cleanup and Restore

Clear any intentionally created block:

```powershell
curl.exe -u "<admin-user>:<admin-password>" `
  -X POST `
  -d "action=clear" `
  "http://localhost:8081/pentaho/blockedIPsManagement.jsp"
```

Restore the original `web.xml` from the backup:

```powershell
docker exec ps-11-1-0-0-474-8081-server sh -c `
  'mv /opt/pentaho-server/tomcat/webapps/pentaho/WEB-INF/web.xml.ppp5051 /opt/pentaho-server/tomcat/webapps/pentaho/WEB-INF/web.xml'
```

Restart and verify the restored timeout:

```powershell
docker restart ps-11-1-0-0-474-8081-server
docker exec ps-11-1-0-0-474-8081-server grep -n session-timeout `
  /opt/pentaho-server/tomcat/webapps/pentaho/WEB-INF/web.xml
```

Expected for this local environment:

```text
<session-timeout>120</session-timeout>
```

Finally, restore or remove the fake PRD proxy credentials and confirm normal PUC login.

### 8.10 Quick Optional Docker-Restart Shortcut

For a faster developer check, a container restart can be tried after establishing the PRD session:

```powershell
docker restart ps-11-1-0-0-474-8081-server
```

Then perform the same single PRD action and blocked-IP checks.

This shortcut is **less authoritative** because Tomcat may persist sessions and restore them. If the first PRD action succeeds on the broken build, it does not disprove the bug; repeat with the one-minute timeout procedure, which guarantees invalidation through inactivity.

### 8.11 Pass/Fail Summary

Pass for the final fixed PRD EE build only if all of the following are true:

- the first repository action after the known timeout succeeds;
- no UI-level re-login is required for Basic Auth;
- no new blocked-IP/failed-login state is created;
- valid PUC login succeeds from the same workstation/IP;
- a subsequent repository action remains successful and reuses the renewed session;
- browser/SSO behavior does not start a Basic Auth retry storm when its session expires;
- the original server timeout and proxy settings are restored after testing.

No remote repository was modified during the investigation.
