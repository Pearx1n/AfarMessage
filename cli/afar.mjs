#!/usr/bin/env node
/**
 * afar - Official CLI for AfarMessage (彼信) Control Plane API (zero dependencies, Node 18+)
 * Supports LAN direct (--host http://192.168.x.x:8899) and USB ADB forward (--adb).
 */
import fs from 'fs';
import { execSync } from 'child_process';

const args = process.argv.slice(2);
let host = process.env.AFAR_HOST || 'http://127.0.0.1:18899';
let token = process.env.AFAR_TOKEN || '';
let useAdb = false;
let adbBin = process.env.ADB_BIN || 'adb';
const pos = [];

for (let i = 0; i < args.length; i++) {
  const a = args[i];
  if (a === '--host' && args[i + 1]) { host = args[++i].replace(/\/+$/, ''); }
  else if (a === '--token' && args[i + 1]) { token = args[++i]; }
  else if (a === '--adb') { useAdb = true; }
  else if (a === '--adb-bin' && args[i + 1]) { adbBin = args[++i]; }
  else pos.push(a);
}

if (useAdb) {
  execSync(`"${adbBin}" forward tcp:18899 tcp:8899`, { stdio: 'ignore' });
  host = 'http://127.0.0.1:18899';
}

async function api(method, path, body) {
  const headers = { 'Content-Type': 'application/json; charset=utf-8' };
  if (token) headers['Authorization'] = `Bearer ${token}`;
  const res = await fetch(`${host}${path}`, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined
  });
  const text = await res.text();
  try { return { status: res.status, data: JSON.parse(text) }; }
  catch { return { status: res.status, data: text }; }
}

function out(r) {
  console.log(typeof r.data === 'string' ? r.data : JSON.stringify(r.data, null, 2));
  if (r.status >= 400 || (r.data && r.data.ok === false)) process.exit(1);
}

const [cmd, sub, ...rest] = pos;

(async () => {
  if (!cmd || cmd === 'help' || cmd === '--help') {
    console.log(`Usage: afar [--host URL | --adb] [--token TOKEN] <command>
Commands:
  status                              Device telemetry, permissions & channel failover health
  schema                              Machine-readable NodeType/Channel/Watchdog schema
  flow list                           List all flows
  flow get <id>                       Get single flow JSON
  flow apply -f <file.json>           Create or update a flow from JSON file
  flow toggle <id> [--enable|--disable]
  flow delete <id>
  flow test <id> --samples <f1> [f2...] [--clear]
  state clear [--test|--all]          Clear test or production StateStore buckets
  channel list                        List redacted channels + health status
  channel probe <id> [--mode LIGHT_PING|REAL_TEST_MSG]
  logs [--tail N]`);
    return;
  }

  if (cmd === 'status') return out(await api('GET', '/api/status'));
  if (cmd === 'schema') return out(await api('GET', '/api/schema'));
  if (cmd === 'logs') {
    const idx = rest.indexOf('--tail');
    const n = idx >= 0 ? rest[idx + 1] : (sub === '--tail' ? rest[0] : '20');
    return out(await api('GET', `/api/logs?limit=${n || 20}`));
  }
  if (cmd === 'state' && sub === 'clear') {
    const scope = rest.includes('--all') ? 'all' : 'test';
    return out(await api('POST', '/api/state/clear', { scope }));
  }
  if (cmd === 'channel') {
    if (sub === 'list') {
      const r = await api('GET', '/api/status');
      return out({ status: r.status, data: { channels: r.data?.config?.channels, health: r.data?.channelHealth } });
    }
    if (sub === 'probe') {
      const id = rest[0];
      const mIdx = rest.indexOf('--mode');
      const mode = mIdx >= 0 ? rest[mIdx + 1] : 'LIGHT_PING';
      return out(await api('POST', `/api/channels/${id}/probe`, { mode }));
    }
  }
  if (cmd === 'flow') {
    if (sub === 'list') {
      const r = await api('GET', '/api/status');
      return out({ status: r.status, data: r.data?.config?.flows?.map(f => ({ id: f.id, order: f.ruleOrder, name: f.name, enabled: f.enabled, source: f.sourceType })) });
    }
    if (sub === 'get') {
      const r = await api('GET', '/api/status');
      const found = r.data?.config?.flows?.find(f => f.id === rest[0]);
      return out({ status: found ? 200 : 404, data: found || { ok: false, error: 'Flow not found' } });
    }
    if (sub === 'apply') {
      const fIdx = rest.indexOf('-f');
      const file = fIdx >= 0 ? rest[fIdx + 1] : rest[0];
      const payload = JSON.parse(fs.readFileSync(file, 'utf8'));
      return out(await api('POST', '/api/flows/save', payload));
    }
    if (sub === 'toggle') {
      const id = rest[0];
      const body = rest.includes('--enable') ? { enabled: true } : rest.includes('--disable') ? { enabled: false } : {};
      return out(await api('POST', `/api/flows/${id}/toggle`, body));
    }
    if (sub === 'delete') return out(await api('DELETE', `/api/flows/${rest[0]}`));
    if (sub === 'test') {
      const id = rest[0];
      const sIdx = rest.indexOf('--samples');
      const clearBefore = rest.includes('--clear');
      const files = sIdx >= 0 ? rest.slice(sIdx + 1).filter(x => !x.startsWith('--')) : [];
      const samples = files.map(f => fs.readFileSync(f, 'utf8'));
      return out(await api('POST', '/api/flows/test-batch', { flowId: id, samples, clearBefore }));
    }
  }
  console.error('Unknown command:', pos.join(' '));
  process.exit(2);
})();
