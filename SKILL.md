---
name: afarmessage-control
description: Orchestrate, deploy, and regression-test AfarMessage (彼信) v2.1+ automation flows, Guided Tree Card Groups, Scheduled Free Pipelines, IP/CIDR filters, cross-message correlation buckets, and active-standby failover channels via the `afar` CLI.
---

# AfarMessage AI Control Plane Workflow (v2.1+)

Always follow this closed-loop workflow when configuring or debugging rules on a user's AfarMessage device:

1. **Discover exact schema first (never guess field names)**:
   ```bash
   afar --adb --token <TOKEN> schema
   ```
2. **Inspect current status, permissions, channels & failover health** (credentials are redacted as `"***"` automatically):
   ```bash
   afar --adb --token <TOKEN> status
   ```
3. **Author & apply a Flow JSON**:
   ```bash
   afar --adb --token <TOKEN> flow apply -f my_rule.json
   ```
   Key `FlowPipeline` fields supported in `v2.1.0`:
   - `groupName`: Optional string. Flows sharing the same `groupName` automatically collapse into a **Guided Tree Card Group** on the Home screen with a master toggle and expandable child cards.
   - `freePipeline`: `false` (default 4-section guided flow) or `true` (free pipeline allowing conditions, transforms, delays, app launches, and notifications in any order).
   - `sourceType`: `APP_NOTIFICATION`, `APP_FULLTEXT`, `SMS`, `CALL`, `SCREEN_WATCH`, or `SCHEDULE`.
   - `scheduleIntervalSeconds`: Cycle interval in seconds (`5`–`86400`) when `SCHEDULE` is active. Multiple scheduled flows share `AutomationLocks.fullTextMutex` to prevent screen-switching conflicts.
   - Notable node types:
     - `AGGREGATE_CORRELATE`: Stateful cross-message correlation (`VALUE_DIFF`, `MIN_SOURCES`, `VALUE_CHANGE`) with TTL `StateStore`.
     - `FILTER_IP_CIDR`: Bitwise IPv4 (`/0`–`/32`), IPv4 range, IPv6 (`/0`–`/128`), and subnet overlap matcher.
     - `FILTER_USER_IDLE` (`idleSeconds`), `FILTER_FOREGROUND_APP` (`matchMode`: `EQUALS`/`NOT_EQUALS`, `packageName`), `ACTION_LAUNCH_APP` (`packageName`, `skipIfForeground`), `ACTION_GO_HOME`: System & foreground/background scheduling blocks.
     - `OUTPUT_CHANNEL`: Supports `BROADCAST` or `ACTIVE_STANDBY` primary/standby failover with background `LIGHT_PING` auto-recovery.
4. **Run multi-step regression tests in isolated `test:` namespace** (verifies `HOLD -> PASS` or `DROP -> PASS` without touching production buckets):
   ```bash
   afar --adb --token <TOKEN> state clear --test
   afar --adb --token <TOKEN> flow test <flow_id> --samples msg1.txt msg2.txt
   ```
5. **Channel active probe & logs**:
   ```bash
   afar --adb --token <TOKEN> channel probe <channel_id>
   afar --adb --token <TOKEN> logs --tail 20
   ```

> **Security note**: Never ask the user to disable secret redaction unless explicitly requested. When updating channels, send `"***"` for unchanged secrets so the device preserves local credentials.
