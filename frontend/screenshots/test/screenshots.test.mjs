import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import {
  copyFileSync,
  cpSync,
  mkdtempSync,
  existsSync,
  mkdirSync,
  readFileSync,
  renameSync,
  rmSync,
  statSync,
  writeFileSync,
} from 'node:fs';
import { createConnection, createServer } from 'node:net';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { afterEach, beforeEach, describe, it } from 'node:test';
import pixelmatch from 'pixelmatch';
import { PNG } from 'pngjs';

const root = join(dirname(fileURLToPath(import.meta.url)), '../../..');
const target = join(root, 'docs/screenshots/shell-home.png');
const backup = `${target}.testbak`;
const TIMEOUT = 120_000;

function run(env = {}) {
  return spawnSync('pnpm', ['-C', 'frontend', 'screenshots'], {
    cwd: root,
    env: { ...process.env, ...env },
    encoding: 'utf8',
    timeout: TIMEOUT,
  });
}

const readPng = (file) => PNG.sync.read(readFileSync(file));

describe('ui-screenshots', () => {
  beforeEach(() => {
    mkdirSync(dirname(target), { recursive: true });
    if (existsSync(target)) renameSync(target, backup);
  });
  afterEach(() => {
    rmSync(target, { force: true });
    if (existsSync(backup)) renameSync(backup, target);
  });

  it('Regenerate shell screenshot', { timeout: TIMEOUT + 10_000 }, () => {
    const start = Date.now();
    const r = run();
    assert.equal(r.status, 0, r.stdout + r.stderr);
    assert.ok(existsSync(target), 'shell-home.png missing');
    assert.ok(statSync(target).mtimeMs >= start, 'png not rewritten');
    const png = readPng(target);
    assert.equal(png.width, 1440);
    assert.equal(png.height, 900);
  });

  it('Re-run without changes', { timeout: 2 * TIMEOUT + 10_000 }, () => {
    const first = run();
    assert.equal(first.status, 0, first.stdout + first.stderr);
    assert.ok(existsSync(target), 'shell-home.png missing after first run');
    const copy = `${target}.first`;
    copyFileSync(target, copy);
    try {
      const second = run();
      assert.equal(second.status, 0, second.stdout + second.stderr);
      const a = readPng(copy);
      const b = readPng(target);
      assert.equal(a.width, b.width);
      assert.equal(a.height, b.height);
      assert.equal(pixelmatch(a.data, b.data, null, a.width, a.height, { threshold: 0 }), 0);
    } finally {
      rmSync(copy, { force: true });
    }
  });

  it('Screen fails to load', { timeout: TIMEOUT + 10_000 }, () => {
    const sentinel = PNG.sync.write(new PNG({ width: 2, height: 2 }));
    writeFileSync(target, sentinel);
    const r = run({ SCREENSHOT_BASE_URL: 'http://127.0.0.1:9' });
    assert.notEqual(r.status, 0, 'expected non-zero exit');
    assert.deepEqual(readFileSync(target), sentinel);
  });
});

const fleetTargets = ['fleet-list.png', 'fleet-detail.png'].map((n) =>
  join(root, 'docs/screenshots', n),
);

const portOpen = (port) =>
  new Promise((resolve) => {
    const s = createConnection({ port, host: '127.0.0.1' });
    s.once('connect', () => (s.destroy(), resolve(true)));
    s.once('error', () => resolve(false));
  });

describe('ui-screenshots fleet', () => {
  beforeEach(() => {
    for (const t of fleetTargets) {
      mkdirSync(dirname(t), { recursive: true });
      if (existsSync(t)) renameSync(t, `${t}.testbak`);
    }
  });
  afterEach(() => {
    for (const t of fleetTargets) {
      rmSync(t, { force: true });
      if (existsSync(`${t}.testbak`)) renameSync(`${t}.testbak`, t);
    }
  });

  it('Fleet screenshots', { timeout: 2 * TIMEOUT + 10_000 }, async () => {
    assert.equal(
      await portOpen(8080),
      false,
      'precondition failed: something listens on gateway port 8080; stop the backend, the scenario requires none',
    );
    const first = run();
    assert.equal(first.status, 0, first.stdout + first.stderr);
    const copies = fleetTargets.map((t) => {
      assert.ok(existsSync(t), `${t} missing`);
      const png = readPng(t);
      assert.equal(png.width, 1440);
      assert.equal(png.height, 900);
      const c = `${t}.first`;
      copyFileSync(t, c);
      return c;
    });
    try {
      const second = run();
      assert.equal(second.status, 0, second.stdout + second.stderr);
      fleetTargets.forEach((t, i) => {
        const a = readPng(copies[i]);
        const b = readPng(t);
        assert.equal(a.width, b.width);
        assert.equal(a.height, b.height);
        assert.equal(pixelmatch(a.data, b.data, null, a.width, a.height, { threshold: 0 }), 0, t);
      });
    } finally {
      copies.forEach((c) => rmSync(c, { force: true }));
    }
  });
});

