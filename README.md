# Ice Cream POS System

Offline-first point-of-sale and inventory management system for an ice cream stall.

The current setup uses one active stall and three roles: System admin, Owner, and Cashier. Owners use the responsive web IMS, including an iPhone home-screen experience; Cashiers use the activated Android POS.

## Applications

- `apps/android-pos` — Kotlin and Jetpack Compose Android POS client, using Room locally and WorkManager for synchronization.
- `apps/web-ims` — React, Vite, and Tailwind CSS web inventory management system.
- `supabase` — Database migrations, Row-Level Security policies, and synchronization functions.
- `docs` — Project documentation and technical decisions.

## Prerequisites

- Android Studio with an Android SDK and JDK 17
- Node.js 22.12+ (the test command uses Node's TypeScript stripping)
- pnpm 9+

## Run the web application

```powershell
cd apps/web-ims
pnpm install
pnpm dev
```

Copy `.env.example` to `.env` and set Supabase values before connecting the dashboard to the backend.

## Run the Android application

Open `apps/android-pos` in Android Studio, allow Gradle to synchronize, then run the `app` configuration on an Android device or emulator.

The Gradle wrapper is included. From `apps/android-pos`, run `.\gradlew.bat :app:testDevDebugUnitTest :app:assembleDevDebug` to check the development build.

## Release an in-app update for the production POS

From repository-root PowerShell, run the [Android POS release command](docs/README.md#release-an-update-to-the-android-pos).

```powershell
.\apps\android-pos\scripts\release-pos.ps1 -Publish
```

Enter the existing production keystore password when prompted. After the script verifies the live feed, open **More → App updates** on the POS. The manual procedure below covers the same release steps.

The production POS reads `production/latest.json` from the `pos-updates` bucket in Supabase project `rldsdzdlbxedjyqkvcpq`. The manifest tells the POS which APK to download and how to verify its SHA-256 hash. The example below publishes **v0.1.7** with **version code 8**, following v0.1.6 with code 7. [Live production manifest](https://rldsdzdlbxedjyqkvcpq.supabase.co/storage/v1/object/public/pos-updates/production/latest.json)

### 1. Choose the next version

Check the live manifest before picking the release number. Choose a `versionCode` greater than the published code and the code on the phones you intend to update. In [apps/android-pos/app/build.gradle.kts](apps/android-pos/app/build.gradle.kts), update these two lines in `defaultConfig` as part of the release.

```kotlin
versionCode = 8
versionName = "0.1.7"
```

Use the POS production package `com.icecreampost.pos` and the existing production signing key. In `apps/android-pos/local.properties`, verify that the build points to the live channel.

```properties
pos.production.updateManifestUrl=https://rldsdzdlbxedjyqkvcpq.supabase.co/storage/v1/object/public/pos-updates/production/latest.json
```

### 2. Build and sign the release

Run the PowerShell blocks in order in the same window. Use the source revision you intend to release to production. Set `$releaseVersion` and `$releaseCode` to match Gradle.

```powershell
Set-Location 'C:\Desktop Apps and Files\Ice cream system'
$releaseVersion = '0.1.7'
$releaseCode = 8
$projectRef = 'rldsdzdlbxedjyqkvcpq'
$publicPath = "https://$projectRef.supabase.co/storage/v1/object/public/pos-updates/production"
$manifestUrl = "$publicPath/latest.json"
$fresh = @{ 'Cache-Control' = 'no-cache' }

$live = Invoke-RestMethod -Uri $manifestUrl -Headers $fresh
if ($live.applicationId -cne 'com.icecreampost.pos' -or $releaseCode -le $live.versionCode) {
    throw 'Check the production manifest and choose a higher versionCode.'
}

Push-Location 'apps/android-pos'
try {
    & .\gradlew.bat :app:assembleProductionRelease --dependency-verification=strict
    if ($LASTEXITCODE -ne 0) { throw 'Production build failed.' }
} finally {
    Pop-Location
}
```

Enter the keystore password when `apksigner` prompts. The last command should show package `com.icecreampost.pos`, version code `8`, and version name `0.1.7`. Compare the signer certificate’s SHA-256 digest with the previous signed production APK. [Android update requirements](https://developer.android.com/google/play/app-updates)

```powershell
$keystore = Join-Path $PWD 'apps/android-pos/.local/coolerz-production.p12'
$buildTools = Join-Path $env:LOCALAPPDATA 'Android/Sdk/build-tools/36.0.0'
$signer = Join-Path $buildTools 'apksigner.bat'
$unsignedApk = Join-Path $PWD 'apps/android-pos/app/build/outputs/apk/production/release/app-production-release-unsigned.apk'
$releaseDir = Join-Path $PWD "apps/android-pos/.local/releases/$releaseVersion"
$apkName = "coolerz-pos-$releaseVersion.apk"
$signedApk = Join-Path $releaseDir $apkName

if (Test-Path -LiteralPath $signedApk) { throw 'A signed APK already exists at this path.' }
New-Item -ItemType Directory -Path $releaseDir -Force | Out-Null
& $signer sign --ks $keystore --ks-type PKCS12 --ks-key-alias coolerz-production --out $signedApk $unsignedApk
if ($LASTEXITCODE -ne 0) { throw 'APK signing failed.' }
& $signer verify --verbose --print-certs $signedApk
if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed.' }
& (Join-Path $buildTools 'aapt.exe') dump badging $signedApk | Select-String '^package:'
```

### 3. Upload the signed APK and verify its download

Use the repository’s Supabase CLI. If it needs authentication, run `pnpm exec supabase login` with an account that can write to the production project. The upload commands explicitly select the production project.

```powershell
$cli = Join-Path $PWD 'node_modules/.bin/supabase.cmd'
$target = @('--linked', '--project-ref', $projectRef, '--experimental')
$apkUrl = "$publicPath/$apkName"
$apkHash = (Get-FileHash -LiteralPath $signedApk -Algorithm SHA256).Hash.ToLowerInvariant()

$apkUploadPath = (Resolve-Path -LiteralPath $signedApk -Relative).Replace('\', '/')
& $cli storage cp $apkUploadPath "ss:///pos-updates/production/$apkName" @target `
    --content-type 'application/vnd.android.package-archive' --cache-control 'max-age=31536000'
if ($LASTEXITCODE -ne 0) { throw 'APK upload failed.' }
```

Verify the public download before advertising it to the POS. If a retry reports that this APK filename already exists, run the check below. Continue only when the downloaded file matches your signed release.

```powershell
$downloadedApk = [IO.Path]::GetTempFileName()
try {
    Invoke-WebRequest -Uri $apkUrl -UseBasicParsing -OutFile $downloadedApk
    if ((Get-FileHash -LiteralPath $downloadedApk -Algorithm SHA256).Hash -ine $apkHash) {
        throw 'The uploaded APK does not match the signed file.'
    }
    Write-Output 'Public APK verified.'
} finally {
    Remove-Item -LiteralPath $downloadedApk
}
```

### 4. Publish the manifest

Generate `latest.json` using the hash of the **signed APK**. With the repository’s Supabase CLI, adding `--recursive` to this single-file copy enables replacement at the existing URL. `max-age=0` lets clients revalidate the manifest on each check. [Supabase CLI replacement behavior](https://github.com/supabase/cli/blob/v2.118.0/apps/cli/src/commands/storage/cp/cp.handler.ts)

```powershell
$manifest = Join-Path $releaseDir 'latest.json'
[ordered]@{
    applicationId = 'com.icecreampost.pos'
    versionCode   = $releaseCode
    versionName   = $releaseVersion
    apkUrl        = $apkUrl
    sha256        = $apkHash
} | ConvertTo-Json | Set-Content -LiteralPath $manifest -Encoding ascii

$manifestUploadPath = (Resolve-Path -LiteralPath $manifest -Relative).Replace('\', '/')
& $cli storage cp --recursive $manifestUploadPath 'ss:///pos-updates/production/latest.json' @target `
    --content-type 'application/json' --cache-control 'max-age=0'
if ($LASTEXITCODE -ne 0) { throw 'Manifest upload failed.' }
```

Read the published manifest from the same URL the phone uses. If the response still shows the prior release immediately after upload, repeat this check before testing on the phone.

```powershell
$published = Invoke-RestMethod -Uri $manifestUrl -Headers $fresh
if ($published.applicationId -cne 'com.icecreampost.pos' -or
    $published.versionCode -ne $releaseCode -or
    $published.versionName -cne $releaseVersion -or
    $published.apkUrl -cne $apkUrl -or $published.sha256 -ine $apkHash) {
    throw 'The public manifest does not match this release.'
}
$published
```

### 5. Update the handset

1. Between shifts, sync the production POS and confirm the pending queue is clear.
2. Open **More → App updates** and tap **Check for updates**. A phone on v0.1.6 should show **Version 0.1.7 available**.
3. Tap **Download and install**, then confirm **Update** in Android. If the screen shows **Allow installation**, enable installation for the POS when Android prompts, then return to **App updates**.
4. Reopen **More → App updates** and check for updates again. Confirm **Installed version 0.1.7** and **This POS is up to date**. Check that your stall and sync status are available.

For later releases, repeat these steps with the next version name and version code. Each APK gets its own versioned filename, and the POS reads each release from the same `production/latest.json` URL.

## Planning

The implementation checklist and confirmed business rules are in [IMPLEMENTATION_PLAN.md](IMPLEMENTATION_PLAN.md).

The latest code review, verified fixes, and remaining release blockers are in [docs/PROJECT_REVIEW.md](docs/PROJECT_REVIEW.md). The implementation checklist includes work that still needs acceptance testing.

The implemented access matrix, multi-stall Owner model, iPhone setup, and opening/closing workflow are in [docs/RBAC.md](docs/RBAC.md).
