# Ledgerline

Self-hosted personal finance web app, deployed with Docker. A native Android app (Phase 5, in progress, `apps/android`) uses the same API.

- Scope, data model and design: `docs/PLAN.md`; first-phase rules: `docs/PHASE_1_PLAN.md`
- **UI work: read `docs/STYLE_GUIDE.md` first** (tokens, shapes, type scale, the shared pieces to reuse, the legacy classes not to copy). Update it in the same pull request as any UI change the owner approves
- Progress and next steps: `docs/PROGRESS.md`: read it at the start of every session and update it when a piece of work lands. It keeps the current status and the last six session entries; when a new entry makes it seven, move the oldest, unchanged, to `docs/progress-archive.md` (newest first). Read the archive only to look something up
- Decisions: `docs/adr/NNNN-title.md` (one short file per decision that changes the plan)
- Contribution rules: `CONTRIBUTING.md`; CI rules: `docs/CI.md`; self-hosting: `docs/SELF_HOSTING.md`

## How we work

- Explain changes in plain language, not jargon.
- Start every feature with a plan and get approval before large changes.
- Branches: `feat/<short-name>` or `fix/<short-name>`. Small, focused commits with clear messages. Open a pull request to `main`; never push directly to `main`.
- If something in `docs/PLAN.md` turns out to be wrong, propose the change, record it in an ADR and update the plan.
- Follow `docs/CI.md`: one required `check` job per pull request (it gates parallel jobs: scope, unit, e2e shards, android), no duplicate feature-push and PR checks. Documentation-only changes need content, link and whitespace review; code, configuration, OpenAPI and release changes keep the full suite.
- Never commit secrets, real financial data, personal details or real hostnames. Use placeholders such as `ledgerline.example.com` and `you@example.com`.
- Local-only notes (real hostnames, personal workflow, trial logs) may live in an untracked `.private/` folder. Never commit it or copy its contents into the repository, a pull request, an issue or a commit message.

## Stack (locked; do not swap without an ADR)

- Monorepo: pnpm workspaces + Turborepo. TypeScript strict everywhere.
- Web (`apps/web`): React 19, Vite, TanStack Router, TanStack Query, Tailwind CSS v4 with design tokens, Radix (dialog and slot) under our own components in `packages/ui` and `apps/web/src/components`, Lucide, hand-written charts (no chart library, ADR 0036), React Hook Form + Zod.
- API (`apps/api`): Node.js 24 LTS, Fastify, Zod schemas to OpenAPI 3.1, Drizzle ORM + drizzle-kit migrations, PostgreSQL 18, Better Auth, pg-boss for jobs.
- Shared (`packages/shared`): Zod schemas, types, money and date helpers. `packages/ui`: tokens and shared components. `packages/config`: tsconfig and Biome presets.
- Quality: Biome (lint and format), Vitest, Testing Library, Playwright.
- Android (`apps/android`, ADR 0043): Kotlin, Jetpack Compose, Material 3, Hilt, Retrofit with hand-written API types checked against `openapi.json` by a contract test (the generated client was unusable), Room, WorkManager, Keystore plus BiometricPrompt. Minimum Android 11.

## Repository layout

```text
apps/web            React SPA
apps/api            Fastify API + background jobs
apps/android        Kotlin app (Phase 5, in progress): app + api-client
packages/shared     Zod schemas, types, money/date helpers
packages/ui         design tokens + shared React components
packages/config     tsconfig and Biome presets
infra/docker        Dockerfiles, Caddyfile
infra/compose       docker-compose.yml, docker-compose.dev.yml
infra/scripts       backup, restore, deploy, smoke and CI helpers
infra/examples      generic samples (proxy site, service isolation)
docs/               plan, API contract, ADRs, guides
```

Code is grouped by feature:
- API: `apps/api/src/modules/<feature>/` holds `routes.ts` (a few features split their routes into several files), `service.ts` and `repo.ts` plus tests. The Zod schemas live in `packages/shared/src`, not in the module. `writes` is the shared idempotent-write infrastructure, `auth` is flat files, and `contacts` has no routes of its own (`receivables` registers them). `me`, `users` and the ledger clear still run their own Drizzle queries in the service; new code goes through a `repo.ts`.
- Web: `apps/web/src/features/<feature>/` (routes, components, hooks, API calls).
- A feature may call another feature's **service**, never its tables or internal files. On the API, "service" means a module's `service.ts` and `*-service.ts` files, its `stamp.ts` and the `writes` infrastructure; a repository's raw SQL may read (never write) another feature's table. The written exceptions (the Better Auth tables, purge and clear, background jobs) are in ADR 0057 and `apps/api/src/boundaries-contract.test.ts`, whose lists can only shrink.
- Web helpers shared by several features go in `apps/web/src/lib/` or `components/`, not in one feature's folder (see `CONTRIBUTING.md`).
- Tests: API integration tests import the shared helpers in `apps/api/src/test-support/harness.ts` (database guard, config, sign-in, user seeding) instead of copying that setup, and browser specs use `tests/e2e/ledger-setup.ts`; see `CONTRIBUTING.md`.

## Non-negotiable rules

