# PS-099 browser and responsive testing

The verification matrix uses Chromium, Firefox and WebKit. Each engine runs the same customer and owner journeys at 1280 × 720 and 390 × 844 CSS pixels. The narrow profile enables touch input and exercises navigation through the workspace drawer. Browser automation checks page-level horizontal overflow during discovery, slot selection, payment, venue setup and calendar use.

The customer journey covers registration, sign-in, discovery, slot selection, reservation, simulated payment, confirmation, history and cancellation. The owner journey covers onboarding, venue and court setup, operating hours, review and publication, calendar controls and private booking visibility. Both reuse the [disposable PostGIS browser harness](MASTER-TEST-PLAN.md#ps-092-customer-browser-scenario).

## Run one matrix cell

From `frontend/`, run `npm ci` and `npx playwright install chromium firefox webkit`. On Linux runners that lack browser system libraries, use `npx playwright install --with-deps chromium firefox webkit`.

Set `PLAYSLOT_E2E_BROWSER` to `chromium`, `firefox` or `webkit` and `PLAYSLOT_E2E_SCREEN` to `desktop` or `mobile`. If testing a locally installed Chrome or Edge, also set `PLAYSLOT_E2E_BROWSER_CHANNEL` to `chrome` or `msedge` with the Chromium engine. Run from `backend/`.

```sh
mvn -B -ntp -Pci-migrations "-Dit.test=CustomerJourneyIT" "-Dplayslot.e2e=true" verify
```

Run each cell separately so it starts with isolated data and the harness can verify exactly one captured and cancelled sample booking. Playwright retains traces and screenshots for failures under `frontend/test-results/<browser>-<screen>/`. Mobile viewport coverage uses desktop browser engines with touch simulation. Native mobile browsers, physical devices and the live Razorpay SDK require separate checks.

## Findings

- WebKit skipped the workspace skip link during default Tab navigation. Giving the native link an explicit tab stop makes it the first target and preserves fragment navigation to the main content.
- Firefox did not show a keyboard focus outline after the test moved focus programmatically from a date input. The assertion now uses Shift+Tab and Tab to reach the slot before checking the outline and activating it with Space.

## Recorded results

Windows runs on 11–13 December 2026 used Chrome 159.0.8154.58, Playwright Firefox 142.0.1 and Playwright WebKit 26.0. Each cell ran the customer journey, owner and administrator journey, and mobile keyboard smoke test through Maven Failsafe.

| Browser | Desktop 1280 × 720 | Mobile 390 × 844 |
| --- | --- | --- |
| Chrome | 3 passed | 3 passed |
| Firefox | 3 passed | 3 passed |
| WebKit | 3 passed | 3 passed |

Earlier attempts encountered action timeouts, an interrupted Windows session and stale connections through local WSL forwarding. Failed cells were rerun with fresh fixtures. The final Firefox desktop and WebKit mobile runs used direct WSL routing for the disposable PostgreSQL connection.

The frontend production build, TypeScript, ESLint and Prettier passed. Vitest passed 40 tests across 10 files.
