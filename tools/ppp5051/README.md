# PPP-5051 Real-Server Harness

This directory contains a fast, repeatable headless test for `PPP-5051`. It exercises
the **actual PRD EE libraries** against a **real Pentaho Server** running in Docker.
PRD's Swing UI is not started.

For a simple explanation of the bug, the production changes, and before/after Mermaid
diagrams, see [SOLUTION.md](./SOLUTION.md).

The harness validates two client-side behaviors:

1. PRD's JVM-wide `ProxySettings$SettingsAuthenticator` must not answer an origin
   server's HTTP `401` challenge with proxy credentials.
2. `JCRSolutionFileModel` must recover from an expired `JSESSIONID` without leaving
   the client-side request failed and without creating Pentaho Server failed-login
   entries.

## Why This Is Not a Mock Test

The test uses:

- the `JCRSolutionFileModel`, Jersey client, and `ProxySettings` classes from the
  selected PRD EE `report-designer\lib` directory;
- the real JDK `HttpURLConnection` authentication retry implementation;
- the real Pentaho Server security filters and `LoginAttemptService`;
- the real `/pentaho/blockedIPsManagement.jsp` cache.

It therefore detects both the client retry loop and the server-side PUC/IP lockout.

```mermaid
flowchart TD
  A[PowerShell runner] --> B[Compile Java harness with PRD EE jars]
  B --> C[JCRSolutionFileModel.refresh]
  C --> D[Real Pentaho Server repository API]
  D -->|200 + JSESSIONID| C
  A --> E{Mode}
  E -->|Detect| F[Replace JVM CookieManager session with expired cookie]
  E -->|VerifyFix| G[Set server timeout to 1 minute and wait]
  F --> H[Second JCRSolutionFileModel.refresh]
  G --> H
  H --> I{Client behavior}
  I -->|Broken| J[401 -> SettingsAuthenticator -> up to 20 requests]
  J --> K[LoginAttemptService records failed attempts]
  I -->|Fixed| L[Drop stale cookie and retry once with valid Basic Auth]
  L --> M[Second operation succeeds]
  A --> N[Read blockedIPsManagement.jsp]
  N --> O[ISSUE_REPRODUCED or FIX_VERIFIED]
```

## Modes

| Mode | Duration | Purpose | Session invalidation |
| --- | ---: | --- | --- |
| `Detect` | Usually under 10 seconds | Reproduce the currently installed broken behavior | Replaces the old PRD global-cookie session with an invalid `JSESSIONID` in the harness JVM |
| `VerifyFix` | About 2 minutes fixed / 3–5 minutes broken | Validate a PRD EE candidate containing the fix | Sets Pentaho Server's timeout to one minute, restarts it, then waits 75 seconds |

The broken negative-control path takes longer because it intentionally executes the
old client's repeated `HttpURLConnection` authentication attempts.

`Detect` intentionally succeeds when it proves that the bug is present. `VerifyFix`
succeeds only when the second repository operation succeeds and the blocked-IP cache
remains empty.

`VerifyFix` is the authoritative mode for a fixed candidate. A future fixed
implementation is expected to stop installing a JVM-global `CookieManager`, so its
cookie store cannot be invalidated externally by `Detect`.

## Prerequisites

- Windows PowerShell.
- Java 17 or the Java version used by the PRD EE build, with `java` and `javac` on
  `PATH`.
- A PRD EE `report-designer\lib` directory containing `libpensol`, `report-designer`,
  Jersey, and their dependencies.
- A reachable Pentaho Server. The sample configuration uses:
  - `http://localhost:8081/pentaho`
  - Docker container `ps-11-1-0-0-474-8081-server`
- A valid repository user.
- An administrator user that can access `/pentaho/blockedIPsManagement.jsp`.
- Prefer a dedicated, non-production test server.

## Credential Setup

The script does not print credentials. Set test-only credentials in the current
PowerShell process:

```powershell
$env:PPP5051_REPOSITORY_USERNAME = "admin"
$env:PPP5051_REPOSITORY_PASSWORD = "password"
$env:PPP5051_ADMIN_USERNAME = "admin"
$env:PPP5051_ADMIN_PASSWORD = "password"
```

The same values can be passed directly with parameters, but environment variables
avoid putting test credentials in committed files and are easier to remove:

