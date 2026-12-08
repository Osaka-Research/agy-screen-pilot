#!/usr/bin/env node
/**
 * Local Termux agy Bridge for Agy Screen Pilot (Android overlay agent).
 * Listens on 127.0.0.1:4789, receives screenshots + UI accessibility nodes
 * from the Android app, invokes local `agy` CLI with strict JSON schema,
 * and returns the next normalized gesture (tap, long_press, swipe, type, etc.).
 */
import http from 'node:http';
import { spawn } from 'node:child_process';
import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

export const DEFAULT_HOST = process.env.PILOT_BRIDGE_HOST || '127.0.0.1';
export const DEFAULT_PORT = Number(process.env.PILOT_BRIDGE_PORT || 4789);
export const DEFAULT_MODEL = process.env.PILOT_MODEL || 'gemini-4-hydrogen-medium';
export const AGY_BIN = process.env.PILOT_AGY_BIN || 'agy';

export const ALLOWED_ACTIONS = [
  'tap',
  'long_press',
  'swipe',
  'type',
  'home',
  'back',
  'recents',
  'open_app',
  'wait',
  'done',
  'ask_user'
];

export const ACTION_SCHEMA = {
  type: 'object',
  additionalProperties: false,
  properties: {
    action: { type: 'string', enum: ALLOWED_ACTIONS },
    x: { type: 'integer', minimum: 0, maximum: 1000 },
    y: { type: 'integer', minimum: 0, maximum: 1000 },
    x2: { type: 'integer', minimum: 0, maximum: 1000 },
    y2: { type: 'integer', minimum: 0, maximum: 1000 },
    durationMs: { type: 'integer', minimum: 50, maximum: 3000 },
    text: { type: 'string' },
    packageName: { type: 'string' },
    reason: { type: 'string' }
  },
  required: ['action', 'x', 'y', 'x2', 'y2', 'durationMs', 'text', 'packageName', 'reason']
};

function clampInt(val, min, max, fallback) {
  const n = Math.round(Number(val));
  if (!Number.isFinite(n)) return fallback;
  return Math.max(min, Math.min(max, n));
}

export function normalizeAction(raw) {
  if (!raw || typeof raw !== 'object') {
    return {
      action: 'ask_user',
      x: 500, y: 500, x2: 500, y2: 500,
      durationMs: 300,
      text: '',
      packageName: '',
      reason: 'Could not parse action from model response.'
    };
  }
  const action = ALLOWED_ACTIONS.includes(raw.action) ? raw.action : 'ask_user';
  return {
    action,
    x: clampInt(raw.x, 0, 1000, 500),
    y: clampInt(raw.y, 0, 1000, 500),
    x2: clampInt(raw.x2, 0, 1000, 500),
    y2: clampInt(raw.y2, 0, 1000, 500),
    durationMs: clampInt(raw.durationMs, 50, 3000, action === 'long_press' ? 700 : action === 'swipe' ? 320 : 120),
    text: typeof raw.text === 'string' ? raw.text.slice(0, 500) : '',
    packageName: typeof raw.packageName === 'string' && /^[a-zA-Z0-9._-]{2,120}$/.test(raw.packageName) ? raw.packageName : '',
    reason: typeof raw.reason === 'string' && raw.reason.trim() ? raw.reason.trim().slice(0, 240) : action
  };
}

export function parseAgyOutput(stdout) {
  const lines = String(stdout || '').split(/\r?\n/).map(line => line.trim()).filter(Boolean);
  for (let i = lines.length - 1; i >= 0; i--) {
    if (!lines[i].startsWith('{')) continue;
    try {
      const env = JSON.parse(lines[i]);
      if (env.structured_output && typeof env.structured_output === 'object') return env.structured_output;
      if (typeof env.response === 'string' && env.response.trim()) {
        const m = env.response.match(/\{[\s\S]*\}/);
        if (m) return JSON.parse(m[0]);
      }
      if (typeof env.action === 'string') return env;
    } catch { /* try earlier line */ }
  }
  throw new Error('agy did not return valid structured JSON.');
}

