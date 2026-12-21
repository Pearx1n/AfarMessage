---
name: afarmessage-control
description: Orchestrate, deploy, and regression-test AfarMessage (彼信) automation flows, IP/CIDR filters, cross-message correlation buckets, and failover channels via the `afar` CLI.
---

# AfarMessage AI Control Plane Workflow

Always follow this closed-loop workflow when configuring or debugging rules on a user's AfarMessage device:

1. **Discover exact schema first (never guess field names)**:
   ```bash
   afar --adb --token <TOKEN> schema
   ```
2. **Inspect current status, channels & failover health** (credentials are redacted as `"***"` automatically):
   ```bash
   afar --adb --token <TOKEN> status
   ```
3. **Author & apply a Flow JSON** (`AGGREGATE_CORRELATE`, `FILTER_IP_CIDR`, `OUTPUT_CHANNEL` with `ACTIVE_STANDBY`, etc.):
   ```bash
   afar --adb --token <TOKEN> flow apply -f my_rule.json
   ```
4. **Run multi-step regression test in isolated `test:` namespace** (verifies `HOLD -> PASS` without touching production buckets):
   ```bash
   afar --adb --token <TOKEN> state clear --test
   afar --adb --token <TOKEN> flow test <flow_id> --samples msg1.txt msg2.txt
   ```
5. **Channel active probe & logs**:
   ```bash
   afar --adb --token <TOKEN> channel probe <channel_id>
   afar --adb --token <TOKEN> logs --tail 20
   ```

> Security note: Never ask the user to disable secret redaction unless explicitly requested. When updating channels, send `"***"` for unchanged secrets so the device preserves local credentials.
