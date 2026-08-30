param(
    [string]$RepositoryRoot = (Join-Path $PSScriptRoot "..\..")
)

$ErrorActionPreference = "Stop"
$root = [System.IO.Path]::GetFullPath($RepositoryRoot)
$failures = [System.Collections.Generic.List[string]]::new()

& git -C $root rev-parse --git-dir *> $null
if ($LASTEXITCODE -ne 0) {
    throw "RepositoryRoot nao aponta para um repositorio Git: $root"
}

$blockedLiterals = @(
    @{ Label = "fonte regional privada"; Value = ("de" + "tro") },
    @{ Label = "dominio de backend privado"; Value = ("workers" + ".dev") },
    @{ Label = "host de provedor privado"; Value = ("ex" + "all") },
    @{ Label = "cabecalho de identificacao privado"; Value = ("X-RioBus" + "-Client") },
    @{ Label = "variavel de backend privado"; Value = ("RIOBUS_" + "WORKER_URL") }
)
$blockedRegexes = @(
    @{ Label = "chave Google em texto claro"; Value = ("AI" + "za[0-9A-Za-z_-]{35}") }
)

$commits = @(& git -C $root rev-list --all)
if ($LASTEXITCODE -ne 0 -or $commits.Count -eq 0) {
    throw "Nao foi possivel enumerar o historico Git"
}

foreach ($commit in $commits) {
    $paths = @(& git -C $root ls-tree -r --name-only $commit)
    if ($LASTEXITCODE -ne 0) {
        throw "Nao foi possivel ler a arvore $commit"
    }

    foreach ($blocked in $blockedLiterals) {
        if ($paths | Where-Object { $_.IndexOf($blocked.Value, [System.StringComparison]::OrdinalIgnoreCase) -ge 0 }) {
            $failures.Add("$($blocked.Label) aparece em caminho versionado no commit $commit")
        }

        & git -C $root grep -I -l -F -i -e $blocked.Value $commit -- . *> $null
        if ($LASTEXITCODE -eq 0) {
            $failures.Add("$($blocked.Label) aparece no conteudo do commit $commit")
        } elseif ($LASTEXITCODE -ne 1) {
            throw "git grep falhou ao procurar $($blocked.Label) no commit $commit"
        }
    }

    foreach ($blocked in $blockedRegexes) {
        & git -C $root grep -I -l -E -e $blocked.Value $commit -- . *> $null
        if ($LASTEXITCODE -eq 0) {
            $failures.Add("$($blocked.Label) aparece no conteudo do commit $commit")
        } elseif ($LASTEXITCODE -ne 1) {
            throw "git grep falhou ao procurar $($blocked.Label) no commit $commit"
        }
    }
}

if ($failures.Count -gt 0) {
    $failures | Sort-Object -Unique | ForEach-Object { Write-Error $_ }
    exit 1
}

Write-Host "Public boundary check passed ($($commits.Count) commit(s) scanned)"
exit 0
