# PPP-5051 Solution Explained

## Short version

PPP-5051 happened because PRD combined two unrelated global features:

1. a JVM-wide cookie manager saved an expired Pentaho `JSESSIONID`;
2. a JVM-wide authenticator answered an origin-server `401` using **proxy credentials**.

When Tomcat rejected the expired cookie, JDK `HttpURLConnection` interpreted the
`401` as an authentication challenge. It called PRD's authenticator, replaced the
valid Pentaho Basic Auth header with proxy credentials, and retried repeatedly.
Pentaho Server counted the repeated bad credentials and blocked that client IP.

The fix separates those concerns:

- **Proxy credentials are used only for actual proxy challenges.**
- **Basic Auth repository sessions are managed by the Jersey client that owns them.**
- **An expired session is retried once without its stale cookie.**

For the current master version, all production changes are in
`pentaho/pentaho-reporting`. No `pentaho-platform` server change is required.

## What failed

```mermaid
sequenceDiagram
    participant PRD as PRD / libpensol
    participant CM as JVM CookieManager
    participant A as ProxySettings Authenticator
    participant PS as Pentaho Server

    PRD->>CM: Save JSESSIONID=S1
    Note over PS: S1 expires
    PRD->>PS: Basic user/password + Cookie: S1
    PS-->>PRD: 401 + new session challenge
    PRD->>A: JDK asks for HTTP 401 credentials
    A-->>PRD: Proxy username/password
    loop Up to 19 retries
        PRD->>PS: Basic proxy-user/proxy-password
        PS-->>PRD: 401 invalid Pentaho credentials
    end
    PS->>PS: Failed-login count crosses maximum
    Note over PRD,PS: PRD reports 401 and PUC blocks the client IP
```

### Why the second click sometimes appeared to work

The first `401` can include a fresh cookie. The old global cookie manager stores that
cookie even though the operation fails. A second click therefore sends the new cookie
and can succeed. That timing detail hides the first-click defect but does not remove
the retry storm or server lockout.

## What changed

```mermaid
sequenceDiagram
    participant PRD as PRD / libpensol
    participant LC as Per-client CookieManager
    participant A as ProxySettings Authenticator
    participant PS as Pentaho Server

    PRD->>LC: Save JSESSIONID=S1 locally
    Note over PS: S1 expires
    PRD->>PS: Basic user/password + Cookie: S1
    PS-->>PRD: 401 + new session challenge
    Note over A: Origin HTTP 401 is not a proxy challenge
    PRD->>LC: Clear stale S1
    PRD->>PS: Retry once with Basic user/password, no Cookie
    PS-->>PRD: 200 + JSESSIONID=S2
    PRD->>LC: Save S2 for this client
    Note over PRD,PS: First user action succeeds; no bad-login burst
```

## Production changes

### 1. Scope proxy credentials correctly

[`ProxySettings.java`](../../designer/report-designer/src/main/java/org/pentaho/reporting/designer/core/settings/ProxySettings.java)
now returns credentials only when:

- the JDK reports `RequestorType.PROXY` (`407`-style proxy authentication); or
- the request uses SOCKS5 and a SOCKS proxy host is configured.

It returns `null` for:

- origin HTTP/HTTPS `401` challenges;
- HTTP proxy-authentication fallback probes whose host is not the configured proxy
  host;
- `NO_PROXY`;
- missing proxy users;
- SOCKS5 requests without an active SOCKS host.

Saved proxy credentials can remain in PRD preferences without being sent to a
Pentaho origin server.

### 2. Replace JVM-global cookies with per-client cookies

[`JCRSolutionFileModel.java`](../../libraries/libpensol/src/main/java/org/pentaho/reporting/libraries/pensol/JCRSolutionFileModel.java)
no longer calls `CookieHandler.setDefault(...)`.

Basic Auth clients use
[`SessionAwareConnectorProvider.java`](../../libraries/libpensol/src/main/java/org/pentaho/reporting/libraries/pensol/SessionAwareConnectorProvider.java):

1. the client uses Jersey's Apache connector with Apache's automatic cookie
   handling disabled and system properties enabled so PRD proxy settings remain
   effective;
2. the session-aware wrapper owns the only `CookieManager`;
3. it attaches a cached `JSESSIONID` only to requests made by that Jersey client;
4. it stores response cookies;
5. when a request carrying a cached cookie receives `401`, it closes that response,
   clears stale cookies, and retries once without `Cookie`;
6. valid Basic Auth is retained on the copied request;
7. the new session cookie is saved from the successful response.

Only a **request that already carried a cached cookie** is retried. A real invalid
Pentaho username/password failure is not hidden by the session recovery logic.

The Apache transport is required for isolation. Jersey's `HttpUrlConnectorProvider`
uses the JVM-global `CookieHandler`, so an unrelated cookie can still enter the
request even when the private store is empty. The Apache connector does not use that
global Java cookie handler; with `ApacheClientProperties.DISABLE_COOKIES`, only the
session-aware wrapper participates in repository cookie handling.

### 3. Keep write retries safe