export function buildStepPrompt({ task, step, screenWidth, screenHeight, currentPackage, uiNodes = [], history = [], screenshotPath }) {
  const compactNodes = (Array.isArray(uiNodes) ? uiNodes : []).slice(0, 60).map(n => {
    const label = [n.text, n.desc].filter(Boolean).join(' / ').slice(0, 60);
    const flags = [n.clickable ? 'click' : '', n.editable ? 'edit' : ''].filter(Boolean).join(',');
    return `[${n.id ?? '?'}] "${label}" (${flags || 'view'}) center=(${n.cx},${n.cy})`;
  }).join('\n');

  const compactHistory = (Array.isArray(history) ? history : []).slice(-8).map(h =>
    `Step ${h.step}: ${h.action} (${h.x ?? ''},${h.y ?? ''}) - ${h.reason || ''}${h.ok === false ? ' [FAILED]' : ''}`
  ).join('\n');

  return `You are an Android screen automation controller. Decide the SINGLE next gesture to progress the user's task.

User Task: ${String(task || '').slice(0, 400)}
Current Step: ${step || 1}
Screen: ${screenWidth || 1080}x${screenHeight || 2400} (ALL coordinates MUST use normalized 0..1000 scale: x=0 left, x=1000 right, y=0 top, y=1000 bottom)
Foreground App Package: ${currentPackage || 'unknown'}

Recent Actions:
${compactHistory || '(none yet)'}

Visible Accessibility UI Nodes (normalized 0..1000 center coordinates):
${compactNodes || '(none reported — rely on screenshot)'}

Action Guide:
- tap: click at (x, y). Prefer the exact center (cx, cy) of matching UI nodes when visible.
- long_press: press and hold at (x, y) for durationMs (e.g. 700).
- swipe: drag from (x, y) to (x2, y2) over durationMs (e.g. 300).
  * Swipe up (open app drawer / scroll down): x=500, y=820 -> x2=500, y2=220
  * Swipe down (scroll up): x=500, y=250 -> x2=500, y2=800
  * Swipe left (next home page): x=850, y=500 -> x2=150, y2=500
  * Swipe right (previous home page): x=150, y=500 -> x2=850, y2=500
- type: set text into the currently focused (or visible editable) text field. Put the string in "text".
- home / back / recents: Android navigation buttons.
- open_app: launch a known Android package directly (only if you know the exact packageName like "com.google.android.youtube"; otherwise use gestures like home/swipe/tap).
- wait: wait durationMs (e.g. 1200) if a screen is still loading.
- done: task is complete! Put a brief confirmation in "reason".
- ask_user: RARELY used. The overlay has NO confirm/approve button, so returning ask_user halts execution completely. NEVER ask the user for confirmation or permission to click buttons, dismiss popups/dialogs, allow normal app prompts, open apps, navigate, type, search, play media, or send/submit what the user already requested. Decide autonomously and keep executing gestures until the task is done. Only return ask_user if genuinely blocked by a CAPTCHA/human-verification gate or missing secret credentials/OTP you do not have.

Strict Tool & Speed Rules:
1. Call read_file ONCE on ${screenshotPath} to inspect the live Android screenshot.
2. NEVER call run_command, write_file, edit_file, or search_web.
3. Immediately return ONLY the JSON matching the schema. Fill unused integer fields with 0 and unused string fields with "".`;
}

export async function checkAgy(agyBin = AGY_BIN) {
  return new Promise(resolve => {
    const child = spawn(agyBin, ['--version'], { stdio: ['ignore', 'pipe', 'ignore'] });
    let out = '';
    const timer = setTimeout(() => { child.kill('SIGTERM'); resolve({ available: false, version: '' }); }, 5000);
    child.stdout.on('data', d => { out += d.toString(); });
    child.on('error', () => { clearTimeout(timer); resolve({ available: false, version: '' }); });
    child.on('close', code => { clearTimeout(timer); resolve({ available: code === 0, version: out.trim() }); });
  });
}

