# Automated validation

GitHub Actions runs the following checks on pull requests, pushes to `main`, and manual dispatch:

| Job | Checks | Reports |
| --- | --- | --- |
| Backend | Java 21, Maven clean verify, integration tests with Docker | Surefire XML and JaCoCo HTML/XML |
| Frontend | Node 22, clean npm install, TypeScript/Vite build, Vitest | Job log |
| Browser | Packaged Docker stack with fresh volumes; multi-user Chromium scenario | Playwright HTML, JUnit XML, failure traces/screenshots |

The browser job starts after frontend validation. The backend job runs independently. A newer run cancels the previous run for the same workflow and branch. Reports are retained for seven days. These workflows validate changes; they do not deploy the application.

## Backend

Docker and Java 21 must be available. From `backend/flowtrack-api`:

```powershell
.\mvnw.cmd clean verify
```

On Linux/macOS, use `bash mvnw clean verify`. Coverage is generated during `verify`, not just `test`. Open `target/site/jacoco/index.html`; machine-readable counters are in `target/site/jacoco/jacoco.xml`. There is no coverage threshold yet: the report is a baseline for identifying untested behavior, not a guarantee of correctness.

If Docker is running but Testcontainers reports that its client API is too old, inspect the first Docker provider error in the test log. The project pins the Testcontainers BOM to 1.21.4 for compatibility with current Docker engines; all Testcontainers modules must resolve to the same version.

## Frontend

From `frontend` with Node 22:

```sh
npm ci
npm run build
npm test
```

On Windows, stop the Vite development server before `npm ci` if it locks the esbuild executable. Restart it with `npm run dev` afterwards.

## Browser scenario

Docker, Java 21 and Node must be available. From `frontend`:

```sh
npx --no-install playwright install --with-deps chromium
npm run test:e2e
```

To use an installed Edge browser on Windows:

```powershell
$env:PLAYWRIGHT_CHANNEL='msedge'
npm run test:e2e
```

The runner generates temporary Alice, Bob and Carol accounts and starts isolated containers on ports 25432, 29092 and 18081, with an API on 18080 and a frontend on 15173. It removes its own containers and temporary realm after the run. Existing application projects and accounts are not used.

The scenario checks project isolation, ticket planning fields and labels, assignment, comments/history, Kanban transitions and live refresh, filters, sprint lifecycle, and membership changes with open sessions. It includes viewer restrictions and access revocation. Alice and Bob also edit the same ticket from separate sessions. The test verifies the HTTP 409 response, draft recovery, an explicit choice for the conflicting description and a successful save that preserves their independent changes.

The browser opens the Reports view after completing a ticket and closing a sprint. The API integration test checks project membership, empty reports, a cycle average from measured tickets, and completion counts preserved at sprint closure.

Set `CI=true` to produce `playwright-report/index.html` and `test-results/results.xml`. Traces and screenshots are retained on failure. Reports can contain synthetic ticket content and browser diagnostics; they are ignored by Git and have limited artifact retention in CI.

GitHub Actions runs the same scenario against the packaged stack with `npm run test:e2e:packaged` in Chromium on Linux. See the [demo guide](demo.md) to run that variant locally.
