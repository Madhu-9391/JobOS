param([Parameter(ValueFromRemainingArguments = $true)][string[]] $CliArgs)
$ErrorActionPreference = 'Stop'
Set-Location (Join-Path $PSScriptRoot '..')
python scripts/validate_all.py @CliArgs
exit $LASTEXITCODE
