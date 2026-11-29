# PlaySlot engineering workflow

1. Identify the user outcome, actors and affected requirements. Turn open policy questions into explicit decisions or assumptions.
2. Trace the affected modules, persistence and clients. Define transaction boundaries, contracts and migration order. Record durable decisions in an ADR.
3. Implement through the normal entry point and preserve behavior for existing data and callers. Use shared booking and authorization paths where applicable.
4. Verify the affected journey. Use domain tests for pure rules and PostgreSQL integration tests for locking and constraints. Exercise duplicates, retries and partial failures where the change touches billing or inventory.
5. Review user impact, rollout compatibility and recovery. Update applicable contracts and docs. Report what was verified and what remains open.
