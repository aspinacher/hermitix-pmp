Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$RepoRoot = Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'dev-env.ps1') | Out-Null
& (Join-Path $RepoRoot 'hermitix-orbit/mvnw.cmd') `
  -f (Join-Path $RepoRoot 'hermitix-orbit/pom.xml') `
  "-Dmaven.repo.local=$($env:HERMITIX_MAVEN_REPO)" `
  --no-transfer-progress @args
exit $LASTEXITCODE
