# Variables for testing the deployed stack from PowerShell.
# Load them into the current session with a leading dot and a space:
#   . .\scripts\aws-vars.ps1
# PowerShell variable names are case-insensitive: don't reuse $R, $Stack, $Group, $ApiUrl, $UserPoolId,
# $ClientId, $Tokens or $Headers for other values.
# Every API call needs a Cognito ID token. Sign in once (the token lasts 60 minutes), then send $Headers:
#   Connect-HealthTracker -Email you@example.com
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

# Signs in to the user pool (ADMIN_USER_PASSWORD_AUTH, uses your AWS credentials) and leaves the tokens in
# $Tokens and the header "Authorization: Bearer <ID token>" in $Headers, both global. Neither the password
# nor any token is printed.
function Connect-HealthTracker {
    param([Parameter(Mandatory)] [string] $Email)

    $securePassword = Read-Host -Prompt "Password for $Email" -AsSecureString
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($securePassword)
    try {
        $authParameters = @{
            USERNAME = $Email
            PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr)
        } | ConvertTo-Json -Compress
        # JSON instead of the shorthand USERNAME=...,PASSWORD=..., which breaks on a comma in the password.
        # Before PowerShell 7.3, quotes inside an argument to a native program must be escaped by hand
        # (backslashes before a quote are doubled, then the quote gets one more backslash).
        if ($PSVersionTable.PSVersion -lt [version] "7.3") {
            $authParameters = $authParameters -replace '(\\*)"', '$1$1\"'
        }
        $result = aws cognito-idp admin-initiate-auth --region $R --user-pool-id $UserPoolId --client-id $ClientId `
            --auth-flow ADMIN_USER_PASSWORD_AUTH --auth-parameters $authParameters --output json
        $exitCode = $LASTEXITCODE
    } finally {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
        Remove-Variable authParameters -ErrorAction SilentlyContinue
    }
    if ($exitCode -ne 0) {
        throw "Sign-in failed for $Email (see the AWS CLI error above)"
    }

    $response = ($result -join "`n") | ConvertFrom-Json
    if (-not $response.AuthenticationResult) {
        # A user created with admin-create-user must replace the temporary password first (NEW_PASSWORD_REQUIRED)
        throw "Sign-in for $Email needs the challenge $($response.ChallengeName); no tokens were issued"
    }

    $global:Tokens = $response.AuthenticationResult
    $global:Headers = @{ Authorization = "Bearer $($global:Tokens.IdToken)" }
    Write-Host "Signed in as $Email. ID token valid for $($global:Tokens.ExpiresIn / 60) minutes (header in `$Headers)."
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
Write-Host "Sign in with:    Connect-HealthTracker -Email <email>"
