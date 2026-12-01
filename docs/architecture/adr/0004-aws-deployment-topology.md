# ADR 0004 — AWS deployment topology

**Status** Proposed

**Date** 2026-11-30

## Context

The baseline uses Docker, GitHub Actions, and AWS. The first production deployment needs web ingress, private relational and cache services, secure provider access, and a recoverable release path.

## Options considered

- ECS Fargate with an Application Load Balancer, RDS PostgreSQL, and ElastiCache.
- An EC2-hosted Docker deployment with more host and failover ownership.
- Kubernetes with a dedicated cluster and platform operations.

## Decision

Propose ECS Fargate behind an HTTPS Application Load Balancer with backend tasks in private application subnets, RDS PostgreSQL with PostGIS as the data authority, and ElastiCache for Redis OSS as an advisory cache. Deliver portal assets through CloudFront backed by private S3. Publish versioned images to ECR and deploy with GitHub OIDC. Run Flyway as a one-off migration task before a backend rollout.

## Consequences

Managed services reduce host maintenance and introduce ongoing load balancer, compute, data tier, and egress costs. Review database failover and network egress per zone against the approved availability goal. Configure scoped roles and private data paths. Require schema compatibility across rolling application versions. Keep Mailpit in local development.

## Verification

Before implementation, validate region, engine and extension support, connectivity, and expected costs. In staging verify ingress and outbound paths, health replacement and failover, a mixed-version rollout, migration sequencing, backup restore, and operational alerting. Confirm RPO, RTO, retention, and on-call ownership before production approval.