Jersey marks a streamed entity as written after the first request. Replay of a
consumed `InputStream` is unsafe.

`JCRSolutionFileModel.setData(...)` therefore sends report bytes as `byte[]`, which
is repeatable. The connector copies the request before the initial send so the
recovery request still has its headers and body. The current `JCRSolutionFileModel`
operations use no other non-repeatable entity.

`PublishRestUtil` is not wrapped by the stale-session connector. Removing the global
cookie manager prevents it from receiving cookies belonging to a different client.

### 4. Preserve browser/SSO behavior

When PRD receives a browser-provided `sessionId`, the client still sends that cookie
explicitly. The SSO client also uses Apache with automatic cookies disabled and
system proxy properties enabled, so response cookies cannot leak into the JVM-global
`CookieHandler`. PRD does not possess a Basic Auth username/password to recover that
external session, so an expired SSO session fails once and is handled by the existing
session-expired UI flow. It no longer triggers a Basic Auth retry storm.

## Why this fixes the ticket

```mermaid
flowchart TD
  A[Stale JSESSIONID] --> B[Pentaho returns 401]
  B --> C{Does SettingsAuthenticator answer?}
  C -->|Before| D[Proxy credentials]
  D --> E[Repeated 401]
  E --> F[LoginAttemptService threshold reached]
  F --> G[PUC/client IP blocked]
  C -->|After| H[Returns null]
  H --> I[Local client clears stale cookie]
  I --> J[One retry with valid Basic Auth]
  J --> K[200 and fresh JSESSIONID]
  K --> L[No failed-login burst]
```

The lockout is fixed at the source of the retry storm. It does not depend on a UI
re-login dialog, a server exception type, or a particular authentication provider.
The stale-cookie recovery then addresses the independent first-click `401`.

## Tests

### Authenticator unit tests

[`ProxySettingsTest.java`](../../designer/report-designer/src/test/java/org/pentaho/reporting/designer/core/settings/ProxySettingsTest.java)
covers:

- HTTP/HTTPS origin `401` is not answered;
- `NO_PROXY` ignores previously saved credentials;
- empty proxy user is not answered;
- HTTP proxy challenge receives credentials;
- configured SOCKS5 challenge receives credentials;
- unconfigured SOCKS5 challenge is not answered.
- proxy probe for the origin host but a different port is not answered.

### Transport integration tests

[`JCRSolutionFileModelTest.java`](../../libraries/libpensol/src/test/java/org/pentaho/reporting/libraries/pensol/JCRSolutionFileModelTest.java)
starts a real local HTTP server and verifies:

- valid `JSESSIONID` reuse;
- one stale-cookie recovery retry;
- no change to the JVM-global `CookieHandler`;
- no unrelated JVM-global cookie reaches the repository request;
- replacement cookie reuse on the next request;
- repeatable `byte[]` upload content on the retry.

[`SSOProxyIsolationTest.java`](../../designer/report-designer-extension-pentaho/src/test/java/org/pentaho/reporting/designer/extensions/pentaho/repository/SSOProxyIsolationTest.java)
configures an active PRD proxy, sends an expired SSO cookie to a real local HTTP
server, receives a Basic `401`, and verifies there is exactly one request. This covers
Apache's `SERVER` then `PROXY` authenticator probe without requiring a real corporate
proxy. A second test uses `localhost` for both the repository origin and configured
proxy, with different ports, and verifies the configured proxy credentials still do
not cross that port boundary.

### Real Pentaho Server test

[`run-ppp5051-real-server.ps1`](./run-ppp5051-real-server.ps1) runs the packaged
PRD jars against Docker Pentaho Server:

```powershell
.\tools\ppp5051\run-ppp5051-real-server.ps1 `
  -Mode VerifyFix `
  -PrdLibDirectory "C:\path\to\fixed-prd-ee\report-designer\lib"
```

`VerifyFix`:

1. backs up `web.xml`;
2. sets the timeout to one minute;
3. establishes a real PRD repository session;
4. waits 75 seconds;
5. performs the second repository operation;
6. verifies the blocked-IP cache remains zero;
7. submits a real PUC login with the same user and verifies the authentication
   redirect;
8. restores the original server configuration, confirms its exact timeout, and
   clears test state.

## Repository scope

| Repository | Needed for master fix? | Why |
| --- | --- | --- |
| `pentaho/pentaho-reporting` | **Yes** | Owns PRD authenticator, `libpensol`, Jersey client, tests, and packaging |
| Pentaho Server / platform repository | No | The retry source is in PRD; the server behaves correctly by counting failed authentication |
| PDI repository | No | PDI uses a different client and does not install PRD's authenticator |
| EE packaging repository | No source change assumed | It must consume the resulting reporting artifacts through the normal release build |

## Limitation for older releases

The ticket originated on Pentaho 9.3, which used Jersey 1. The master implementation
uses Jakarta WS/Jersey 3's `ConnectorProvider`. A 9.3 backport should preserve the same
algorithm but implement it with Jersey 1 APIs. The `ProxySettings` authenticator rule
is conceptually the same across both versions.
