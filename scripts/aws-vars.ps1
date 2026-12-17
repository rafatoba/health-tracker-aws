# Variables for testing the deployed stack from PowerShell (Windows PowerShell 5.1 or PowerShell 7).
# Load them into the current session with a leading dot and a space:
#   . .\scripts\aws-vars.ps1
# PowerShell variable names are case-insensitive: don't reuse $R, $Stack, $Group, $ApiUrl, $UserPoolId,
# $ClientId, $LoginUrl, $Tokens or $Headers for other values.
# Every API call needs a Cognito access token with the scope health-tracker/api. Sign in once in the browser
# (the token lasts 60 minutes), then send $Headers:
#   Connect-HealthTracker
#   Invoke-RestMethod -Uri "$($ApiUrl)ping" -Headers $Headers

$R = "eu-north-1"
$Stack = "health-tracker-aws-dev"
$Group = "$Stack-reminders"

function Get-StackOutput([string] $Key) {
    aws cloudformation describe-stacks --stack-name $Stack --region $R --query "Stacks[0].Outputs[?OutputKey=='$Key'].OutputValue" --output text
}

$ApiUrl = Get-StackOutput "ApiUrl"
$QueueUrl = Get-StackOutput "RemindersQueueUrl"
$DlqUrl = Get-StackOutput "RemindersDlqUrl"
$SchedulerDlqUrl = Get-StackOutput "SchedulerDlqUrl"
$UserPoolId = Get-StackOutput "UserPoolId"
$ClientId = Get-StackOutput "UserPoolClientId"
$LoginUrl = Get-StackOutput "LoginBaseUrl"