const customerTargets = ['customers-list.png', 'application-detail.png'].map((n) =>
  join(root, 'docs/screenshots', n),
);

describe('ui-screenshots customers', () => {
  beforeEach(() => {
    for (const t of customerTargets) {
      mkdirSync(dirname(t), { recursive: true });
      if (existsSync(t)) renameSync(t, `${t}.testbak`);
    }
  });
  afterEach(() => {
    for (const t of customerTargets) {
      rmSync(t, { force: true });
      if (existsSync(`${t}.testbak`)) renameSync(`${t}.testbak`, t);
    }
  });

  it('Customer screenshots', { timeout: 2 * TIMEOUT + 10_000 }, async () => {
    assert.equal(
      await portOpen(8080),
      false,
      'precondition failed: something listens on gateway port 8080; stop the backend, the scenario requires none',
    );
    const start = Date.now();
    const first = run();
    assert.equal(first.status, 0, first.stdout + first.stderr);
    const copies = customerTargets.map((t) => {
      assert.ok(existsSync(t), `${t} missing`);
      assert.ok(statSync(t).mtimeMs >= start, `${t} not rewritten`);
      const png = readPng(t);
      assert.equal(png.width, 1440);
      assert.equal(png.height, 900);
      const c = `${t}.first`;
      copyFileSync(t, c);
      return c;
    });
    try {
      const second = run();
      assert.equal(second.status, 0, second.stdout + second.stderr);
      customerTargets.forEach((t, i) => {
        const a = readPng(copies[i]);
        const b = readPng(t);
        assert.equal(a.width, b.width);
        assert.equal(a.height, b.height);
        assert.equal(pixelmatch(a.data, b.data, null, a.width, a.height, { threshold: 0 }), 0, t);
      });
    } finally {
      copies.forEach((c) => rmSync(c, { force: true }));
    }
  });
});

const contractTargets = ['contract-detail.png', 'calculator.png'].map((n) =>
  join(root, 'docs/screenshots', n),
);

describe('ui-screenshots contracts', () => {
  beforeEach(() => {
    for (const t of contractTargets) {
      mkdirSync(dirname(t), { recursive: true });
      if (existsSync(t)) renameSync(t, `${t}.testbak`);
    }
  });
  afterEach(() => {
    for (const t of contractTargets) {
      rmSync(t, { force: true });
      if (existsSync(`${t}.testbak`)) renameSync(`${t}.testbak`, t);
    }
  });

  it('Contract screenshots', { timeout: 2 * TIMEOUT + 10_000 }, async () => {
    assert.equal(
      await portOpen(8080),
      false,
      'precondition failed: something listens on gateway port 8080; stop the backend, the scenario requires none',
    );
    const start = Date.now();
    const first = run();
    assert.equal(first.status, 0, first.stdout + first.stderr);
    const copies = contractTargets.map((t) => {
      assert.ok(existsSync(t), `${t} missing`);
      assert.ok(statSync(t).mtimeMs >= start, `${t} not rewritten`);
      const png = readPng(t);
      assert.equal(png.width, 1440);
      assert.equal(png.height, 900);
      const c = `${t}.first`;
      copyFileSync(t, c);
      return c;
    });
    try {
      const second = run();
      assert.equal(second.status, 0, second.stdout + second.stderr);
      contractTargets.forEach((t, i) => {
        const a = readPng(copies[i]);
        const b = readPng(t);
        assert.equal(a.width, b.width);
        assert.equal(a.height, b.height);
        assert.equal(pixelmatch(a.data, b.data, null, a.width, a.height, { threshold: 0 }), 0, t);
      });
    } finally {
      copies.forEach((c) => rmSync(c, { force: true }));
    }
  });
});

