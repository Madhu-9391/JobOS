param(
    [switch]$SkipBuild
)

$ErrorActionPreference = "Stop"
$ProjectRoot = Split-Path -Parent $PSScriptRoot
$EnvFile = Join-Path $ProjectRoot ".env"
$ExampleFile = Join-Path $ProjectRoot ".env.example"

function New-RandomBase64([int]$ByteCount) {
    $bytes = New-Object byte[] $ByteCount
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    return [Convert]::ToBase64String($bytes)
}

if (-not (Test-Path $EnvFile)) {
    Copy-Item $ExampleFile $EnvFile
    Write-Host "Created .env from .env.example"
}

$lines = [System.Collections.Generic.List[string]]::new()
Get-Content $EnvFile | ForEach-Object { [void]$lines.Add($_) }

$secrets = @(
    @{ Name = "JWT_SECRET"; Placeholder = "change_this_to_a_long_random_string_in_prod"; Bytes = 48 },
    @{ Name = "JOBOS_ENCRYPTION_KEY"; Placeholder = "am9ib3MtZGV2LWVuY3J5cHRpb24ta2V5LTAwMDAwMDA="; Bytes = 32 },
    @{ Name = "POSTGRES_PASSWORD"; Placeholder = "jobos_local_dev_pw"; Bytes = 48 },
    @{ Name = "RABBITMQ_PASSWORD"; Placeholder = "jobos_local_dev_pw"; Bytes = 48 },
    @{ Name = "MINIO_ROOT_PASSWORD"; Placeholder = "jobos_local_dev_pw"; Bytes = 48 },
    @{ Name = "GRAFANA_ADMIN_PASSWORD"; Placeholder = "admin"; Bytes = 24 },
    @{ Name = "AUTOMATION_API_TOKEN"; Placeholder = "jobos-local-automation-token-change-before-production"; Bytes = 48 },
    @{ Name = "MODEL_PROXY_TOKEN"; Placeholder = "jobos-local-model-proxy-token-change-before-production"; Bytes = 48 }
)

foreach ($item in $secrets) {
    $pattern = "^{0}=(.*)$" -f [regex]::Escape($item.Name)
    $index = -1
    $current = $null
    for ($i = 0; $i -lt $lines.Count; $i++) {
        if ($lines[$i] -match $pattern) {
            $index = $i
            $current = $Matches[1]
            break
        }
    }

    if ($index -lt 0 -or $current -eq $item.Placeholder -or $current -eq "change_this_to_a_base64_encoded_32_byte_key" -or $current -eq "replace_with_a_random_secret_of_at_least_32_characters" -or [string]::IsNullOrWhiteSpace($current)) {
        $replacement = "{0}={1}" -f $item.Name, (New-RandomBase64 $item.Bytes)
        if ($index -lt 0) { [void]$lines.Add($replacement) }
        else { $lines[$index] = $replacement }
        Write-Host "Generated $($item.Name)"
    }
}

if (-not ($lines | Where-Object { $_ -match '^OLLAMA_PORT=' })) {
    [void]$lines.Add("OLLAMA_PORT=11435")
}
if (-not ($lines | Where-Object { $_ -match '^JOBOS_FRONTEND_URL=' })) {
    [void]$lines.Add("JOBOS_FRONTEND_URL=http://localhost:5173")
}
if (-not ($lines | Where-Object { $_ -match '^JOBOS_FRONTEND_BASE_URL=' })) {
    [void]$lines.Add("JOBOS_FRONTEND_BASE_URL=http://localhost:5173")
}

# UTF-8 without a BOM keeps Compose's dotenv parser happy on Windows.
$utf8NoBom = [System.Text.UTF8Encoding]::new($false)
[System.IO.File]::WriteAllLines($EnvFile, $lines, $utf8NoBom)

Push-Location $ProjectRoot
try {
    docker compose version | Out-Host
    if ($LASTEXITCODE -ne 0) { throw "Docker Compose is unavailable. Install Docker Desktop and retry." }

    if ($SkipBuild) {
        docker compose up -d
    } else {
        docker compose up -d --build
    }
    if ($LASTEXITCODE -ne 0) { throw "docker compose up failed. Run 'docker compose logs --tail=200' for details." }

    Write-Host ""
    Write-Host "JobOS containers started. Frontend: http://localhost:5173  API: http://localhost:18080"
    Write-Host "Pull local models once with: docker compose exec ollama ollama pull llama3.1:8b"
    Write-Host "Keep .env and its encryption key backed up securely; do not share it."
}
finally {
    Pop-Location
}
