$ErrorActionPreference = "Stop"
$scanner = Join-Path $PSScriptRoot "check-public-boundary.ps1"
$tempBase = [System.IO.Path]::GetFullPath([System.IO.Path]::GetTempPath())
$tempRoot = Join-Path $tempBase ("riobus-public-boundary-" + [guid]::NewGuid().ToString("N"))
$null = [System.IO.Directory]::CreateDirectory($tempRoot)
$utf8 = [System.Text.UTF8Encoding]::new($false)
$failures = [System.Collections.Generic.List[string]]::new()

function Test-Scenario([string]$Name, [string[]]$Commits, [bool]$ExpectedPass) {
    $repo = Join-Path $tempRoot $Name
    $null = [System.IO.Directory]::CreateDirectory($repo)
    & git -C $repo init --quiet
    & git -C $repo config user.name "Boundary Test"
    & git -C $repo config user.email "boundary@example.invalid"

    for ($index = 0; $index -lt $Commits.Count; $index++) {
        [System.IO.File]::WriteAllText((Join-Path $repo "README.md"), $Commits[$index], $utf8)
        & git -C $repo add README.md
        & git -C $repo commit --quiet -m "fixture-$index"
    }

    & pwsh -NoLogo -NoProfile -File $scanner -RepositoryRoot $repo *> $null
    $passed = $LASTEXITCODE -eq 0
    if ($passed -ne $ExpectedPass) {
        $expectation = if ($ExpectedPass) { "passar" } else { "falhar" }
        $failures.Add("$Name deveria $expectation")
    }
}

try {
    Test-Scenario "limpo" @("SPPO, BRT e GTFS publicos") $true
    Test-Scenario "fonte-citada" @("DETRO aparece como fonte indisponivel") $true
    Test-Scenario "credencial-privada" @(("guid" + "Identificacao=x")) $false
    Test-Scenario "email-pessoal" @(("alguem@" + "gmail.com")) $false
    Test-Scenario "dominio-backend" @(("workers" + ".dev")) $false
    Test-Scenario "chave-google" @(("AI" + "za" + ("A" * 35))) $false
    Test-Scenario "apagado-depois" @(("ex" + "all"), "conteudo removido") $false
} finally {
    $resolved = [System.IO.Path]::GetFullPath($tempRoot)
    if (-not $resolved.StartsWith($tempBase, [System.StringComparison]::OrdinalIgnoreCase)) {
        throw "Recusa remover caminho fora da pasta temporaria: $resolved"
    }
    Remove-Item -LiteralPath $resolved -Recurse -Force
}

if ($failures.Count -gt 0) {
    $failures | ForEach-Object { Write-Error $_ }
    exit 1
}

Write-Host "Public boundary fixtures passed"
exit 0