- **Money** is an integer in minor units (`bigint` or `number` cents) plus an ISO 4217 currency code. Never floats. Format only in the UI.
- **IDs** are UUIDv7.
- **Every table** has `created_at`, `updated_at` and `deleted_at`. Deletes are soft; the one exception is the purge: a deleted person, or a cleared ledger, is removed for good after 30 days (ADR 0049).
- **Ledger scoping:** every financial row has `ledger_id`; every query goes through a ledger-scoped repository. Add an integration test per endpoint proving another ledger's rows cannot be read or written.
- **Transfers** are two transactions sharing `transfer_id`. **Balances** are computed (opening balance plus sum), not stored.
- **Multi-currency:** base currency USD; each transaction stores `fx_rate` and `base_amount` at save time; manual rates (`source = manual`) are never overwritten.
- **API:** REST under `/api/v1`, camelCase JSON, money as `{ amount, currency }`, ISO dates, UTC timestamps, cursor pagination, `Idempotency-Key` on every ledger write, RFC 9457 problem+json errors. The exceptions: the sync push (each mutation carries its own id), the import preview (it writes nothing), and the account writes (Users, Profile, Change password, ending sessions; ADR 0048). Web and Android use the same endpoints; no private shortcuts.
- **Auth:** public sign-up is off; the first account (the admin) is created on first run and adds other users, each with their own ledger and a temporary password they must change at first sign-in (ADR 0048). The admin never sees another user's money (the admin may clear or restore a ledger, never see it; a deleted person can be restored for 30 days, ADR 0049). Roles (owner, editor, viewer) exist through `ledger_members`; sharing a ledger is not built.
- **Privacy:** no analytics or trackers; logs never contain amounts, payees or notes. Two outside calls, neither sending anything about the owner's money (ADR 0051): the server's daily exchange-rate fetch (currency codes and a date, to Frankfurter with a fallback on a public package CDN, only for ledgers that pin other currencies, off with `RATES_ENABLED=false`) and the Android app's update check against the repository's public releases on GitHub, on its Settings button and when the app opens (ADR 0043). Secrets only in `.env` (never committed); keep `.env.example` current.

## Design rules (UI)

- Before writing any UI, read `docs/STYLE_GUIDE.md` and reuse what it lists (`packages/ui`, `apps/web/src/components`) instead of writing a new class or copying a feature's CSS. When an approved change adds, retires or changes a shared piece or rule, update the guide (including its change log) in that pull request. `css-contract.test.ts` and `css-hygiene.test.ts` guard the mechanical rules.
- Calm, clutter-free, mobile-first. One primary action per screen. Amounts in large tabular figures.
- Neutral (zinc) surfaces; one accent, teal by default, every shade derived from one seed color (OKLCH).
- Red only for overspending, overdue, errors and destructive actions (ADR 0054); money in is the accent, never green.
- Light, dark and system themes. WCAG AA contrast, 44 px touch targets, full keyboard use, a Cmd/Ctrl+K command palette, a privacy mode that blurs amounts.
- Navigation: Home, Transactions, Budgets, Insights, More and Add. Android: Add at the bottom right, above its bar (ADR 0043), hidden on More and the screens opened from it (ADR 0046). Web (ADR 0047): on a phone one Add button, bottom right, that follows the screen (it adds what the screen lists; none on More, Settings and Import and export); on a tablet an icon rail and on a desktop a sidebar that also lists More's pages, each with one Add for a transaction. Adding a transaction should take under five seconds.
- Few words: a row has a title and at most one short hint (one line, never a paragraph); no page subtitles, eyebrows or repeated labels (ADR 0046). This applies to every screen, web included.
- Check new UI at 320 px, 390 px and desktop in light and dark.
- The Android app led the redesign (ADR 0046, which amends ADR 0045): build screens from `apps/android/.../ui/design`, keep text at 10 sp or more (one constant, `TEXT_FLOOR_SP`, which a unit test checks) and every text pair at 4.5:1 contrast (a unit test checks the palettes), keep touch targets at 48 dp, use the single teal accent (chart colours are tints of it), and review the Roborazzi screenshots (`-Pledgerline.screenshots`) at 320 and 390 dp, light and dark, and with the largest text.
- The web follows the phone (ADR 0047, which amends ADRs 0045 and 0046 for the web): the same tokens, type scale (10 floor, 12, 14, 19, 27, 31, 35), grouped cards, one-hint rows and few words; shapes 12 (fields, buttons), 16 (cards), 20 (hero), 24 (sheets); 44 px touch targets; borders, never shadows; a bottom sheet on a phone, a right-hand drawer from 700 px and a centred dialog for questions; the layout switches by container width at 700 and 1100 px in CSS (no JavaScript branches that render different controls); the header switches light and dark in one click (System is in Settings); money owed is shown apart as Clients owe, People owe and You owe (the phone adds them together). Build web screens from the shared pieces in `packages/ui` and `apps/web/src/components`, and look at each at 320, 390 and desktop in light and dark before asking for the owner's browser check.
- Android list screens with a search or filter keep them in a fixed header above the list (every list does today) or end the list with `narrowingRoom(...)`, and carry a "search stays put" test, or the search box jumps while typing (see `CONTRIBUTING.md`).

## Deployment facts

- Images build for `linux/arm64` in GitHub Actions and go to a private container registry; the server pulls them over an SSH deploy on version tags.
- The web container (Caddy serving the static build and proxying `/api`) binds `127.0.0.1:8080` only; a host reverse proxy owns ports 80/443. The API and PostgreSQL have no host ports.
- The deploy takes a backup and drills that exact dump first (it stops, with nothing changed, if either fails), then drills a new backup after release. Never delete the database volume or restore into the running database without written authorization.
- Domain, SSH alias, install directory and deploy user are configuration (repository variables and secrets), never hardcoded. See `docs/SELF_HOSTING.md`.

## Commands

```bash
pnpm install          # install dependencies
pnpm setup            # create a private .env
pnpm dev              # web + api locally (dev PostgreSQL via docker compose)
pnpm test             # unit + integration tests
pnpm e2e              # Playwright end-to-end tests (run alone, serially)
pnpm lint             # Biome check (read the output, not just the last line)
pnpm typecheck        # tsc across the workspace
pnpm db:migrate       # apply Drizzle migrations
pnpm openapi          # regenerate docs/openapi.json
```
