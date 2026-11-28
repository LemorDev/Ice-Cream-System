[CmdletBinding()]
param(
    [switch]$Publish,
    [ValidatePattern('^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$')]
    [string]$Version,
    [ValidateRange(1, 2147483647)]
    [int]$VersionCode,
    [ValidatePattern('^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$')]
    [string]$ResumeVersion
)

$ErrorActionPreference = 'Stop'
$androidRoot = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$repoRoot = (Resolve-Path -LiteralPath (Join-Path $androidRoot '../..')).Path
$projectRef = 'rldsdzdlbxedjyqkvcpq'
$applicationId = 'com.icecreampost.pos'
$backendUrl = "https://$projectRef.supabase.co"
$publicPath = "$backendUrl/storage/v1/object/public/pos-updates/production"
$manifestUrl = "$publicPath/latest.json"
$freshHeaders = @{ 'Cache-Control' = 'no-cache' }
$releaseRoot = Join-Path $androidRoot '.local/releases'

function Get-LiveRelease {
    $release = Invoke-RestMethod -Uri $manifestUrl -Headers $freshHeaders -TimeoutSec 20 -MaximumRedirection 0
    $publishedCode = 0
    if ($release.applicationId -cne $applicationId -or
        -not [int]::TryParse([string]$release.versionCode, [ref]$publishedCode) -or $publishedCode -lt 1 -or
        $release.versionName -notmatch '^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$' -or
        $release.sha256 -notmatch '^[0-9a-f]{64}$' -or
        $release.apkUrl -cnotmatch ('^' + [regex]::Escape("$publicPath/") + '[A-Za-z0-9._-]+\.apk$')) {
        throw 'The production update manifest is invalid or points outside the production APK folder.'
    }
    return $release
}

function Test-SameRelease($Left, $Right) {
    return $Left.applicationId -ceq $Right.applicationId -and
        $Left.versionCode -eq $Right.versionCode -and $Left.versionName -ceq $Right.versionName -and
        $Left.apkUrl -ceq $Right.apkUrl -and $Left.sha256 -ieq $Right.sha256
}

function Assert-ApkIdentity([string]$Path, [int]$ExpectedCode, [string]$ExpectedVersion) {
    $output = & $aapt dump badging $Path
    if ($LASTEXITCODE -ne 0) { throw "Could not read APK metadata from $Path" }
    $expected = "package: name='$applicationId' versionCode='$ExpectedCode' versionName='$ExpectedVersion'"
    if (-not ($output | Where-Object { $_ -ceq $expected -or $_.StartsWith("$expected ", [StringComparison]::Ordinal) })) {
        throw "The APK does not match package $applicationId and version $ExpectedVersion ($ExpectedCode)."
    }
}

function Get-SignerDigest([string]$Path) {
    $output = & $signer verify --print-certs $Path
    if ($LASTEXITCODE -ne 0) { throw "Could not verify the APK signature at $Path" }
    $digests = @($output | ForEach-Object {
        if ($_ -match '^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]{64})\s*$') { $Matches[1] }
    })
    if ($digests.Count -ne 1) { throw 'Expected a single production APK signer.' }
    return $digests[0]
}

