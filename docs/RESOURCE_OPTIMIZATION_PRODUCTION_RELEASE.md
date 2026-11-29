# Publish the resource optimizations to production

This runbook covers the web IMS changes from the resource optimization pass. It does not include a Supabase migration, Edge Function deployment, or Android APK release.

## What this release changes

- The open dashboard polls every 15 seconds instead of every 3 seconds. Focus, foreground return, and manual refresh still fetch immediately.
- Cloudflare Pages applies a one-year browser cache to Vite's content-hashed `/assets/*` files and a one-day cache to the fixed-name favicon and branding assets.
- The favicon is 64×64 and the shared browser/PWA brand icon is 192×192. The PWA manifest reports the icon's actual size.

The expected Supabase project for production is `rldsdzdlbxedjyqkvcpq`. This patch calls the existing RPCs and does not change database schema or behavior.

## 1. Confirm and preserve the local changes

The optimization edits are currently uncommitted on local `main`. The checked `main` and `origin/main` revisions matched at `a53deac`. The fetched `origin/main` and `origin/develop` branches have diverged, so use a narrow hotfix PR to `main` for this patch. Do not promote all of `develop` as part of this release; that would include a separate development commit. After the production merge, forward-port the main changes to `develop` using the repository's normal review process. This hotfix path is specific to the current checkout; routine feature work should keep following feature branch → `develop` → `main`.

From repository-root PowerShell:

```powershell
git status --short --branch
git fetch origin
git log -1 --oneline main
git log -1 --oneline origin/main
```

Confirm the optimization edits are present and that `main` still has the intended production base. If `origin/main` moved since this runbook was written, stop and rebase or reapply the reviewed patch onto the current production base before continuing.

Create a release branch while preserving the current working-tree edits:

```powershell
git switch -c codex/resource-optimization
```

If that branch already exists, switch to it and verify its base and contents before proceeding.

Re-run the local web checks if any of the reviewed files change:

```powershell
pnpm --filter ice-cream-ims test
pnpm --filter ice-cream-ims lint
pnpm --filter ice-cream-ims build
```

The last command builds in development mode using the local development settings. The required PR workflow separately checks the production build with isolated placeholder endpoints.

## 2. Stage only the release files

The checkout may contain unrelated untracked files. Do not use `git add -A`. Stage only these paths:

```powershell
git add -- `
  apps/web-ims/public/_headers `
  apps/web-ims/public/branding/coolerz-icecream-logo.png `
  apps/web-ims/public/favicon.png `
  apps/web-ims/public/manifest.webmanifest `
  apps/web-ims/src/lib/live-sync.ts `
  apps/web-ims/src/lib/live-sync.test.ts `
  docs/RBAC.md `
  docs/RESOURCE_OPTIMIZATION_PRODUCTION_RELEASE.md

git diff --cached --check
git diff --cached --name-only
git diff --cached
```

Make sure the staged list contains only the eight paths above, then commit and push the branch:

```powershell
git commit -m "Reduce web and Supabase resource use"
git push -u origin codex/resource-optimization
```

## 3. Open and merge the production hotfix PR

In GitHub, open a pull request with:

- **Base:** `main`
- **Compare:** `codex/resource-optimization`
- **Title:** `Reduce web and Supabase resource use`

Review the complete diff. Wait for the required **Web checks**, **Database checks**, and **Android checks** to pass on the latest commit. The database workflow uses disposable local Supabase; do not run SQL fixtures against production. Merge using the repository's configured merge method, then record the resulting `main` merge commit SHA.

This change requires no `supabase db push`, migration history update, function deployment, production data edit, or POS update.

## 4. Verify the production Pages settings

In Cloudflare, open **Workers & Pages** and select the existing production Pages project. The repository release plan names it `coolerz-ims`; the repository README lists `https://icecream-system.pages.dev/` as the production site. Verify the actual project and production hostname in the Cloudflare account before publishing.

For a Git-integrated Pages project, verify these settings before deploying:

| Setting | Expected value |
| --- | --- |
| Repository | `LemorDev/Ice-Cream-System` |
| Production branch | `main` |
| Root directory | Repository root |
| Build command | `pnpm install --frozen-lockfile && pnpm --dir apps/web-ims build:production` |
| Build output directory | `apps/web-ims/dist` |
| Node / pnpm | `24.19.0` / `11.21.0` |
| `VITE_APP_ENV` | `production` |
| `VITE_SUPABASE_URL` | `https://rldsdzdlbxedjyqkvcpq.supabase.co` |
| `VITE_SUPABASE_ANON_KEY` | The production **public client** key |

