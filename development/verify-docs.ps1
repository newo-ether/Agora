[CmdletBinding()]
param([string]$PeerRoot)
$ErrorActionPreference = 'Stop'
$root = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$index = Join-Path $PSScriptRoot 'README.md'
$shared = @('operations.md','feature-template.md','agent-loop-parity.md','cross-client-parity.md')
$required = $shared + @('extension-guide.md','interfaces.md','ui-components.md','../ARCHITECTURE.md')
$issues = [Collections.Generic.List[string]]::new()
$anchors = @{}
$links = 0

function Read-NormalizedText([string]$Path) {
    [IO.File]::ReadAllText($Path).Replace("`r`n","`n").TrimEnd()
}

function Get-DocAnchors([string]$Path) {
    if (!$anchors.ContainsKey($Path)) {
        $ids = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
        $s = Read-NormalizedText $Path
        foreach ($h in [regex]::Matches($s,'(?m)^#{1,6}[ \t]+(.+)$')) {
            $id = ($h.Groups[1].Value.Trim().ToLowerInvariant() -replace '[^\p{L}\p{M}\p{N} _-]','').Replace(' ','-')
            $unique = $id
            for ($i=1; !$ids.Add($unique); $i++) { $unique = "$id-$i" }
        }
        foreach ($h in [regex]::Matches($s,'<a\s+(?:id|name)="([^"]+)"')) {
            [void]$ids.Add($h.Groups[1].Value)
        }
        $anchors[$Path] = $ids
    }
    return ,$anchors[$Path]
}

$homeText = Read-NormalizedText $index
foreach ($item in $required) {
    if (!$homeText.Contains("]($item)")) { $issues.Add("Missing workflow link to $item") }
    if (!(Test-Path -LiteralPath (Join-Path $PSScriptRoot $item) -PathType Leaf)) { $issues.Add("Missing $item") }
}
$docs = @(Get-ChildItem -LiteralPath $PSScriptRoot -File -Filter '*.md') +
    @(Get-Item -LiteralPath (Join-Path $root 'ARCHITECTURE.md')) +
    @(Get-Item -LiteralPath (Join-Path $root 'CONTRIBUTING.md')) +
    @(Get-Item -LiteralPath (Join-Path $root '.github/pull_request_template.md'))
foreach ($file in $docs) {
    $body = (Read-NormalizedText $file.FullName) -replace '(?ms)^\x60{3}[^\n]*\n.*?^\x60{3}[ \t]*$', ''
    $body = $body -replace '\x60[^\x60\n]+\x60', 'code'
    foreach ($m in [regex]::Matches($body,'\[[^\]\n]*\]\(([^()\s]+)\)')) {
        $url = $m.Groups[1].Value
        if ($url -match '^(?:https?://|mailto:)') { continue }
        $parts = $url.Split('#',2)
        $target = $file.FullName
        if ($parts[0]) {
            $path = [Uri]::UnescapeDataString($parts[0])
            $target = [IO.Path]::GetFullPath($path, $file.DirectoryName)
        }
        $relative = [IO.Path]::GetRelativePath($root,$target)
        $links++
        if ($relative -match '^\.\.([\\/]|$)' -or [IO.Path]::IsPathRooted($relative) -or
            !(Test-Path -LiteralPath $target)) {
            $issues.Add("$($file.Name) -> $url")
        } elseif ($parts.Count -gt 1 -and $target.EndsWith('.md') -and $parts[1] -and
            !(Get-DocAnchors $target).Contains([Uri]::UnescapeDataString($parts[1]))) {
            $issues.Add("$($file.Name) -> missing heading $url")
        }
    }
}
if ($PeerRoot) {
    $peer = (Resolve-Path -LiteralPath $PeerRoot).Path
    if ([IO.Path]::GetFullPath($peer).TrimEnd('\','/') -eq $root.TrimEnd('\','/')) {
        throw 'Pass the other client as PeerRoot.'
    }
    foreach ($name in $shared + 'verify-docs.ps1' + '../CONTRIBUTING.md' + '../.github/pull_request_template.md') {
        $there = Join-Path $peer "development/$name"
        if (!(Test-Path -LiteralPath $there -PathType Leaf) -or
            (Read-NormalizedText $there) -cne (Read-NormalizedText (Join-Path $PSScriptRoot $name))) {
            $issues.Add("Peer contract differs or is absent: $name")
        }
    }
}
if ($issues.Count) { throw ($issues -join [Environment]::NewLine) }
Write-Output "Checked $($docs.Count) documents and $links local links. Peer checked: $([bool]$PeerRoot)"
