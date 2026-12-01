<#
.SYNOPSIS
    Builds the runner images of this repository and, only when asked and already logged in, pushes them to the registry.

.DESCRIPTION
    Images: dotnet10-mstest (C#), sql-h2 (SQL), java21-junit and java21-runner (Java, both with the H2 jar) and
    java21-spring (a Spring Boot web exercise, with its own dependency closure and the JUnit 6 launcher).
    It builds each one with its own recipe, optionally pushes it, prints the REAL digest of what was pushed
    (name@sha256:...) and writes, under -OutDir:
      - digests.json                          every image, its reference, its digest and its local image id
      - profile-dotnet10-mstest.inactive.json the inactive admin payload for the C# profile (needs its digest)
      - env.generated.txt                     the variables that take the digests, for the services that need them

    It does NOT: run docker login, store or print credentials, call the admin API, activate a profile or invent a
    digest. Without -Push nothing leaves the machine and the digests are reported as "not published".

.PARAMETER Registry
    Registry namespace, lowercase (GHCR requires it). Default: ghcr.io/2026-p4-be.

.PARAMETER Tag
    Tag of the pushed images. Default: sandbox-<short git sha>.

.PARAMETER Push
    Push after building. Requires a previous `docker login ghcr.io` (checked without reading any secret).

.PARAMETER Images
    Which images to build. Default: all four.

.PARAMETER DesktopDotnetImage
    Digest reference of the Desktop .NET toolchain image, already published (Desktop publishes it, not this script).
    Added to the C# profile payload as desktop_toolchain_image.

.PARAMETER OutDir
    Where the outputs go. Default: build/release-images.

.EXAMPLE
    docker login ghcr.io
    ./scripts/release-runner-images.ps1 -Push
#>
[CmdletBinding()]
param(
    [string]$Registry = 'ghcr.io/2026-p4-be',
    [string]$Tag,
    [switch]$Push,
    [ValidateSet('dotnet10-mstest', 'sql-h2', 'java21-junit', 'java21-runner', 'java21-spring', 'node22-vitest')]
    [string[]]$Images = @('dotnet10-mstest', 'sql-h2', 'java21-junit', 'java21-runner', 'java21-spring', 'node22-vitest'),
    [ValidatePattern('^[^\s@]+@sha256:[0-9a-f]{64}$')]
    [string]$DesktopDotnetImage,
    [string]$OutDir = 'build/release-images'
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $root

# Windows PowerShell 5.1 turns what a native command writes to stderr (docker prints its build progress there) into a
# terminating error under $ErrorActionPreference = 'Stop'; the exit code is what says whether docker failed.
function Invoke-Docker {
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    # Out-Host keeps the output of docker out of the pipeline: without it the function returns its lines as well as
    # the exit code, and every "did it fail" check reads an array instead of a number.
    try { & docker @args | Out-Host } finally { $ErrorActionPreference = $previous }
    return $LASTEXITCODE
}

function Require-Docker {
    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { throw 'docker is not on the PATH.' }
    docker version --format '{{.Server.Version}}' *> $null
    if ($LASTEXITCODE -ne 0) { throw 'The Docker daemon does not answer.' }
}

# Looks only for the presence of an entry for the registry host, never at its content.
function Require-Login([string]$HostName) {
    $config = Join-Path $HOME '.docker/config.json'
    if (-not (Test-Path -LiteralPath $config)) { throw "No Docker login found. Run: docker login $HostName" }
    $json = Get-Content -LiteralPath $config -Raw | ConvertFrom-Json
    $known = $false
    if ($json.auths -and $json.auths.PSObject.Properties.Name -contains $HostName) { $known = $true }
    if ($json.credHelpers -and $json.credHelpers.PSObject.Properties.Name -contains $HostName) { $known = $true }
    if ($json.credsStore) { $known = $true }
    if (-not $known) { throw "No Docker login for $HostName. Run: docker login $HostName" }
}

if (-not $Tag) { $Tag = 'sandbox-' + (git rev-parse --short HEAD).Trim() }
Require-Docker
$registryHost = ($Registry -split '/')[0]
if ($Push) { Require-Login $registryHost }

# name, dockerfile, build context, extra build arguments, platform
$recipes = @{
    'dotnet10-mstest' = @{ File = 'images/dotnet10-mstest/Dockerfile'; Context = 'images'; Args = @(); Platform = 'linux/amd64' }
    'sql-h2'          = @{ File = 'images/sql-h2/Dockerfile'; Context = '.'; Args = @(); Platform = $null }
    'java21-junit'    = @{ File = 'images/java21-junit/Dockerfile'; Context = 'images'; Args = @('IMAGE_VERSION=' + (Get-Content images/java21-junit/VERSION -Raw).Trim()); Platform = $null }
    'java21-runner'   = @{ File = 'images/java21-runner/Dockerfile'; Context = '.'; Args = @('IMAGE_VERSION=' + (Get-Content images/java21-runner/VERSION -Raw).Trim()); Platform = $null }
    'java21-spring'   = @{ File = 'images/java21-spring/Dockerfile'; Context = '.'; Args = @('IMAGE_VERSION=' + (Get-Content images/java21-spring/VERSION -Raw).Trim()); Platform = $null }
    'node22-vitest'   = @{ File = 'images/node22-vitest/Dockerfile'; Context = 'images'; Args = @('IMAGE_VERSION=' + (Get-Content images/node22-vitest/VERSION -Raw).Trim()); Platform = $null }
}

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
$results = @()
foreach ($name in $Images) {
    $recipe = $recipes[$name]
    $reference = "$Registry/sandbox-$name`:$Tag"
    $build = @('build', '--tag', $reference, '--file', $recipe.File)
    if ($recipe.Platform) { $build += @('--platform', $recipe.Platform) }
    foreach ($argument in $recipe.Args) { $build += @('--build-arg', $argument) }
    $build += $recipe.Context
    Write-Host "== build $name -> $reference"
    $buildExit = Invoke-Docker @build
    if ($buildExit -ne 0) { throw "docker build failed for $name" }
    $imageId = (docker image inspect --format '{{.Id}}' $reference).Trim()
    $digest = $null
    if ($Push) {
        Write-Host "== push $reference"
        $pushExit = Invoke-Docker push $reference
        if ($pushExit -ne 0) { throw "docker push failed for $name" }
        $digest = (docker image inspect --format '{{index .RepoDigests 0}}' $reference).Trim()
        if ($digest -notmatch '@sha256:[0-9a-f]{64}$') { throw "No registry digest for $reference after the push." }
    }
    $results += [pscustomobject]@{ name = $name; reference = $reference; digest = $digest; image_id = $imageId; published = [bool]$digest }
}

$results | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath (Join-Path $OutDir 'digests.json') -Encoding UTF8

$byName = @{}
foreach ($item in $results) { $byName[$item.name] = $item }

# Inactive admin payload for the C# profile: only with a real digest, never an invented one.
$dotnet = $byName['dotnet10-mstest']
if ($dotnet -and $dotnet.digest) {
    $profileArguments = @{ Image = $dotnet.digest }
    if ($DesktopDotnetImage) { $profileArguments.DesktopImage = $DesktopDotnetImage }
    & (Join-Path $root 'images/dotnet10-mstest/profile.ps1') @profileArguments |
        Set-Content -LiteralPath (Join-Path $OutDir 'profile-dotnet10-mstest.inactive.json') -Encoding UTF8
}

$lines = @('# Generated by release-runner-images. Digests are real only where one is shown; nothing here is a secret.')
foreach ($item in $results) {
    $shown = if ($item.digest) { $item.digest } else { '<not published: run with -Push>' }
    $lines += "# $($item.name): $shown"
}
if ($byName['sql-h2']) {
    $lines += "APP_SQL_IMAGE=$(if ($byName['sql-h2'].digest) { $byName['sql-h2'].digest } else { '<digest of sandbox-sql-h2>' })"
}
if ($byName['java21-runner']) {
    $lines += "# java21-runner: update the image of the existing java21-runner grading profile (PUT /admin/grading/profiles/java21-runner) with its digest"
}
if ($byName['node22-vitest']) {
    $lines += "# node22-vitest: update the image of the existing node22-vitest grading profile with its digest"
}
$lines | Set-Content -LiteralPath (Join-Path $OutDir 'env.generated.txt') -Encoding UTF8

$results | Format-Table name, published, digest -AutoSize
if (-not $Push) { Write-Warning 'Nothing was pushed: the digests above are not published. Re-run with -Push after docker login.' }
Write-Host "Outputs in $OutDir"