const billingTargets = ['billing-list.png', 'invoice-overdue.png', 'invoice-final.png'].map((n) =>
  join(root, 'docs/screenshots', n),
);

describe('ui-screenshots billing', () => {
  beforeEach(() => {
    for (const t of billingTargets) {
      mkdirSync(dirname(t), { recursive: true });
      if (existsSync(t)) renameSync(t, `${t}.testbak`);
    }
  });
  afterEach(() => {
    for (const t of billingTargets) {
      rmSync(t, { force: true });
      if (existsSync(`${t}.testbak`)) renameSync(`${t}.testbak`, t);
    }
  });

  it('Billing screenshots', { timeout: 2 * TIMEOUT + 10_000 }, async () => {
    assert.equal(
      await portOpen(8080),
      false,
      'precondition failed: something listens on gateway port 8080; stop the backend, the scenario requires none',
    );
    const start = Date.now();
    const first = run();
    assert.equal(first.status, 0, first.stdout + first.stderr);
    for (const t of billingTargets) {
      assert.ok(existsSync(t), `${t} missing`);
      assert.ok(statSync(t).mtimeMs >= start, `${t} not rewritten`);
      const png = readPng(t);
      assert.equal(png.width, 1440);
      assert.equal(png.height, 900);
    }
  });

  it('Billing screenshots are repeatable', { timeout: 2 * TIMEOUT + 10_000 }, () => {
    const first = run();
    assert.equal(first.status, 0, first.stdout + first.stderr);
    const copies = billingTargets.map((t) => {
      assert.ok(existsSync(t), `${t} missing after first run`);
      const c = `${t}.first`;
      copyFileSync(t, c);
      return c;
    });
    try {
      const second = run();
      assert.equal(second.status, 0, second.stdout + second.stderr);
      billingTargets.forEach((t, i) => {
        const a = readPng(copies[i]);
        const b = readPng(t);
        assert.equal(a.width, b.width);
        assert.equal(a.height, b.height);
        assert.equal(pixelmatch(a.data, b.data, null, a.width, a.height, { threshold: 0 }), 0, t);
      });
    } finally {
      copies.forEach((c) => rmSync(c, { force: true }));
    }
  });

  it('Billing remote port busy', { timeout: TIMEOUT + 10_000 }, async () => {
    const sentinel = PNG.sync.write(new PNG({ width: 2, height: 2 }));
    for (const t of billingTargets) writeFileSync(t, sentinel);
    const blocker = createServer();
    await new Promise((resolve, reject) => {
      blocker.once('error', reject);
      blocker.listen(3004, '127.0.0.1', resolve);
    });
    try {
      const env = { ...process.env };
      delete env.SCREENSHOT_BASE_URL;
      const r = spawnSync('pnpm', ['-C', 'frontend', 'screenshots'], {
        cwd: root,
        env,
        encoding: 'utf8',
        timeout: TIMEOUT,
      });
      assert.notEqual(r.status, 0, 'expected non-zero exit');
      assert.match(r.stdout + r.stderr, /3004/, 'output does not name port 3004');
      for (const t of billingTargets)
        assert.deepEqual(readFileSync(t), sentinel, `${t} overwritten`);
    } finally {
      await new Promise((resolve) => blocker.close(resolve));
    }
  });
});

const allTargets = [
  'shell-home.png',
  'fleet-list.png',
  'fleet-detail.png',
  'customers-list.png',
  'application-detail.png',
  'contract-detail.png',
  'calculator.png',
  'billing-list.png',
  'invoice-overdue.png',
  'invoice-final.png',
  'swap-dialog.png',
  'contract-swaps.png',
  'invoice-swap.png',
  'contract-buyout-dialog.png',
  'invoice-buyout.png',
].map((n) => join(root, 'docs/screenshots', n));

