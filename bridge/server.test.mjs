import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createBridgeServer, normalizeAction, parseAgyOutput, buildStepPrompt } from './server.mjs';

test('normalizeAction clamps coordinates and validates actions', () => {
  const tap = normalizeAction({ action: 'tap', x: 1500, y: -20, reason: 'Click YouTube' });
  assert.equal(tap.action, 'tap');
  assert.equal(tap.x, 1000);
  assert.equal(tap.y, 0);
  assert.equal(tap.reason, 'Click YouTube');

  const unknown = normalizeAction({ action: 'hack_phone', x: 500, y: 500 });
  assert.equal(unknown.action, 'ask_user');
});

test('parseAgyOutput extracts structured_output JSON', () => {
  const out = parseAgyOutput(JSON.stringify({
    status: 'SUCCESS',
    structured_output: {
      action: 'swipe', x: 500, y: 800, x2: 500, y2: 200,
      durationMs: 300, text: '', packageName: '', reason: 'Open app drawer'
    }
  }));
  assert.equal(out.action, 'swipe');
  assert.equal(out.y2, 200);
});

test('buildStepPrompt includes normalized nodes and screenshot path', () => {
  const prompt = buildStepPrompt({
    task: 'Open YouTube',
    step: 2,
    screenWidth: 1080,
    screenHeight: 2400,
    currentPackage: 'com.android.launcher',
    screenshotPath: '/tmp/screen.jpg',
    uiNodes: [{ id: 1, text: 'YouTube', desc: '', clickable: true, editable: false, cx: 740, cy: 420 }],
    history: [{ step: 1, action: 'home', reason: 'Go home', ok: true }]
  });
  assert.match(prompt, /Open YouTube/);
  assert.match(prompt, /"YouTube"/);
  assert.match(prompt, /\/tmp\/screen\.jpg/);
});

test('bridge server handles /health and /api/step', async t => {
  const server = createBridgeServer({
    agyChecker: async () => ({ available: true, version: '1.0.0' }),
    stepRunner: async body => normalizeAction({
      action: 'tap', x: 740, y: 420, reason: `Tap for ${body.task}`
    }),
    log: () => {}
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => server.close());
  const { port } = server.address();

  const hRes = await fetch(`http://127.0.0.1:${port}/health`);
  assert.equal(hRes.status, 200);
  const health = await hRes.json();
  assert.equal(health.ok, true);

  const sRes = await fetch(`http://127.0.0.1:${port}/api/step`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      task: 'Open YouTube',
      step: 1,
      screenshotBase64: Buffer.from([0xff, 0xd8, 0xff, 0xd9]).toString('base64')
    })
  });
  assert.equal(sRes.status, 200);
  const step = await sRes.json();
  assert.equal(step.action, 'tap');
  assert.equal(step.x, 740);
  assert.equal(step.y, 420);
});
