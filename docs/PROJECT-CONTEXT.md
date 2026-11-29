# PlaySlot project baseline

- Customers find nearby venues by sport, distance, price and session availability. They can hold consecutive slots, pay online, cancel under venue policy, track refunds and review completed sessions.
- Partners onboard venues, configure courts, operating hours and pricing, block maintenance, record walk-ins and track calendars, revenue and payouts. Admins approve venues, manage commission and categories, and handle audits and disputes.
- Backend baseline from the low-level design uses Java 21, Spring Boot, Maven, PostgreSQL with PostGIS, Flyway, Redis, REST with OpenAPI, Spring Security and a transactional outbox. Razorpay handles payments. Test with JUnit, Mockito and Testcontainers. The deployment design uses Docker, GitHub Actions and AWS.
- Client baseline uses native Android with Java for customers and React with TypeScript for partner and admin web portals. The skills catalogue also includes a React Native skill for explicitly scoped React Native work.
- Booking consistency takes priority over cached availability freshness. A multisport court shares the same inventory across every sport. Provider retries, late payments, refunds and settlement require durable reconciliation.
- The design proposes a five-minute hold, 99.9% monthly availability and initial search, availability and hold-creation p95 targets of 500, 300 and 500 ms respectively. Confirm operational targets before treating them as service commitments.