describe('ui-screenshots signed-in user', () => {
  beforeEach(() => {
    for (const t of allTargets) {
      mkdirSync(dirname(t), { recursive: true });
      if (existsSync(t)) renameSync(t, `${t}.testbak`);
    }
  });
  afterEach(() => {
    for (const t of allTargets) {
      rmSync(t, { force: true });
      if (existsSync(`${t}.testbak`)) renameSync(`${t}.testbak`, t);
    }
  });

  it('Signed-in header', { timeout: TIMEOUT + 10_000 }, () => {
    const r = run();
    assert.equal(r.status, 0, r.stdout + r.stderr);
    for (const t of allTargets) {
      assert.ok(existsSync(t), `${t} missing`);
      const { width, data } = readPng(t);
      // Header bar spans y 16..75; the "erp-lab" brand sits at the left, so look right of x=300.
      // A signed-out header is empty there; the user name ("Fleet Manager") draws text pixels.
      const px = (x, y) => (y * width + x) * 4;
      const bg = px(310, 45);
      let text = 0;
      for (let y = 24; y < 68; y++) {
        for (let x = 310; x < 1400; x++) {
          const i = px(x, y);
          const d =
            Math.abs(data[i] - data[bg]) +
            Math.abs(data[i + 1] - data[bg + 1]) +
            Math.abs(data[i + 2] - data[bg + 2]);
          if (d > 90) text++;
        }
      }
      assert.ok(text > 50, `${t}: no user name drawn in the header (${text} text pixels)`);
    }
  });
});

const swapNames = ['swap-dialog.png', 'contract-swaps.png', 'invoice-swap.png'];
const phoneName = 'payment-sheet-phone.png';
const swapPhoneTargets = [...swapNames, phoneName].map((n) => join(root, 'docs/screenshots', n));
const swapTargets = swapPhoneTargets.slice(0, 3);
const phoneTarget = swapPhoneTargets[3];

function sameImage(a, b, label) {
  assert.equal(a.width, b.width, label);
  assert.equal(a.height, b.height, label);
  assert.equal(pixelmatch(a.data, b.data, null, a.width, a.height, { threshold: 0 }), 0, label);
}

describe('ui-screenshots swap and phone', () => {
  const temps = [];
  beforeEach(() => {
    for (const t of swapPhoneTargets) {
      mkdirSync(dirname(t), { recursive: true });
      if (existsSync(t)) renameSync(t, `${t}.testbak`);
    }
  });
  afterEach(() => {
    for (const t of swapPhoneTargets) {
      rmSync(t, { force: true });
      rmSync(`${t}.first`, { force: true });
      if (existsSync(`${t}.testbak`)) renameSync(`${t}.testbak`, t);
    }
    for (const d of temps.splice(0)) rmSync(d, { recursive: true, force: true });
  });

  const sharedCopy = () => {
    const dir = mkdtempSync(join(tmpdir(), 'shared-fixtures-'));
    temps.push(dir);
    cpSync(join(root, 'frontend/fixtures'), dir, { recursive: true });
    return dir;
  };

  it('Swap screenshots', { timeout: TIMEOUT + 10_000 }, async () => {
    assert.equal(
      await portOpen(8080),
      false,
      'precondition failed: something listens on gateway port 8080; stop the backend, the scenario requires none',
    );
    const start = Date.now();
    const r = run();
    assert.equal(r.status, 0, r.stdout + r.stderr);
    for (const t of swapTargets) {
      assert.ok(existsSync(t), `${t} missing`);
      assert.ok(statSync(t).mtimeMs >= start, `${t} not rewritten`);
      const png = readPng(t);
      assert.equal(png.width, 1440, t);
      assert.equal(png.height, 900, t);
    }
  });

  it('Phone sheet screenshot', { timeout: TIMEOUT + 10_000 }, async () => {
    assert.equal(
      await portOpen(8080),
      false,
      'precondition failed: something listens on gateway port 8080; stop the backend, the scenario requires none',
    );
    const start = Date.now();
    const r = run();
    assert.equal(r.status, 0, r.stdout + r.stderr);
    assert.ok(existsSync(phoneTarget), `${phoneTarget} missing`);
    assert.ok(statSync(phoneTarget).mtimeMs >= start, `${phoneTarget} not rewritten`);
    const png = readPng(phoneTarget);
    assert.equal(png.width, 390);
    assert.equal(png.height, 844);
  });

  it(
    'Swap screenshots are repeatable and Phone sheet screenshot is repeatable',
    { timeout: 2 * TIMEOUT + 10_000 },
    () => {
      const first = run();
      assert.equal(first.status, 0, first.stdout + first.stderr);
      for (const t of swapPhoneTargets) {
        assert.ok(existsSync(t), `${t} missing after first run`);
        copyFileSync(t, `${t}.first`);
      }
      const second = run();
      assert.equal(second.status, 0, second.stdout + second.stderr);
      for (const t of swapPhoneTargets) sameImage(readPng(`${t}.first`), readPng(t), t);
    },
  );

  it('Swap invoice row matches its detail fixture', () => {
    const rows = JSON.parse(
      readFileSync(join(root, 'frontend/screenshots/fixtures/billing.json'), 'utf8'),
    );
    const swaps = [];
    (function walk(v) {
      if (Array.isArray(v)) v.forEach(walk);
      else if (v && typeof v === 'object') {
        if (v.kind === 'SWAP') swaps.push(v);
        Object.values(v).forEach(walk);
      }
    })(rows);
    assert.equal(swaps.length, 1, 'expected exactly one SWAP row');
    const detail = JSON.parse(
      readFileSync(join(root, 'frontend/fixtures/invoice-swap.json'), 'utf8'),
    );
    assert.equal(swaps[0].id, detail.id);
  });

  it('Shared fixtures from another folder', { timeout: 2 * TIMEOUT + 10_000 }, () => {
    const normal = run();
    assert.equal(normal.status, 0, normal.stdout + normal.stderr);
    const keep = ['swap-dialog.png', 'invoice-swap.png'].map((n) =>
      join(root, 'docs/screenshots', n),
    );
    for (const t of keep) {
      assert.ok(existsSync(t), `${t} missing after normal run`);
      copyFileSync(t, `${t}.first`);
    }
    const dir = sharedCopy();
    const r = run({ SCREENSHOT_SHARED_FIXTURES: dir });
    assert.equal(r.status, 0, r.stdout + r.stderr);
    for (const t of keep) sameImage(readPng(`${t}.first`), readPng(t), t);
  });

  it('Replacement missing from the fixture', { timeout: TIMEOUT + 10_000 }, () => {
    const dir = sharedCopy();
    const file = join(dir, 'vehicle-swap.json');
    const swap = JSON.parse(readFileSync(file, 'utf8'));
    swap.newVehicleId = '00000000-0000-4000-8000-000000000000';
    writeFileSync(file, JSON.stringify(swap, null, 2));
    const sentinel = PNG.sync.write(new PNG({ width: 2, height: 2 }));
    const dialog = join(root, 'docs/screenshots/swap-dialog.png');
    writeFileSync(dialog, sentinel);
    const r = run({ SCREENSHOT_SHARED_FIXTURES: dir });
    assert.notEqual(r.status, 0, 'expected non-zero exit');
    assert.deepEqual(readFileSync(dialog), sentinel, 'swap-dialog.png overwritten');
  });
});

