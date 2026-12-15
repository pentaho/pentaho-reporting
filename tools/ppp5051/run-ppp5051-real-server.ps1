[CmdletBinding()]
param(
  [ValidateSet( "Detect", "VerifyFix" )]
  [string] $Mode = "Detect",

  [string] $PrdLibDirectory =
    "C:\Users\jpereira\pentaho-sandbox\tools\prd-11.1.0.0-500\report-designer\lib",

  [string] $PentahoBaseUrl = "http://localhost:8081/pentaho",

  [string] $ContainerName = "ps-11-1-0-0-474-8081-server",

  [int] $WaitSeconds = 75,

  [string] $RepositoryUsername = $env:PPP5051_REPOSITORY_USERNAME,

  [string] $RepositoryPassword = $env:PPP5051_REPOSITORY_PASSWORD,

  [string] $AdminUsername = $env:PPP5051_ADMIN_USERNAME,

  [string] $AdminPassword = $env:PPP5051_ADMIN_PASSWORD,

  [string] $EvidenceDirectory,

  [switch] $KeepWorkDirectory
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

function Assert-Command([string] $name) {
  if (-not (Get-Command $name -ErrorAction SilentlyContinue)) {
    throw "Required command not found on PATH: $name"
  }
}

function Invoke-Curl(
  [string] $url,
  [string] $username,
  [string] $password,
  [string[]] $additionalArguments = @()
) {
  $output = & curl.exe --silent --show-error --user "${username}:${password}" @additionalArguments $url
  if ($LASTEXITCODE -ne 0) {
    throw "curl failed with exit code $LASTEXITCODE for $url"
  }
  return ($output -join "`n")
}

function Get-BlockedEntryCount([string] $html) {
  $match = [regex]::Match(
    $html,
    "Total Cached Entries:</strong>\s*([0-9]+)",
    [System.Text.RegularExpressions.RegexOptions]::IgnoreCase
  )
  if (-not $match.Success) {
    throw "Could not parse the blocked-IP page. Confirm the URL and administrator credentials."
  }
  return [int] $match.Groups[1].Value
}

function Set-ServerTimeout([int] $minutes) {
  & docker exec $ContainerName sh -c (
    "sed -i 's#<session-timeout>[0-9][0-9]*</session-timeout>#<session-timeout>" +
    $minutes + "</session-timeout>#' " + $script:WebXmlContainerPath
  )
  if ($LASTEXITCODE -ne 0) {
    throw "Unable to update the server session timeout."
  }

  $actualTimeout = Get-ServerTimeout
  if ($actualTimeout -ne $minutes) {
    throw "Server session-timeout substitution failed: expected=$minutes actual=$actualTimeout"
  }
}

function Get-ServerTimeout() {
  $timeoutOutput = & docker exec $ContainerName grep -o `
    "<session-timeout>[0-9][0-9]*</session-timeout>" $script:WebXmlContainerPath
  if ($LASTEXITCODE -ne 0) {
    throw "Unable to read the server session timeout."
  }
  $match = [regex]::Match( ($timeoutOutput -join "`n"), "<session-timeout>([0-9]+)</session-timeout>" )
  if (-not $match.Success) {
    throw "Unable to parse the server session timeout."
  }
  return [int] $match.Groups[1].Value
}

function Test-PucLogin([string] $username, [string] $password, [string] $workPath) {
  $cookieJar = Join-Path $workPath "puc-cookies.txt"
  $headersFile = Join-Path $workPath "puc-login-headers.txt"
  $loginUri = [Uri] $PentahoBaseUrl
  $origin = "$($loginUri.Scheme)://$($loginUri.Authority)"

  & curl.exe --silent --show-error --location --cookie $cookieJar --cookie-jar $cookieJar `
    "$PentahoBaseUrl/Login" --output NUL
  if ($LASTEXITCODE -ne 0) {
    throw "Unable to initialize a PUC login session."
  }

  & curl.exe --silent --show-error --cookie $cookieJar --cookie-jar $cookieJar `
    --request POST `
    --header "Origin: $origin" `
    --header "Referer: $PentahoBaseUrl/content/login/web/index.html" `
    --header "Content-Type: application/x-www-form-urlencoded" `
    --data-urlencode "j_username=$username" `
    --data-urlencode "j_password=$password" `
    --dump-header $headersFile `
    "$PentahoBaseUrl/j_spring_security_check" --output NUL
  if ($LASTEXITCODE -ne 0) {
    throw "PUC login request failed."
  }

  $headers = [System.IO.File]::ReadAllText( $headersFile )
  if ($headers -notmatch "(?mi)^HTTP/\S+\s+302") {
    throw "PUC login did not return the expected 302 authentication redirect."
  }
  $location = [regex]::Match( $headers, "(?mi)^Location:\s*([^\r\n]+)" )
  if (-not $location.Success -or $location.Groups[1].Value -match "/Login") {
    throw "PUC login was rejected or redirected back to Login."
  }
  return $location.Groups[1].Value.Trim()
}

function Wait-ForServer() {
  for ($attempt = 1; $attempt -le 45; $attempt++) {
    & curl.exe --silent --output NUL "$PentahoBaseUrl/Login"
    if ($LASTEXITCODE -eq 0) {
      return
    }
    Start-Sleep -Seconds 2
  }
  throw "Pentaho Server did not become ready at $PentahoBaseUrl"
}

Assert-Command "javac"
Assert-Command "java"
Assert-Command "curl.exe"

$scriptDirectory = Split-Path -Parent $MyInvocation.MyCommand.Path
$javaSource = Join-Path $scriptDirectory "PPP5051RealServerHarness.java"

if (-not (Test-Path -LiteralPath $javaSource -PathType Leaf)) {
  throw "Harness source not found: $javaSource"
}
if (-not (Test-Path -LiteralPath $PrdLibDirectory -PathType Container)) {
  throw "PRD library directory not found: $PrdLibDirectory"
}
if ([string]::IsNullOrWhiteSpace($RepositoryUsername) -or [string]::IsNullOrWhiteSpace($RepositoryPassword)) {
  throw "Set PPP5051_REPOSITORY_USERNAME and PPP5051_REPOSITORY_PASSWORD, or pass -RepositoryUsername/-RepositoryPassword."
}
if ([string]::IsNullOrWhiteSpace($AdminUsername)) {
  $AdminUsername = $RepositoryUsername
}
if ([string]::IsNullOrWhiteSpace($AdminPassword)) {
  $AdminPassword = $RepositoryPassword
}

$blockedPageUrl = "$PentahoBaseUrl/blockedIPsManagement.jsp"
$script:WebXmlContainerPath = "/opt/pentaho-server/tomcat/webapps/pentaho/WEB-INF/web.xml"
$workDirectory = Join-Path ([System.IO.Path]::GetTempPath()) ("ppp5051-" + [guid]::NewGuid().ToString("N"))
$webXmlBackup = Join-Path $workDirectory "web.xml.original"
$serverTimeoutChanged = $false
$originalServerTimeout = $null
$javaExitCode = -1
$javaOutput = @()

New-Item -ItemType Directory -Path $workDirectory | Out-Null

try {
  if (-not [string]::IsNullOrWhiteSpace($EvidenceDirectory)) {
    New-Item -ItemType Directory -Force -Path $EvidenceDirectory | Out-Null
  }

  Write-Host "Clearing prior login-attempt state..."
  [void] (Invoke-Curl $blockedPageUrl $AdminUsername $AdminPassword @(
    "--request", "POST",
    "--data", "action=clear"
  ))

  $beforeHtml = Invoke-Curl $blockedPageUrl $AdminUsername $AdminPassword
  $beforeCount = Get-BlockedEntryCount $beforeHtml
  if ($beforeCount -ne 0) {
    throw "Blocked-IP cache was not empty after clear (entries=$beforeCount)."
  }

  if ($Mode -eq "VerifyFix") {
    Assert-Command "docker"
    & docker inspect $ContainerName | Out-Null
    if ($LASTEXITCODE -ne 0) {
      throw "Docker container not found or unavailable: $ContainerName"
    }

    & docker cp "${ContainerName}:$($script:WebXmlContainerPath)" $webXmlBackup
    if ($LASTEXITCODE -ne 0) {
      throw "Unable to back up $($script:WebXmlContainerPath)"
    }
    $originalServerTimeout = Get-ServerTimeout

    Set-ServerTimeout 1
    $serverTimeoutChanged = $true
    & docker restart $ContainerName | Out-Null
    Wait-ForServer
  }

  Write-Host "Compiling the Java harness..."
  $classPath = "$PrdLibDirectory\*"
  & javac -encoding UTF-8 -cp $classPath -d $workDirectory $javaSource
  if ($LASTEXITCODE -ne 0) {
    throw "The Java harness did not compile."
  }

  $javaMode = if ($Mode -eq "Detect") { "inject-stale" } else { "wait-timeout" }
  Write-Host "Running $Mode against $PentahoBaseUrl..."
  $oldErrorActionPreference = $ErrorActionPreference
  try {
    $ErrorActionPreference = "Continue"
    $javaOutput = & java "-Dhttp.maxRedirects=20" `
      -cp "$workDirectory;$PrdLibDirectory\*" `
      PPP5051RealServerHarness `
      $PentahoBaseUrl $RepositoryUsername $RepositoryPassword $javaMode $WaitSeconds 2>&1
    $javaExitCode = $LASTEXITCODE
  }
  finally {
    $ErrorActionPreference = $oldErrorActionPreference
  }
  $javaOutput | ForEach-Object { Write-Host $_ }

  $afterHtml = Invoke-Curl $blockedPageUrl $AdminUsername $AdminPassword
  $afterCount = Get-BlockedEntryCount $afterHtml
  $pucLoginLocation = $null
  if ($Mode -eq "VerifyFix" -and $javaExitCode -eq 0 -and $afterCount -eq 0) {
    $pucLoginLocation = Test-PucLogin $RepositoryUsername $RepositoryPassword $workDirectory
    Write-Host "PUC login succeeded: $pucLoginLocation"
  }

  if (-not [string]::IsNullOrWhiteSpace($EvidenceDirectory)) {
    $timestamp = Get-Date -Format "yyyyMMdd-HHmmss"
    [System.IO.File]::WriteAllText(
      (Join-Path $EvidenceDirectory "ppp5051-before-$timestamp.html"),
      $beforeHtml
    )
    [System.IO.File]::WriteAllText(
      (Join-Path $EvidenceDirectory "ppp5051-after-$timestamp.html"),
      $afterHtml
    )
    [System.IO.File]::WriteAllLines(
      (Join-Path $EvidenceDirectory "ppp5051-harness-$timestamp.log"),
      [string[]] $javaOutput
    )
  }

  Write-Host ""
  Write-Host "Summary"
  Write-Host "  Mode: $Mode"
  Write-Host "  Java exit code: $javaExitCode"
  Write-Host "  Cached blocked-IP entries before: $beforeCount"
  Write-Host "  Cached blocked-IP entries after: $afterCount"

  if ($Mode -eq "Detect") {
    if ($javaExitCode -eq 10 -and $afterCount -gt 0) {
      Write-Host "RESULT=ISSUE_REPRODUCED"
      Write-Host "The second repository call failed and the real server recorded failed-login activity."
      exit 0
    }
    if ($javaExitCode -eq 20) {
      Write-Warning "No JVM-global CookieManager was installed. This may be a fixed or differently packaged candidate; run -Mode VerifyFix."
      exit 2
    }
    throw "Detection expected a failed second refresh plus blocked-IP entries, but that combination was not observed."
  }

  if ($javaExitCode -eq 0 -and $afterCount -eq 0 -and $null -ne $pucLoginLocation) {
    Write-Host "RESULT=FIX_VERIFIED"
    exit 0
  }

  throw "Fix verification failed: javaExitCode=$javaExitCode cachedEntries=$afterCount"
}
finally {
  $cleanupFailure = $null
  try {
    if ($serverTimeoutChanged -and (Test-Path -LiteralPath $webXmlBackup)) {
      Write-Host "Restoring original server web.xml..."
      & docker cp $webXmlBackup "${ContainerName}:$($script:WebXmlContainerPath)" | Out-Null
      if ($LASTEXITCODE -eq 0) {
        & docker restart $ContainerName | Out-Null
        Wait-ForServer
        $restoredTimeout = Get-ServerTimeout
        if ($restoredTimeout -ne $originalServerTimeout) {
          throw "Original server timeout was not restored: expected=$originalServerTimeout actual=$restoredTimeout"
        }
        Write-Host "Restored server session-timeout: $restoredTimeout"
      }
      else {
        throw "Unable to restore the original server web.xml."
      }
    }
  }
  catch {
    $cleanupFailure = "Server restoration failed: $($_.Exception.Message)"
  }

  try {
    [void] (Invoke-Curl $blockedPageUrl $AdminUsername $AdminPassword @(
      "--request", "POST",
      "--data", "action=clear"
    ))
  }
  catch {
    if ($null -eq $cleanupFailure) {
      $cleanupFailure = "Unable to clear the blocked-IP cache during cleanup: $($_.Exception.Message)"
    }
  }

  if ($KeepWorkDirectory) {
    Write-Host "Work directory retained at: $workDirectory"
  }
  else {
    Remove-Item -LiteralPath $workDirectory -Recurse -Force -ErrorAction SilentlyContinue
  }

  if ($null -ne $cleanupFailure) {
    throw $cleanupFailure
  }
}
