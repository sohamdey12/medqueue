# FQ-1 - Baseline Measurement and UX Audit acceptance

Owner formally accepted FQ-1 on 11 December 2026 (IST). This accepts the measurement and audit, not the current visual quality or production readiness. Documentation-only preview; application and commit require separate approval. No FQ-2 or Phase 3 implementation authorized.

## Baseline and evidence

Accepted owner commit `3c845dcab65302a233a3d0546edf874233ec00d3`, tree `37a783e4484f2245b9635931d9e584f30793b7fc`, 134 paths, V1-V7. External toolkit leaves application source, dependency locks, contracts, security and all existing tests unchanged. Local run reported 162 retained regressions (73 backend, 72 frontend, 5 isolation guards, 12 Chromium) and 4 separate toolkit unit tests. Initial attempt stopped at synthetic password validation after 150 passing tests; retry completed. The retry transcript starts after the first 150 individual summaries; the final regression receipt records 162. No new test rerun for documentation acceptance.

- Toolkit ZIP SHA-256: `601414b357ef8461752fef772af483a474c1ab7be524ef93374dc8faeb7d1720`.
- Review ZIP SHA-256: `f4e2a7524a4f061caee5ffa08b46067e71106df4498a8d020cdbe33cc2720adf`.
- Baseline JSON SHA-256: `496fe9715616a4258e95232445517a97752aa3d90e790c5df262835dbc63b814`.
- Under owner TEMP: `medqueue-fq1-7ba112e42a66406ca168b9eb6caf1844` (interrupted run), `medqueue-fq1-0d38859b81f34b5aad5404bbb813f83f` (successful run), `medqueue-4d-runtime-oM4F78/browser-results.json` (12/12), `medqueue-fq1-runtime-YsAssx/baseline.json` and `screens/` (63 PNGs). Retain all earlier evidence, both FQ-1 isolated environments and all Docker volumes; no cleanup or shutdown authorized.

## Measurement protocol and findings

Synthetic fixture: 25 hospitals, 25 staff at primary hospital, one patient. Five warmups; 30 recorded browser runs per scenario (3 pages x 2 profiles = 180), 100 requests per read workload (3 endpoints x 3 concurrency levels = 900), 30 each for navigation, focus and write (90), 9 screens x 7 widths (63). Desktop native 1440x900; mobile 390x844, 4x CPU slowdown, 150 ms latency, 200000/93750 bytes/s download/upload. Local synthetic workload, not production load or field telemetry.

34 budget evaluations: 29 within target, 3 above target, 2 unmeasured. All three misses are mobile lab LCP. All six lab layout-shift p75 observations are zero. All nine read workloads and all three measured interaction budgets pass.

| Budget check | Actual | Target | Result |
| --- | ---: | ---: | --- |
| initial JS gzip estimate | 98982.00 bytes | 204800 bytes | within-target |
| initial CSS gzip estimate | 702.00 bytes | 40960 bytes | within-target |
| warm roster navigation p95 | 121.41 ms | 500 ms | within-target |
| focus reconciliation p95 | 115.13 ms | 500 ms | within-target |
| admin rename including CSRF p95 | 146.09 ms | 800 ms | within-target |
| directory p95 at 1 concurrent | 133.15 ms | 300 ms | within-target |
| directory p95 at 5 concurrent | 159.44 ms | 300 ms | within-target |
| directory p95 at 10 concurrent | 275.97 ms | 300 ms | within-target |
| me p95 at 1 concurrent | 101.43 ms | 300 ms | within-target |
| me p95 at 5 concurrent | 112.15 ms | 300 ms | within-target |
| me p95 at 10 concurrent | 71.60 ms | 300 ms | within-target |
| roster p95 at 1 concurrent | 51.71 ms | 400 ms | within-target |
| roster p95 at 5 concurrent | 113.28 ms | 400 ms | within-target |
| roster p95 at 10 concurrent | 162.15 ms | 400 ms | within-target |
| home desktop-native lab LCP p75 | 192.00 ms | 2500 ms | within-target |
| home desktop-native lab layout-shift sum p75 | 0.00 score | 0.1 score | within-target |
| home desktop-native observed transfer p75 | 323073.00 bytes | 512000 bytes | within-target |
| home mobile-throttled lab LCP p75 | 3384.00 ms | 2500 ms | above-target |
| home mobile-throttled lab layout-shift sum p75 | 0.00 score | 0.1 score | within-target |
| home mobile-throttled observed transfer p75 | 323073.00 bytes | 512000 bytes | within-target |
| directory desktop-native lab LCP p75 | 264.00 ms | 2500 ms | within-target |
| directory desktop-native lab layout-shift sum p75 | 0.00 score | 0.1 score | within-target |
| directory desktop-native observed transfer p75 | 325314.00 bytes | 512000 bytes | within-target |
| directory mobile-throttled lab LCP p75 | 4024.00 ms | 2500 ms | above-target |
| directory mobile-throttled lab layout-shift sum p75 | 0.00 score | 0.1 score | within-target |
| directory mobile-throttled observed transfer p75 | 325314.00 bytes | 512000 bytes | within-target |
| status desktop-native lab LCP p75 | 240.00 ms | 2500 ms | within-target |
| status desktop-native lab layout-shift sum p75 | 0.00 score | 0.1 score | within-target |
| status desktop-native observed transfer p75 | 323388.00 bytes | 512000 bytes | within-target |
| status mobile-throttled lab LCP p75 | 3536.00 ms | 2500 ms | above-target |
| status mobile-throttled lab layout-shift sum p75 | 0.00 score | 0.1 score | within-target |
| status mobile-throttled observed transfer p75 | 323388.00 bytes | 512000 bytes | within-target |
| field INP | unmeasured | 200 ms | unmeasured |
| client action feedback | unmeasured | 100 ms | unmeasured |