const buyoutTargets = ['contract-buyout-dialog.png', 'invoice-buyout.png'].map((n) =>
  join(root, 'docs/screenshots', n),
);

describe('ui-screenshots buyout', () => {
  beforeEach(() => {
    for (const t of buyoutTargets) {
      mkdirSync(dirname(t), { recursive: true });
      if (existsSync(t)) renameSync(t, `${t}.testbak`);
    }
  });
  afterEach(() => {
    for (const t of buyoutTargets) {
      rmSync(t, { force: true });
      rmSync(`${t}.first`, { force: true });
      if (existsSync(`${t}.testbak`)) renameSync(`${t}.testbak`, t);
    }
  });

  it('Buyout screenshots', { timeout: TIMEOUT + 10_000 }, async () => {
    assert.equal(
      await portOpen(8080),
      false,
      'precondition failed: something listens on gateway port 8080; stop the backend, the scenario requires none',
    );
    const start = Date.now();
    const r = run();
    assert.equal(r.status, 0, r.stdout + r.stderr);
    for (const t of buyoutTargets) {
      assert.ok(existsSync(t), `${t} missing`);
      assert.ok(statSync(t).mtimeMs >= start, `${t} not rewritten`);
      const png = readPng(t);
      assert.equal(png.width, 1440, t);
      assert.equal(png.height, 900, t);
    }
  });

  it('Buyout screenshots are repeatable', { timeout: 2 * TIMEOUT + 10_000 }, () => {
    const first = run();
    assert.equal(first.status, 0, first.stdout + first.stderr);
    for (const t of buyoutTargets) {
      assert.ok(existsSync(t), `${t} missing after first run`);
      copyFileSync(t, `${t}.first`);
    }
    const second = run();
    assert.equal(second.status, 0, second.stdout + second.stderr);
    for (const t of buyoutTargets) sameImage(readPng(`${t}.first`), readPng(t), t);
  });
});
