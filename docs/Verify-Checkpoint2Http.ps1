# MedQueue checkpoint 2 private HTTP smoke test. Run only after the full suite and review stack checks pass.
# No actual password, session cookie, CSRF token, or HTTP response body is printed.
$ErrorActionPreference = 'Stop'
$origin = 'http://127.0.0.1:18080'
$identity = 'admin@medqueue.example'
$cookieName = 'MEDQUEUE_LOCAL_SESSION'

function Invoke-AuthCheck {
    param(
        [string]$Name,
        [string]$Method,
        [string]$Path,
        [Microsoft.PowerShell.Commands.WebRequestSession]$Session,
        [int]$Expected,
        [hashtable]$Headers = @{},
        [byte[]]$Body = $null
    )
    # Prevent headers from leaking between consecutive requests.
    # Preserve the cookie jar for session lifecycle verification.
    $Session.Headers.Clear()

    $argsMap = @{
        Uri = "$origin/api/v1$Path"
        Method = $Method
        WebSession = $Session
        Headers = $Headers
        UseBasicParsing = $true
        TimeoutSec = 30
        MaximumRedirection = 0
        ErrorAction = 'Stop'
    }
    if ($null -ne $Body) {
        $argsMap.Body = $Body
        $argsMap.ContentType = 'application/json; charset=utf-8'
    }
    $reply = $null
    try {
        $reply = Invoke-WebRequest @argsMap
        $status = [int]$reply.StatusCode
    } catch {
        if ($null -eq $_.Exception.Response) {
            throw "${Name}: request failed without an HTTP status. Stop for review."
        }
        $status = [int]$_.Exception.Response.StatusCode
    }
    if ($status -ne $Expected) { throw "${Name}: expected HTTP $Expected, received $status. Stop for review." }
    Write-Host "${Name}: HTTP $status" -ForegroundColor Green
    return $reply
}

function Get-AuthCsrf {
    param([Microsoft.PowerShell.Commands.WebRequestSession]$Session)
    $reply = Invoke-AuthCheck -Name 'CSRF token retrieval' -Method GET -Path '/auth/csrf' -Session $Session -Expected 200
    if (($reply.Headers['Cache-Control'] -join ',') -notmatch '(?i)no-store') { throw 'CSRF response is not no-store.' }
    $parsed = $reply.Content | ConvertFrom-Json
    if ($parsed.headerName -ne 'X-CSRF-TOKEN' -or [string]::IsNullOrWhiteSpace([string]$parsed.token)) {
        throw 'Unexpected CSRF response shape.'
    }
    return $parsed
}

function Get-PrivateCookieValue {
    param([Microsoft.PowerShell.Commands.WebRequestSession]$Session)
    $cookieEntries = @($Session.Cookies.GetCookies([uri]"$origin/api/v1/me") | Where-Object Name -eq $cookieName)
    if ($cookieEntries.Count -ne 1 -or !$cookieEntries[0].HttpOnly -or $cookieEntries[0].Secure -or !$cookieEntries[0].Value) {
        throw 'Unexpected loopback session cookie.'
    }
    return [string]$cookieEntries[0].Value
}

function New-ReplaySession {
    param([string]$Value)
    $replay = New-Object Microsoft.PowerShell.Commands.WebRequestSession
    $cookie = [System.Net.Cookie]::new($cookieName, $Value, '/')
    $replay.Cookies.Add([uri]"$origin/", $cookie)
    return $replay
}

function Test-SelfShape {
    param($Response)
    $self = $Response.Content | ConvertFrom-Json
    $expectedFields = @('displayName','email','id','kind','memberships')
    if ((Compare-Object ($expectedFields | Sort-Object) ($self.PSObject.Properties.Name | Sort-Object)) -or
        $self.email -cne $identity -or $self.kind -cne 'SUPER_ADMIN' -or !$self.id -or @($self.memberships).Count -ne 0) {
        throw 'Unexpected Self response; details intentionally not printed.'
    }
    return [string]$self.id
}