`VITE_SUPABASE_PRODUCTION_URL` is only needed by development builds. Never put a Supabase service-role key, database password, or Cloudflare API token in client build variables or Git.

## 5. Publish the accepted `main` commit

Check **Deployments** in the Pages project after the PR merge. If Pages automatically built the accepted `main` commit, confirm the deployment succeeded and its commit SHA matches the merge commit.

If production deployment is manual, use the existing project deployment method. Do not create another Pages project or change between Git integration and Direct Upload. Cloudflare supports manual Wrangler deployments for Pages projects; confirm the existing project's production branch is `main` first.

For a local production build and Wrangler upload, create the ignored file `apps/web-ims/.env.production.local` with the production values from the Pages project:

```dotenv
VITE_APP_ENV=production
VITE_SUPABASE_URL=https://rldsdzdlbxedjyqkvcpq.supabase.co
VITE_SUPABASE_ANON_KEY=<production public client key>
```

Do not commit this file. Fetch and check out the accepted `main` merge commit, then build and upload those files:

```powershell
git fetch origin
git switch main
git pull --ff-only origin main
$commit = (git rev-parse origin/main).Trim()

pnpm install --frozen-lockfile
pnpm --dir apps/web-ims build:production

pnpm dlx wrangler pages deploy apps/web-ims/dist `
  --project-name=coolerz-ims `
  --branch=main `
  --commit-hash=$commit
```

Wrangler may require Cloudflare login or an existing Pages-scoped API token. Keep credentials in the approved local credential store or process environment; never paste them into the repository or this runbook. The command assumes the project name and production branch were verified in the dashboard.

## 6. Verify the deployed site without writing production data

Use the production hostname shown by the Pages project. Confirm all of the following:

1. Pages reports a successful production deployment for the accepted `main` merge commit.
2. The site loads over HTTPS and displays **PRODUCTION DATABASE**.
3. The browser's Supabase requests go to `https://rldsdzdlbxedjyqkvcpq.supabase.co` and not the development project.
4. Existing System Administrator and Owner sign-in and their role boundaries work. Do not edit stock, products, staff, pricing, or operating-day records as a smoke test.
5. The Owner dashboard's displayed update time advances on its 15-second interval and updates promptly after returning to the foreground. Manual refresh still works.
6. The logo and favicon render correctly. Inspect response headers for a hashed `/assets/*` file and `/favicon.png`; expect one-year immutable caching on hashed assets and one-day caching on the fixed-name images.

For a simple header check, substitute the verified hostname and a hashed JavaScript filename from `apps/web-ims/dist/assets`:

```powershell
$productionUrl = 'https://<verified-production-host>'
$assetName = (Get-ChildItem apps/web-ims/dist/assets/*.js | Select-Object -First 1).Name
(Invoke-WebRequest -Method Head -Uri "$productionUrl/assets/$assetName").Headers['Cache-Control']
(Invoke-WebRequest -Method Head -Uri "$productionUrl/favicon.png").Headers['Cache-Control']
(Invoke-WebRequest -Method Head -Uri "$productionUrl/branding/coolerz-icecream-logo.png").Headers['Cache-Control']
```

Expected headers are `public, max-age=31536000, immutable` for the hashed asset and `public, max-age=86400` for the favicon. Pages must serve `apps/web-ims/public/_headers` from the build output for these rules to take effect.

## 7. Record and forward-port

Record the merge commit, Pages deployment URL/ID, successful CI checks, and smoke-test result. If deployment or verification fails, stop and use the previous successful Pages deployment as the rollback target; investigate before retrying.

After production is verified, forward-port the hotfix to `develop` through a separate PR so the next development candidate retains it. Do not merge unrelated development changes into production as part of this patch.

### Cloudflare references

- [Pages build configuration](https://developers.cloudflare.com/pages/configuration/build-configuration/)
- [Pages branch deployment controls](https://developers.cloudflare.com/pages/configuration/branch-build-controls/)
- [Pages Direct Upload and manual deployment](https://developers.cloudflare.com/pages/get-started/direct-upload/)
- [Wrangler Pages commands](https://developers.cloudflare.com/workers/wrangler/commands/pages/)