```powershell
Remove-Item Env:PPP5051_REPOSITORY_USERNAME -ErrorAction SilentlyContinue
Remove-Item Env:PPP5051_REPOSITORY_PASSWORD -ErrorAction SilentlyContinue
Remove-Item Env:PPP5051_ADMIN_USERNAME -ErrorAction SilentlyContinue
Remove-Item Env:PPP5051_ADMIN_PASSWORD -ErrorAction SilentlyContinue
```

Java command-line arguments and process inspection tools can still expose credentials
while the short-lived harness is running. Use dedicated test credentials only.

## Detect the Current Bug

From the repository root:

```powershell
.\tools\ppp5051\run-ppp5051-real-server.ps1 `
  -Mode Detect `
  -PrdLibDirectory "C:\Users\jpereira\pentaho-sandbox\tools\prd-11.1.0.0-500\report-designer\lib"
```

Expected result for an unpatched 11.1 build:

```text
INITIAL_REFRESH=SUCCESS
STALE_COOKIE=INJECTED
SECOND_REFRESH=FAILED
RESULT=ISSUE_REPRODUCED_AT_CLIENT
...
Cached blocked-IP entries after: 1
RESULT=ISSUE_REPRODUCED
```

The exact client exception text can vary by Java/Jersey version. The acceptance
signals are the failed second refresh and real server failed-login entry.

During cleanup the script clears the blocked-IP cache.

## Verify a Fixed PRD EE Candidate

Point `-PrdLibDirectory` to the candidate bundle:

```powershell
.\tools\ppp5051\run-ppp5051-real-server.ps1 `
  -Mode VerifyFix `
  -PrdLibDirectory "C:\path\to\fixed-prd-ee\report-designer\lib" `
  -WaitSeconds 75
```

The script:

1. clears prior blocked-IP entries;
2. copies `web.xml` out of the container as a backup;
3. changes `<session-timeout>` to `1`;
4. restarts the container;
5. performs an initial repository refresh;
6. waits for the server session to expire;
7. performs the second refresh;
8. verifies the blocked-IP cache remains empty;
9. performs a real PUC form login with the same repository credentials and verifies
   the authentication redirect;
10. restores the exact original `web.xml`, verifies the original timeout value, and
    restarts the server;
11. clears test blocked-IP state in `finally`.

Expected result:

```text
INITIAL_REFRESH=SUCCESS
WAIT_SECONDS=75
SECOND_REFRESH=SUCCESS
RESULT=FIX_VERIFIED_AT_CLIENT
...
Cached blocked-IP entries after: 0
PUC login succeeded: /pentaho/Home
RESULT=FIX_VERIFIED
```

`VerifyFix` now fails if the timeout replacement does not produce exactly
`<session-timeout>1</session-timeout>`. This prevents a `sed` no-match from creating a
false pass against a still-live session. The successful PUC form login closes the
acceptance loop from PRD session expiry to the original ticket symptom.

## Save Evidence

Use `-EvidenceDirectory` to retain redacted server-state pages and harness output:

```powershell
.\tools\ppp5051\run-ppp5051-real-server.ps1 `
  -Mode Detect `
  -EvidenceDirectory ".\tools\ppp5051\evidence"
```

The files include:

- `ppp5051-before-*.html`
- `ppp5051-after-*.html`
- `ppp5051-harness-*.log`

Do not commit real cookies, authorization headers, or credentials. The harness log
contains exception classes and messages but is designed not to print the supplied
password.

## State and Safety

The script saves and restores:

- PRD proxy preference keys used by the harness;
- the JVM `Authenticator`;
- the JVM `CookieHandler`;
- the original server `web.xml` in `VerifyFix`;
- the server blocked-IP cache after the run.

Use `-KeepWorkDirectory` only when diagnosing compilation/runtime failures. Without
it, temporary Java classes and files are removed automatically.

`VerifyFix` restarts the selected Docker container. Do not run it against a shared or
production server, and do not run multiple instances concurrently.

## Exit Codes

| Exit code | Meaning |
| ---: | --- |
| `0` | The selected mode completed its expected outcome |
| `1` | Script/test setup, restoration, or assertion failed |
| `2` | `Detect` could not use a JVM-global cookie manager; use `VerifyFix` |
| `10` | Java-side second refresh failed; interpreted by `Detect` as bug evidence |

`run-ppp5051-real-server.ps1` converts Java exit code `10` into overall exit code `0`
only when the real server also shows failed-login state. This prevents a generic Java
error from being reported as reproduction evidence.