JavaScript 320144 bytes raw, 98982 gzip estimate; CSS 1601 raw, 702 gzip estimate. Observed JS transfer suggests ineffective compression; confirm response headers before changing infrastructure. Mobile script/long-task cost warrants profiling. Directory p95 at concurrency 10 is 275.97 ms against 300 ms; investigate occasional identity latency spikes. No evidence justifies weakening session reconciliation, authorization or introducing distributed infrastructure. Resource snapshots suggest possible contention (30 running service containers after run on an approximately 8 GB laptop); not causal proof. Any resource lifecycle changes require separate permission.

## UX and accessibility audit

Nine pages at 320, 375, 390, 768, 1024, 1440 and 1920 CSS px. Automated audit: 62/63 without overflow; profile at 320px overflows. One main landmark in 63/63, no missing label indicators, 362 repeated small-target observations (not distinct WCAG violations), skip link focused. Representative desktop/mobile screenshots reviewed: sparse public pages, weak hierarchy, technical identifiers dominate directory, plain forms, long stacked platform operations, repetitive roster with dominant revocation actions. Password-field screenshot masks are not UI styling defects.

Owner reported PASS for keyboard navigation, 200% zoom, 400% zoom/reflow, form usability, administrative usability, focus-return interaction, reduced motion, contrast, screen-reader assessment, and loading/failure states. These are owner reports, not independent formal conformance tests; the reflow report does not supersede the 320px overflow finding. Owner feedback: UI is not smooth, not good-looking, lacks animations; good animations are mandatory. Current visual quality explicitly not accepted.

## Mandatory outstanding work and sequencing

FQ-2: reusable professional healthcare SaaS design system, responsive application shells, accessible controls and CSS-first purposeful motion. FQ-3A: public pages; FQ-3B: identity and profile overflow; FQ-3C: organized administration and roster. FQ-4: measured mobile LCP and browser execution optimization, compression investigation and targeted profiling. Preserve secure fail-closed private-data removal, identity-scoped cache and drafts, CSRF, tenant isolation, no automatic mutation replay. No animation may delay security invalidation. FQ-5: visual owner approval, responsive and motion checks, accessibility and cross-browser verification, before/after budgets and all retained regression cases. Phase 3 follows accepted FQ milestone; MVP remains Phase 7. No subsequent implementation authorized by FQ-1 acceptance.

Field INP and action-feedback latency unmeasured; React-specific commit profiling, formal WCAG 2.2 AA conformance, comprehensive cross-browser testing, hosted CI, production deployment and controlled resource-contention investigation remain outstanding. Lab LCP and layout-shift are proxies, gzip sizes estimates. All application behavior, source, dependencies, API contracts, 162 regression tests, V1-V7, security boundaries, prior evidence and database volumes must be preserved. Docker inventory checks do not prove full database-content identity.