$session = New-Object Microsoft.PowerShell.Commands.WebRequestSession
$secret = $null
$pointer = [IntPtr]::Zero
$bodyBytes = $null
$plain = $null
$loginResponse = $null
$invalidBytes = $null
$csrfBefore = $null
$csrfAfter = $null
$oldCookie = $null
$newCookie = $null
$oldReplay = $null
$newReplay = $null
$beforeHeaders = $null
$afterHeaders = $null
$csrfOnly = $null
try {
    $null = Invoke-AuthCheck -Name 'Anonymous Self rejected' -Method GET -Path '/me' -Session $session -Expected 401
    $csrfBefore = Get-AuthCsrf -Session $session
    $oldCookie = Get-PrivateCookieValue -Session $session
    $beforeHeaders = @{Origin = $origin}
    $beforeHeaders[[string]$csrfBefore.headerName] = [string]$csrfBefore.token
    $csrfOnly = @{}
    $csrfOnly[[string]$csrfBefore.headerName] = [string]$csrfBefore.token
    $invalidBytes = [Text.Encoding]::UTF8.GetBytes((@{email=$identity; password=[guid]::NewGuid().ToString()} | ConvertTo-Json -Compress))
    $null = Invoke-AuthCheck -Name 'Missing CSRF rejected' -Method POST -Path '/auth/login' -Session $session -Expected 403 -Headers @{Origin=$origin} -Body $invalidBytes
    $null = Invoke-AuthCheck -Name 'Missing Origin rejected' -Method POST -Path '/auth/login' -Session $session -Expected 403 -Headers $csrfOnly -Body $invalidBytes
    $null = Invoke-AuthCheck -Name 'Invalid credentials rejected' -Method POST -Path '/auth/login' -Session $session -Expected 401 -Headers $beforeHeaders -Body $invalidBytes

    $secret = Read-Host 'Existing synthetic administrator password (hidden)' -AsSecureString
    if ($null -eq $secret -or $secret.Length -lt 12 -or $secret.Length -gt 128) { throw 'Password length is outside the accepted bootstrap bounds. Stop.' }
    try {
        $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
        $plain = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer)
        $bodyBytes = [Text.Encoding]::UTF8.GetBytes((@{email=$identity; password=$plain} | ConvertTo-Json -Compress))
        $loginResponse = Invoke-AuthCheck -Name 'Valid administrator login' -Method POST -Path '/auth/login' -Session $session -Expected 200 -Headers $beforeHeaders -Body $bodyBytes
    } finally {
        if ($null -ne $bodyBytes) { [Array]::Clear($bodyBytes,0,$bodyBytes.Length); $bodyBytes = $null }
        $plain = $null
        if ($pointer -ne [IntPtr]::Zero) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer); $pointer = [IntPtr]::Zero }
        if ($null -ne $secret) { $secret.Dispose(); $secret = $null }
    }
    $id = Test-SelfShape -Response $loginResponse
    $newCookie = Get-PrivateCookieValue -Session $session
    if ($oldCookie -ceq $newCookie) { throw 'Session ID did not rotate.' }
    $setCookie = $loginResponse.Headers['Set-Cookie'] -join ';'
    if ($setCookie -notmatch '(?i)HttpOnly' -or $setCookie -notmatch '(?i)SameSite=Lax' -or
        $setCookie -notmatch '(?i)Path=/' -or $setCookie -match '(?i)(?:^|;)\s*Domain=' -or
        $setCookie -match '(?i)(?:^|;)\s*Secure(?:;|$)') { throw 'Unexpected local cookie attributes.' }
    Write-Host 'Session ID rotated; local cookie flags passed.' -ForegroundColor Green

    $oldReplay = New-ReplaySession -Value $oldCookie
    $null = Invoke-AuthCheck -Name 'Pre-login cookie rejected' -Method GET -Path '/me' -Session $oldReplay -Expected 401
    $selfReply = Invoke-AuthCheck -Name 'Authenticated Self' -Method GET -Path '/me' -Session $session -Expected 200
    if ((Test-SelfShape -Response $selfReply) -cne $id) { throw 'Self identity changed unexpectedly.' }
    $null = Invoke-AuthCheck -Name 'Pre-login CSRF rejected' -Method POST -Path '/auth/logout' -Session $session -Expected 403 -Headers $beforeHeaders

    $csrfAfter = Get-AuthCsrf -Session $session
    $afterHeaders = @{Origin = $origin}
    $afterHeaders[[string]$csrfAfter.headerName] = [string]$csrfAfter.token
    $newReplay = New-ReplaySession -Value $newCookie
    $logout = Invoke-AuthCheck -Name 'Logout' -Method POST -Path '/auth/logout' -Session $session -Expected 204 -Headers $afterHeaders
    if (($logout.Headers['Set-Cookie'] -join ';') -notmatch '(?i)Max-Age=0') { throw 'Logout did not expire the cookie.' }
    $null = Invoke-AuthCheck -Name 'Logged-out cookie rejected' -Method GET -Path '/me' -Session $newReplay -Expected 401
    $null = Invoke-AuthCheck -Name 'Logged-out Self rejected' -Method GET -Path '/me' -Session $session -Expected 401
    try {
        $publicManagement = Invoke-WebRequest -UseBasicParsing -Uri "$origin/actuator/health" -TimeoutSec 15 -MaximumRedirection 0 -ErrorAction Stop
        $managementStatus = [int]$publicManagement.StatusCode
    } catch {
        if ($null -eq $_.Exception.Response) { throw 'Public Actuator check failed without HTTP status.' }
        $managementStatus = [int]$_.Exception.Response.StatusCode
    }
    if ($managementStatus -ne 404) { throw "Public Actuator: expected 404, received $managementStatus." }
    Write-Host 'Public Actuator: HTTP 404' -ForegroundColor Green
    Write-Host 'CHECKPOINT 2 PRIVATE HTTP SMOKE PASSED' -ForegroundColor Green
} finally {
    if ($null -ne $invalidBytes) { [Array]::Clear($invalidBytes,0,$invalidBytes.Length) }
    if ($null -ne $bodyBytes) { [Array]::Clear($bodyBytes,0,$bodyBytes.Length) }
    if ($pointer -ne [IntPtr]::Zero) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer) }
    if ($null -ne $secret) { $secret.Dispose() }
    # This script has its own scope; no cookie or token file is created. Immutable strings can remain until GC.
    $plain = $bodyBytes = $secret = $loginResponse = $csrfBefore = $csrfAfter = $oldCookie = $newCookie = $oldReplay = $newReplay = $session = $beforeHeaders = $afterHeaders = $csrfOnly = $null
}
