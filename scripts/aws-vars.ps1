# Variables for testing the deployed stack from PowerShell.
# Load them into the current session with a leading dot and a space:
#   . .\scripts\aws-vars.ps1
# PowerShell variable names are case-insensitive: don't reuse $R, $Stack, $Group or $ApiUrl for other values.
# Every API call needs the API key header:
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
$ApiKeyId = Get-StackOutput "ApiKeyId"
# The stack only outputs the key id; the value is read here and never printed
$ApiKey = aws apigateway get-api-key --api-key $ApiKeyId --include-value --region $R --query value --output text
$Headers = @{ "x-api-key" = $ApiKey }

Write-Host "Region:          $R"
Write-Host "Stack:           $Stack"
Write-Host "Schedule group:  $Group"
Write-Host "ApiUrl:          $ApiUrl"
Write-Host "QueueUrl:        $QueueUrl"
Write-Host "DlqUrl:          $DlqUrl"
Write-Host "SchedulerDlqUrl: $SchedulerDlqUrl"
Write-Host "ApiKeyId:        $ApiKeyId (value in `$ApiKey, header in `$Headers)"