function Save-VerifiedDownload([string]$Url, [string]$Path, [string]$ExpectedHash) {
    Invoke-WebRequest -Uri $Url -Headers $freshHeaders -UseBasicParsing -TimeoutSec 180 -MaximumRedirection 0 -OutFile $Path
    if ((Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash -ine $ExpectedHash) {
        throw "The public APK download does not match its SHA-256 hash at $Url"
    }
}

$live = Get-LiveRelease
$liveVersion = [version]$live.versionName
if ($ResumeVersion) {
    if ($PSBoundParameters.ContainsKey('Version') -or $PSBoundParameters.ContainsKey('VersionCode')) {
        throw 'Use -ResumeVersion by itself to select the archived version and its original version code.'
    }
    $Version = $ResumeVersion
    $releaseDirectory = Join-Path $releaseRoot $Version
    $manifestFile = Join-Path $releaseDirectory 'latest.json'
    if (-not (Test-Path -LiteralPath $manifestFile -PathType Leaf)) { throw "No archived release manifest exists for POS $Version." }
    $release = Get-Content -LiteralPath $manifestFile -Raw | ConvertFrom-Json
    $archivedCode = 0
    if ($release.applicationId -cne $applicationId -or $release.versionName -cne $Version -or
        -not [int]::TryParse([string]$release.versionCode, [ref]$archivedCode) -or $archivedCode -lt 1 -or
        $release.sha256 -notmatch '^[0-9a-f]{64}$') {
        throw "The archived manifest is invalid for POS $Version."
    }
    $VersionCode = $archivedCode
    $hash = $release.sha256.ToLowerInvariant()
    $apkName = "coolerz-pos-$Version-$($hash.Substring(0, 12)).apk"
    $signedApk = Join-Path $releaseDirectory $apkName
    if ($release.apkUrl -cne "$publicPath/$apkName" -or -not (Test-Path -LiteralPath $signedApk -PathType Leaf) -or
        (Get-FileHash -LiteralPath $signedApk -Algorithm SHA256).Hash -ine $hash) {
        throw "The archived APK does not match the manifest for POS $Version."
    }
    if (Test-SameRelease $release $live) {
        Write-Host "POS $Version ($VersionCode) is already published. Open More > App updates on the POS."
        return
    }
    if ([version]$Version -le $liveVersion -or $VersionCode -le $live.versionCode) {
        throw 'The archived release must be newer than the version on the production feed.'
    }
} else {
    $source = Get-Content -LiteralPath (Join-Path $androidRoot 'app/build.gradle.kts') -Raw
    $codeMatch = [regex]::Match($source, '(?m)^\s*versionCode\s*=\s*([0-9]+)\s*$')
    $nameMatch = [regex]::Match($source, '(?m)^\s*versionName\s*=\s*"([0-9]+\.[0-9]+\.[0-9]+)"\s*$')
    if (-not $codeMatch.Success -or -not $nameMatch.Success) { throw 'Could not read the fallback Android version in app/build.gradle.kts.' }
    $sourceCode = [int]$codeMatch.Groups[1].Value
    $sourceVersion = [version]$nameMatch.Groups[1].Value
    if (-not $Version) {
        if ($sourceVersion -gt $liveVersion -and $sourceCode -gt $live.versionCode) {
            $Version = $sourceVersion.ToString()
        } else {
            $baseVersion = $sourceVersion
            if ($liveVersion -gt $baseVersion) { $baseVersion = $liveVersion }
            $Version = '{0}.{1}.{2}' -f $baseVersion.Major, $baseVersion.Minor, ($baseVersion.Build + 1)
        }
    }
    if (-not $PSBoundParameters.ContainsKey('VersionCode')) {
        $VersionCode = [Math]::Max($sourceCode, [long]$live.versionCode + 1)
    }
    if ([version]$Version -le $liveVersion -or $VersionCode -le $live.versionCode -or $VersionCode -lt $sourceCode) {
        throw 'Choose a version above the published POS and a version code at least as high as the reviewed source.'
    }
    $releaseDirectory = Join-Path $releaseRoot $Version
    $manifestFile = Join-Path $releaseDirectory 'latest.json'
}

Write-Host "Production POS $($live.versionName) ($($live.versionCode)) -> $Version ($VersionCode)"

if ($ResumeVersion) {
    Write-Host "Archived APK checksum verified for $signedApk"
} else {
    $propertiesPath = Join-Path $androidRoot 'local.properties'
    $settings = @{}
    if (Test-Path -LiteralPath $propertiesPath -PathType Leaf) {
        foreach ($line in Get-Content -LiteralPath $propertiesPath) {
            if ($line -cmatch '^[ \t]*(supabase\.production\.(?:url|anonKey)|pos\.production\.updateManifestUrl)[ \t]*=[ \t]*(.*)$') {
                $settings[$Matches[1]] = $Matches[2].Trim()
            }
        }
    }
    $invalidSettings = @(
        if ($settings['supabase.production.url'] -cnotin @($backendUrl, "$backendUrl/")) { 'supabase.production.url' }
        if ([string]::IsNullOrWhiteSpace($settings['supabase.production.anonKey'])) { 'supabase.production.anonKey' }
        if ($settings['pos.production.updateManifestUrl'] -cne $manifestUrl) { 'pos.production.updateManifestUrl' }
    )
    if ($invalidSettings.Count -gt 0) {
        $message = "Check $propertiesPath for these settings: $($invalidSettings -join ', ')."
        if ($Publish) { throw $message }
        Write-Warning $message
        return
    }
    Write-Host 'Local production settings verified.'
}
if (-not $Publish) { return }

$sdkRoots = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA/Android/Sdk")
$buildTools = $sdkRoots | Where-Object { $_ } | ForEach-Object { Join-Path $_ 'build-tools/36.0.0' } |
    Where-Object { (Test-Path -LiteralPath (Join-Path $_ 'apksigner.bat')) -and (Test-Path -LiteralPath (Join-Path $_ 'aapt.exe')) } |
    Select-Object -First 1
if (-not $buildTools) { throw 'Install Android Build Tools 36.0.0 and set ANDROID_HOME to the Android SDK directory.' }
$signer = Join-Path $buildTools 'apksigner.bat'
$aapt = Join-Path $buildTools 'aapt.exe'
$cli = Join-Path $repoRoot 'node_modules/.bin/supabase.cmd'
if (-not (Test-Path -LiteralPath $cli -PathType Leaf)) { throw 'Install the repository dependencies with pnpm install before publishing.' }
if (-not $ResumeVersion) {
    $keystore = Join-Path $androidRoot '.local/coolerz-production.p12'
    if (-not (Test-Path -LiteralPath $keystore -PathType Leaf)) { throw 'Restore the existing production keystore before publishing.' }
    $revision = & git -C $repoRoot rev-parse HEAD
    if ($LASTEXITCODE -ne 0) { throw 'Could not identify the revision being released.' }
    $changes = & git -C $repoRoot status --porcelain -- apps/android-pos
    if ($LASTEXITCODE -ne 0) { throw 'Could not identify Android working tree changes.' }
    Write-Host "Build source HEAD $revision"
}
New-Item -ItemType Directory -Force -Path $releaseRoot | Out-Null
$releaseLock = [IO.File]::Open((Join-Path $releaseRoot 'publish.lock'), 'OpenOrCreate', 'ReadWrite', 'None')
$download = $null
$signingDirectory = $null
$pendingApk = $null
$readyToUpload = $false
try {
    if (-not (Test-SameRelease $live (Get-LiveRelease))) { throw 'Production changed since version selection. Run the command again.' }
    $download = [IO.Path]::GetTempFileName()
    Save-VerifiedDownload $live.apkUrl $download $live.sha256
    Assert-ApkIdentity $download $live.versionCode $live.versionName
    $currentSigner = Get-SignerDigest $download

    if ($ResumeVersion) {
        $currentArchive = Get-Content -LiteralPath $manifestFile -Raw | ConvertFrom-Json
        if (-not (Test-SameRelease $release $currentArchive) -or
            (Get-FileHash -LiteralPath $signedApk -Algorithm SHA256).Hash -ine $hash) {
            throw 'The archived release changed during verification. Run the command again.'
        }
        $candidateApk = $signedApk
    } else {
        Write-Host 'Running DEV unit tests and lint, then building DEV and production APKs.'
        Push-Location $androidRoot
        try {
            & .\gradlew.bat :app:testDevDebugUnitTest :app:lintDevDebug :app:assembleDevDebug :app:assembleProductionRelease `
                --dependency-verification=strict "-PposReleaseVersionCode=$VersionCode" "-PposReleaseVersionName=$Version"
            if ($LASTEXITCODE -ne 0) { throw 'Android checks or the production build failed.' }
        } finally {
            Pop-Location
        }
        $buildRoot = Join-Path $androidRoot 'app/build'
        if ($androidRoot -match 'OneDrive') { $buildRoot = Join-Path ([IO.Path]::GetTempPath()) 'coolerz-pos-build' }
        $unsignedApk = Join-Path $buildRoot 'outputs/apk/production/release/app-production-release-unsigned.apk'
        Assert-ApkIdentity $unsignedApk $VersionCode $Version

        New-Item -ItemType Directory -Force -Path $releaseDirectory | Out-Null
        $signingDirectory = Join-Path $releaseDirectory ([guid]::NewGuid().ToString('N'))
        New-Item -ItemType Directory -Path $signingDirectory | Out-Null
        $pendingApk = Join-Path $signingDirectory 'pending.apk'
        Write-Host 'Enter the production keystore password in the Android signing prompt.'
        & $signer sign --ks $keystore --ks-type PKCS12 --ks-key-alias coolerz-production --out $pendingApk $unsignedApk
        if ($LASTEXITCODE -ne 0) { throw 'APK signing failed.' }
        $candidateApk = $pendingApk
    }
    Assert-ApkIdentity $candidateApk $VersionCode $Version
    if ((Get-SignerDigest $candidateApk) -ine $currentSigner) { throw 'The signer differs from the currently published production APK.' }

    if (-not $ResumeVersion) {
        $hash = (Get-FileHash -LiteralPath $pendingApk -Algorithm SHA256).Hash.ToLowerInvariant()
        $apkName = "coolerz-pos-$Version-$($hash.Substring(0, 12)).apk"
        $signedApk = Join-Path $releaseDirectory $apkName
        if (Test-Path -LiteralPath $signedApk) {
            if ((Get-FileHash -LiteralPath $signedApk -Algorithm SHA256).Hash -ine $hash) { throw 'A local APK with this name has a different hash.' }
        } else {
            Move-Item -LiteralPath $pendingApk -Destination $signedApk
        }
        $release = [ordered]@{
            applicationId = $applicationId
            versionCode = $VersionCode
            versionName = $Version
            apkUrl = "$publicPath/$apkName"
            sha256 = $hash
        }
        $release | ConvertTo-Json | Set-Content -LiteralPath $manifestFile -Encoding ascii
        [ordered]@{ commit = $revision; androidWorkingTreeChanges = @($changes); sha256 = $hash } |
            ConvertTo-Json | Set-Content -LiteralPath "$signedApk.json" -Encoding utf8
    }
    $readyToUpload = $true

    if (-not (Test-SameRelease $live (Get-LiveRelease))) { throw 'Production changed while preparing the release. Run the command again.' }
    $target = @('--linked', '--project-ref', $projectRef, '--experimental')
    Push-Location $repoRoot
    try {
        # The CLI parses both paths as URIs. Relative paths avoid a Windows drive letter being parsed as a scheme.
        $apkUploadPath = (Resolve-Path -LiteralPath $signedApk -Relative).Replace('\', '/')
        $manifestUploadPath = (Resolve-Path -LiteralPath $manifestFile -Relative).Replace('\', '/')
        & $cli storage cp $apkUploadPath "ss:///pos-updates/production/$apkName" @target `
            --content-type 'application/vnd.android.package-archive' --cache-control 'max-age=31536000'
        $apkUploadExit = $LASTEXITCODE
        if ($apkUploadExit -ne 0) { Write-Warning 'APK upload reported an error. Checking whether the exact file is already available.' }
        try {
            Save-VerifiedDownload $release.apkUrl $download $hash
        } catch {
            if ($apkUploadExit -ne 0) {
                throw "Supabase CLI APK upload failed (exit code $apkUploadExit), and the matching APK could not be verified. $($_.Exception.Message)"
            }
            throw
        }
        if (-not (Test-SameRelease $live (Get-LiveRelease))) { throw 'Production changed before the manifest update. Run the command again.' }
        # Recursive mode replaces the existing manifest in the pinned Supabase CLI.
        & $cli storage cp --recursive $manifestUploadPath 'ss:///pos-updates/production/latest.json' @target `
            --content-type 'application/json' --cache-control 'max-age=0'
        if ($LASTEXITCODE -ne 0) { Write-Warning 'Manifest upload reported an error. Checking the public update feed.' }
    } finally {
        Pop-Location
    }

    for ($attempt = 1; $attempt -le 6; $attempt++) {
        try { $published = Get-LiveRelease } catch { $published = $null }
        if ($published -and (Test-SameRelease $release $published)) {
            Write-Host "Published POS $Version ($VersionCode). Open More > App updates on the POS."
            Write-Host "Verified APK $signedApk"
            return
        }
        if ($attempt -lt 6) { Start-Sleep -Seconds 2 }
    }
    throw 'Could not confirm the public update manifest.'
} catch {
    if ($readyToUpload) {
        Write-Warning "The signed APK is archived. Run .\apps\android-pos\scripts\release-pos.ps1 -Publish -ResumeVersion $Version from the repository root to retry."
    }
    throw
} finally {
    $releaseLock.Dispose()
    if ($download -and (Test-Path -LiteralPath $download)) { Remove-Item -LiteralPath $download -Force }
    if ($pendingApk) {
        foreach ($file in @($pendingApk, "$pendingApk.idsig")) {
            if (Test-Path -LiteralPath $file -PathType Leaf) { Remove-Item -LiteralPath $file -Force }
        }
    }
    if ($signingDirectory -and (Test-Path -LiteralPath $signingDirectory -PathType Container) -and
        -not (Get-ChildItem -LiteralPath $signingDirectory -Force | Select-Object -First 1)) {
        Remove-Item -LiteralPath $signingDirectory
    }
}
