# Puts the site on AWS ("up", costs about $0.15 an hour) or takes it down again ("down").
# Terraform first shows what will change, and only does it when you type "yes".
param([Parameter(Mandatory)][ValidateSet('up', 'down')][string]$State)

aws configure export-credentials --format powershell | Out-String | Invoke-Expression
if ($LASTEXITCODE) { throw 'Sign in first: aws login' }

terraform "-chdir=$PSScriptRoot" init -input=false | Out-Null
if ($LASTEXITCODE) { throw 'terraform init failed' }

if ($State -eq 'down') {
    # Without variables, everything that costs money is deleted.
    terraform "-chdir=$PSScriptRoot" apply
    if ($LASTEXITCODE) { throw 'It may still be running and costing money. Run this again.' }
    Write-Host 'The servers and the database are gone. Nothing here costs money now.'
    exit
}

# Version 1 is the placeholder that Terraform made.
$missing = aws ssm describe-parameters --region us-east-2 --output text --parameter-filters 'Key=Name,Option=BeginsWith,Values=/readme-runner/' --query 'Parameters[?Version==`1` && Name!=`/readme-runner/database-password`].Name'
if ($LASTEXITCODE) { throw 'Could not check the keys' }
if ($missing) { throw "Set these keys first, see README.md: $missing" }

terraform "-chdir=$PSScriptRoot" apply -var run_servers=true -var open_to_public=true
if ($LASTEXITCODE) { throw 'Not finished. Parts of it may be running and costing money: run "live.ps1 down" to remove them.' }
$ip = terraform "-chdir=$PSScriptRoot" output -raw site_ip
Write-Host "Point the A record of githubcheck.atinder.dev at $ip. The address is new every time."
Write-Host 'The servers then need a few minutes to install everything. When you are done: live.ps1 down'
