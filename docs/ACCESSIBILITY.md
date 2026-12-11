# PS-098 web accessibility assessment

Playwright exercises the React frontend against the Spring application and disposable PostGIS fixtures. The customer journey covers registration, sign-in, venue search, map selection, slot selection, checkout and booking status. The owner journey covers venue setup, courts, operating hours and calendar controls. A narrow viewport checks the skip link and navigation drawer from the keyboard.

| Concern | Regression coverage |
| --- | --- |
| Keyboard and focus | Tab order at registration, skip link, drawer Escape and focus return, route changes, map and slot selection with Space, and focus entering and leaving the cancellation dialog and owner calendar form |
| Accessible names and status | Form labels, navigation drawer name, venue marker names and selection state, and booking payment status exposed through a live region |
| Contrast | Axe WCAG A/AA checks at selected states in the customer and owner journeys. White warning-chip text now has a 6.55:1 contrast ratio against its background, up from 3.11:1. |

Run the customer and owner browser suite with `CustomerJourneyIT`. [Browser suite commands](MASTER-TEST-PLAN.md#ps-092-customer-browser-scenario)

The checks cover keyboard access, visible focus, names and roles, status messages, and contrast. [WCAG 2.2](https://www.w3.org/TR/WCAG22/)

Manual screen-reader speech, image-backed text contrast, cross-browser coverage and third-party Razorpay checkout require separate verification. The automated customer journey uses a test payment provider and a browser checkout stub.