# Signs in through Cognito's managed login with authorization code + PKCE: opens the sign-in page in the
# browser, receives the code on http://localhost:8765/callback (the app client's callback URL) and exchanges
# it for tokens. Leaves the token endpoint's response in $Tokens (access_token, id_token, refresh_token,
# expires_in) and the header "Authorization: Bearer <access token>" in $Headers, both global. Needs no AWS
# credentials. No token, code or verifier is printed. prompt=login always shows the sign-in form, so this is
# also how to switch users.
function Connect-HealthTracker {
    $redirectUri = "http://localhost:8765/callback"
    $scope = "openid email health-tracker/api"
    if (-not $LoginUrl -or $LoginUrl -eq "None" -or -not $ClientId -or $ClientId -eq "None") {
        throw "No LoginBaseUrl or UserPoolClientId in the outputs of ${Stack}: deploy the stack, then load this script again"
    }

    function ConvertTo-Base64Url([byte[]] $Bytes) {
        [Convert]::ToBase64String($Bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_')
    }

    function New-RandomBase64Url([int] $ByteCount) {
        $bytes = New-Object byte[] $ByteCount
        $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
        ConvertTo-Base64Url $bytes
    }

    function Send-CallbackPage($Context, [int] $StatusCode, [string] $Message) {
        $html = "<!DOCTYPE html><html><head><meta charset=`"utf-8`"><title>Health Tracker</title></head>" +
            "<body style=`"font-family: sans-serif`"><p>$([Net.WebUtility]::HtmlEncode($Message))</p></body></html>"
        $bytes = [Text.Encoding]::UTF8.GetBytes($html)
        $Context.Response.StatusCode = $StatusCode
        $Context.Response.ContentType = "text/html; charset=utf-8"
        $Context.Response.ContentLength64 = $bytes.Length
        $Context.Response.OutputStream.Write($bytes, 0, $bytes.Length)
        $Context.Response.Close()
    }

    # 1. PKCE (RFC 7636): a random verifier that never leaves this function until the token request, and its
    #    SHA-256 hash (the challenge) in the authorize URL.
    $verifier = New-RandomBase64Url 32
    $sha256 = [Security.Cryptography.SHA256]::Create()
    try {
        $challenge = ConvertTo-Base64Url ($sha256.ComputeHash([Text.Encoding]::ASCII.GetBytes($verifier)))
    } finally {
        $sha256.Dispose()
    }
    # 2. state: the callback must bring it back unchanged, so a redirect this call did not start is rejected.
    $state = New-RandomBase64Url 16

    $query = [ordered] @{
        response_type         = "code"
        client_id             = $ClientId
        redirect_uri          = $redirectUri
        scope                 = $scope
        state                 = $state
        code_challenge        = $challenge
        code_challenge_method = "S256"
        prompt                = "login"
    }
    $authorizeUrl = "$LoginUrl/oauth2/authorize?" +
        (($query.GetEnumerator() | ForEach-Object { "$($_.Key)=$([Uri]::EscapeDataString($_.Value))" }) -join "&")

    # 3. Listen before opening the browser, so the redirect cannot arrive first. A localhost prefix needs no
    #    administrator rights.
    $listener = New-Object Net.HttpListener
    $listener.Prefixes.Add("http://localhost:8765/")
    try {
        $listener.Start()
        Write-Host "Opening the sign-in page in the browser (waiting up to 3 minutes)..."
        Start-Process $authorizeUrl

        # 4. Wait for /callback. Short waits keep Ctrl+C working; other paths (favicon.ico) get a 404.
        $deadline = [DateTime]::UtcNow.AddMinutes(3)
        $pending = $null
        while ($true) {
            if (-not $pending) { $pending = $listener.GetContextAsync() }
            while (-not $pending.Wait(500)) {
                if ([DateTime]::UtcNow -ge $deadline) {
                    throw "No sign-in within 3 minutes; run Connect-HealthTracker again"
                }
            }
            $context = $pending.GetAwaiter().GetResult()
            $pending = $null
            if ($context.Request.Url.AbsolutePath -eq "/callback") { break }
            $context.Response.StatusCode = 404
            $context.Response.Close()
        }

        $callback = $context.Request.QueryString
        if (-not [string]::Equals($callback["state"], $state, [StringComparison]::Ordinal)) {
            Send-CallbackPage $context 400 "Sign-in failed: unexpected state. Close this tab and try again."
            throw "Sign-in failed: the callback's state does not match this sign-in"
        }
        if ($callback["error"]) {
            Send-CallbackPage $context 400 "Sign-in failed. Close this tab and see PowerShell."
            throw "Sign-in failed: $($callback['error']) $($callback['error_description'])"
        }
        $code = $callback["code"]
        if (-not $code) {
            Send-CallbackPage $context 400 "Sign-in failed. Close this tab and see PowerShell."
            throw "Sign-in failed: the callback has no code"
        }
        Send-CallbackPage $context 200 "Signed in to Health Tracker. You can close this tab."
    } finally {
        $listener.Close()
    }

    # 5. Exchange the code for tokens. The verifier proves this is the client that started the sign-in.
    #    Windows PowerShell 5.1 may not offer TLS 1.2 by default; Cognito requires it.
    if ($PSVersionTable.PSVersion.Major -lt 6) {
        [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
    }
    $form = [ordered] @{
        grant_type    = "authorization_code"
        client_id     = $ClientId
        code          = $code
        redirect_uri  = $redirectUri
        code_verifier = $verifier
    }
    $body = ($form.GetEnumerator() | ForEach-Object { "$($_.Key)=$([Uri]::EscapeDataString($_.Value))" }) -join "&"
    try {
        $response = Invoke-RestMethod -Method Post -Uri "$LoginUrl/oauth2/token" `
            -ContentType "application/x-www-form-urlencoded" -Body $body
    } catch {
        throw "Token request failed: $($_.Exception.Message) $($_.ErrorDetails.Message)"
    }

    $global:Tokens = $response
    $global:Headers = @{ Authorization = "Bearer $($response.access_token)" }

    # Who signed in, from the ID token's payload (only displayed; the API checks the access token itself).
    $who = "a Health Tracker user"
    try {
        $payload = $response.id_token.Split('.')[1].Replace('-', '+').Replace('_', '/')
        $payload += "=" * ((4 - $payload.Length % 4) % 4)
        $email = ([Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($payload)) | ConvertFrom-Json).email
        if ($email) { $who = $email }
    } catch { }
    Write-Host "Signed in as $who. Access token valid for $($response.expires_in / 60) minutes (header in `$Headers)."
}

Write-Host "Region:          $R"
Write-Host "Stack:           $Stack"
Write-Host "Schedule group:  $Group"
Write-Host "ApiUrl:          $ApiUrl"
Write-Host "QueueUrl:        $QueueUrl"
Write-Host "DlqUrl:          $DlqUrl"
Write-Host "SchedulerDlqUrl: $SchedulerDlqUrl"
Write-Host "UserPoolId:      $UserPoolId"
Write-Host "ClientId:        $ClientId"
Write-Host "LoginUrl:        $LoginUrl"
Write-Host "Sign in with:    Connect-HealthTracker"