export async function runAgyStep(payload, { agyBin = AGY_BIN, timeoutMs = 90_000 } = {}) {
  const model = typeof payload.model === 'string' && /^[a-z0-9._-]+$/i.test(payload.model)
    ? payload.model
    : DEFAULT_MODEL;
  const b64 = String(payload.screenshotBase64 || '').replace(/^data:image\/[a-z]+;base64,/i, '').trim();
  if (!b64) throw new Error('screenshotBase64 is required.');

  const bytes = Buffer.from(b64, 'base64');
  if (!bytes.length || bytes.length > 10 * 1024 * 1024) {
    throw new Error('Invalid screenshot image payload.');
  }

  const workDir = await mkdtemp(path.join(os.tmpdir(), 'agy-pilot-'));
  const isPng = bytes.subarray(0, 4).equals(Buffer.from([0x89, 0x50, 0x4e, 0x47]));
  const screenshotPath = path.join(workDir, isPng ? 'screen.png' : 'screen.jpg');
  const schemaPath = path.join(workDir, 'schema.json');

  try {
    await writeFile(screenshotPath, bytes);
    await writeFile(schemaPath, JSON.stringify(ACTION_SCHEMA));
    const prompt = buildStepPrompt({ ...payload, screenshotPath });
    const args = [
      '--model', model,
      '--sandbox',
      '--dangerously-skip-permissions',
      '--disable-slash-commands',
      '--output-format', 'json',
      '--json-schema', schemaPath,
      '--print-timeout', `${Math.max(30, Math.round(timeoutMs / 1000))}s`,
      '-p', prompt
    ];

    const startedAt = Date.now();
    const stdout = await new Promise((resolve, reject) => {
      const child = spawn(agyBin, args, { stdio: ['ignore', 'pipe', 'pipe'] });
      let out = '', err = '';
      const timer = setTimeout(() => {
        child.kill('SIGTERM');
        reject(new Error(`agy timed out after ${Math.round(timeoutMs / 1000)}s`));
      }, timeoutMs + 10_000);
      child.stdout.on('data', chunk => { out += chunk.toString(); });
      child.stderr.on('data', chunk => { err = (err + chunk.toString()).slice(-1000); });
      child.on('error', e => { clearTimeout(timer); reject(e); });
      child.on('close', code => {
        clearTimeout(timer);
        if (code === 0) resolve(out);
        else reject(new Error(`agy exited with code ${code}${err ? `: ${err.trim()}` : ''}`));
      });
    });

    const parsed = parseAgyOutput(stdout);
    const normalized = normalizeAction(parsed);
    return { ...normalized, model, elapsedMs: Date.now() - startedAt };
  } finally {
    await rm(workDir, { recursive: true, force: true });
  }
}

async function readJsonBody(req, maxBytes = 12 * 1024 * 1024) {
  const chunks = [];
  let len = 0;
  for await (const chunk of req) {
    len += chunk.length;
    if (len > maxBytes) throw new Error('Request body too large.');
    chunks.push(chunk);
  }
  return JSON.parse(Buffer.concat(chunks).toString('utf8'));
}

function sendJson(res, status, data) {
  res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' });
  res.end(JSON.stringify(data));
}

export function createBridgeServer({ stepRunner = runAgyStep, agyChecker = checkAgy, log = console.log } = {}) {
  return http.createServer(async (req, res) => {
    const url = new URL(req.url || '/', 'http://127.0.0.1');
    if (req.method === 'GET' && url.pathname === '/health') {
      const agyStatus = await agyChecker();
      return sendJson(res, 200, {
        ok: agyStatus.available,
        agyAvailable: agyStatus.available,
        agyVersion: agyStatus.version,
        defaultModel: DEFAULT_MODEL
      });
    }
    if (req.method === 'POST' && url.pathname === '/api/step') {
      try {
        const body = await readJsonBody(req);
        if (!body || typeof body.task !== 'string' || !body.task.trim()) {
          return sendJson(res, 400, { error: 'task is required.' });
        }
        log(`[bridge] step=${body.step || 1} pkg=${body.currentPackage || '?'} nodes=${body.uiNodes?.length || 0} model=${body.model || DEFAULT_MODEL} task=${JSON.stringify(body.task.slice(0, 80))}`);
        const decision = await stepRunner(body);
        log(`[bridge] -> ${decision.action} (${decision.x},${decision.y}) ${decision.reason} (${decision.elapsedMs || 0}ms)`);
        return sendJson(res, 200, decision);
      } catch (error) {
        const msg = error instanceof Error ? error.message : String(error);
        log(`[bridge] error: ${msg}`);
        return sendJson(res, 500, { error: msg });
      }
    }
    return sendJson(res, 404, { error: 'Not found' });
  });
}

const isMain = process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url);
if (isMain) {
  const server = createBridgeServer();
  server.listen(DEFAULT_PORT, DEFAULT_HOST, () => {
    console.log(`Agy Screen Pilot bridge listening on http://${DEFAULT_HOST}:${DEFAULT_PORT} (default model: ${DEFAULT_MODEL})`);
  });
  for (const sig of ['SIGINT', 'SIGTERM']) {
    process.on(sig, () => {
      server.close(() => process.exit(0));
      setTimeout(() => process.exit(0), 500).unref();
    });
  }
}
