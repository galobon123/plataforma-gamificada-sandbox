param(
    [Parameter(Mandatory = $true)]
    [ValidatePattern('^[^\s@]+@sha256:[0-9a-f]{64}$')]
    [string]$Image,
    [ValidatePattern('^[^\s@]+@sha256:[0-9a-f]{64}$')]
    [string]$DesktopImage
)
# Emit an inactive admin-API request. No credentials, remote writes or invented digests.
$profile = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'profile.template.json') -Raw | ConvertFrom-Json
$profile | Add-Member -NotePropertyName image -NotePropertyValue $Image
if ($DesktopImage) { $profile | Add-Member -NotePropertyName desktop_toolchain_image -NotePropertyValue $DesktopImage }
$profile | ConvertTo-Json -Depth 12
