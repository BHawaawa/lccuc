import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { once } from 'node:events';
import { mkdtemp, rm } from 'node:fs/promises';
import { createServer } from 'node:http';
import { connect, createServer as createTcpServer } from 'node:net';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

const serverFile = fileURLToPath(new URL('./server.mjs', import.meta.url));
const bridgeToken = randomBytes(32).toString('base64url');
const adminPassword = 'test admin password';
const viewerPassword = 'test viewer password';
const train = { id: '-734918272331199232', onRoute: true, speed: 12, mode: '时刻表', x: 50, z: 0, cars: [] };
const dimension = 'minecraft/overworld';
const dispatch = { dimension, train: train.id, platform: '30' };
const snapshot = { tracks: [{ id:'A', points: [[0, 0], [40, 4]] }, {id:'B', points: [[40, 4], [100, 10]] }], trains: [train],
  platforms: [{ id: '30', name: '乙站', x: 95, z: 10 }], routes: [] };

async function listen(server) {
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  return server.address().port;
}
async function stop(process) {
  if (!process || process.exitCode !== null || process.signalCode) return;
  const done = once(process, 'exit');
  process.kill();
  await done;
}

test('independent site enforces dispatch and account permissions', { timeout: 45000 }, async () => {
  const directory = await mkdtemp(join(tmpdir(), 'mtr-dispatch-'));
  const operations = [];
  const bridge = createServer(async (req, res) => {
    if (req.headers.authorization !== `Bearer ${bridgeToken}`) return res.writeHead(401).end();
    let raw = '';
    for await (const chunk of req) raw += chunk;
    const action = req.url.split('/').pop();
    operations.push({ action, payload: raw ? JSON.parse(raw) : null });
    const payload = raw ? JSON.parse(raw) : {};
    const profile = { acceleration: 4, speed: 10, opaque: false, color: '#ff0000' };
    const lift = { id: '11', name: '一号梯', profile, cabin: { height: 3, width: 2, depth: 2, offsetX: 0, offsetY: 0, offsetZ: 0, angle: 0, doubleSided: false } };
    const preview = { length: 70, sections: [{id:'B',from:0,to:1},{id:'A',from:.75,to:1}] };
    const data = ({ dimensions: [dimension], dispatch: payload.action === 'preview-section' ? preview : { message: '已下发' },
      shunt: payload.action === 'branches' ? [{index:1, section:'B', angle:15, remaining:25, signal:0, preview}] : {message:'已选进路'}, route: { id: '40', ...payload },
      tuning: raw ? payload : { earlyBraking: true, closedWaitMillis: 0 }, 'stop-rule': { rule: payload.rule }, lift: profile, lifts: payload.liftId ? lift : [lift] })[action] ?? snapshot;
    res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify(data));
  });
  let web;
  try {
    const bridgePort = await listen(bridge);
    const reservation = createServer();
    const port = await listen(reservation);
    await new Promise(resolve => reservation.close(resolve));
    const origin = `http://127.0.0.1:${port}`;
    const env = { ...process.env, DISPATCH_DATA_DIR: directory, DISPATCH_PORT: `${port}`, DISPATCH_BIND: '127.0.0.1',
      DISPATCH_ORIGIN: origin, DISPATCH_DIRECT: 'false', DISPATCH_BRIDGE_URL: `http://127.0.0.1:${bridgePort}/lccuc-mtr/`, LCCUC_MTR_BRIDGE_TOKEN: bridgeToken };
    const bootstrap = spawn(process.execPath, [serverFile, 'bootstrap', 'operator'], {
      env: { ...env, DISPATCH_BOOTSTRAP_PASSWORD: adminPassword }, stdio: ['ignore', 'ignore', 'inherit'],
    });
    assert.equal((await once(bootstrap, 'exit'))[0], 0);
    async function start() {
      web = spawn(process.execPath, [serverFile], { env, stdio: ['ignore', 'pipe', 'inherit'] });
      await Promise.race([once(web.stdout, 'data'), once(web, 'exit').then(() => { throw new Error('Website exited'); })]);
    }
    await start();
    function api(path, expected, options = {}) {
      const { body, session, requestOrigin = origin } = options;
      return fetch(`${origin}/api/${path}`, {
        method: body ? 'POST' : 'GET', headers: { Origin: requestOrigin, 'Content-Type': 'application/json', ...(session && { Cookie: session }) },
        body: body && JSON.stringify(body),
      }).then(response => { assert.equal(response.status, expected, path); return response; });
    }
    async function login(username, password) {
      const response = await api('login', 200, { body: { username, password } });
      const header = response.headers.get('set-cookie');
      assert.match(header, /HttpOnly; SameSite=Strict/);
      return header.split(';')[0];
    }
    const home = await fetch(origin, { redirect: 'manual' });
    assert.equal(home.headers.get('location'), '/login');
    await api('dispatch', 401, { body: dispatch });
    assert.equal(operations.length, 0);
    const admin = await login('operator', adminPassword);
    await api('accounts/create', 200, { session: admin, body: { username: 'observer', password: viewerPassword, role: 'viewer' } });
    const viewer = await login('observer', viewerPassword);
    assert.deepEqual(await (await api('dimensions', 200, { session: viewer })).json(), [dimension]);
    await api('map', 200, { session: viewer, body: { dimension } });
    for (const endpoint of ['dispatch', 'route', 'lift', 'lifts', 'stop-rule', 'tuning']) await api(endpoint, 403, { session: viewer, body: dispatch });
    await api('accounts', 403, { session: viewer });
    await api('dispatch', 200, { session: admin, body: dispatch, requestOrigin: 'https://example.com' });
    assert.equal(operations.length, 3);
    await api('dispatch', 200, { session: admin, body: dispatch });
    assert.deepEqual(operations.at(-1), { action: 'dispatch', payload: { ...dispatch, operator: 'operator' } });
    await api('tuning', 403, { session: viewer });
    assert.deepEqual(await (await api('tuning', 200, { session: admin })).json(), { earlyBraking: true, closedWaitMillis: 0 });
    const tuning = { earlyBraking: false, closedWaitMillis: 3000 };
    assert.deepEqual(await (await api('tuning', 200, { session: admin, body: tuning })).json(), tuning);
    const stream = await fetch(`${origin}/api/trains/stream?dimension=${encodeURIComponent(dimension)}`, { headers: { Cookie: viewer } });
    assert.match(stream.headers.get('content-type'), /text\/event-stream/);
    const streamReader = stream.body.getReader();
    try {
      let text = '';
      for (let chunk = 0; chunk < 4 && !text.includes(train.id); chunk++) {
        const frame = await streamReader.read();
        if (frame.done) break;
        text += Buffer.from(frame.value).toString('utf8');
      }
      assert.ok(text.includes(train.id));
      // Simulate a temporarily unavailable account table during a background push.
      const db = new DatabaseSync(join(directory, 'accounts.sqlite'));
      try {
        db.exec('ALTER TABLE accounts RENAME TO accounts_paused');
        while (!(await streamReader.read()).done) { /* drain queued frames */ }
      } finally {
        db.exec('ALTER TABLE accounts_paused RENAME TO accounts');
        db.close();
      }
      const dashboard = await fetch(origin, { headers: { Cookie: viewer }, redirect: 'manual' });
      assert.equal(dashboard.status, 200);
      await dashboard.text();
    } finally { await streamReader.cancel(); }
    await api('dispatch', 200, { session: admin, body: { dimension, train: train.id, action: 'emergency' } });
    assert.equal(operations.at(-1).payload.action, 'emergency');
    await api('accounts/delete', 409, { session: admin, body: { username: 'operator' } });
    await api('accounts/update', 409, { session: admin, body: { username: 'operator', role: 'viewer', enabled: true } });
    await api('accounts/update', 200, { session: admin, body: { username: 'observer', role: 'admin', enabled: true } });
    await api('session', 401, { session: viewer });
    const promoted = await login('observer', viewerPassword);
    await api('dispatch', 200, { session: promoted, body: dispatch });
    await api('accounts/update', 200, { session: admin, body: { username: 'observer', role: 'viewer', enabled: true, password: 'new observer password' } });
    await api('dispatch', 401, { session: promoted, body: dispatch });
    await api('login', 401, { body: { username: 'observer', password: viewerPassword } });
    const reset = await login('observer', 'new observer password');
    await api('logout', 200, { session: reset, body: {} });
    await api('session', 401, { session: reset });
    await stop(web);
    await start();
    await api('session', 401, { session: admin });
    const persisted = await login('observer', 'new observer password');
    assert.equal((await (await api('session', 200, { session: persisted })).json()).role, 'viewer');
    if (process.env.DISPATCH_TEST_PLAYWRIGHT) {
      const { chromium } = await import(process.env.DISPATCH_TEST_PLAYWRIGHT);
      const browser = await chromium.launch({ executablePath: process.env.DISPATCH_TEST_CHROMIUM });
      try {
        const errors = [];
        const page = await browser.newPage();
        page.on('pageerror', error => errors.push(error.message));
        async function signIn(username, password) {
          await page.goto(`${origin}/login`);
          await page.getByLabel('账号', { exact: true }).fill(username);
          await page.getByLabel('密码', { exact: true }).fill(password);
          await page.getByRole('button', { name: '登录' }).click();
          await page.locator('#operations').click();
          await page.getByRole('button', { name: /734918272331199232/ }).waitFor();
        }
        snapshot.trains.push(...Array.from({length:6}, (_, i) => ({...train, id:`extra-${i}`})));
        await signIn('operator', adminPassword);
        assert.equal(await page.locator('#trains button').count(), 5);
        await page.locator('#expand').click();
        assert.equal(await page.locator('#trains button').count(), 7);
        await page.locator('#train-search').fill('extra-5');
        await page.locator('#trains button').click();
        assert.match(await page.locator('#detail').innerText(), /extra-5/);
        snapshot.trains.at(-1).speed = 32;
        await page.getByText('运行中 · 0 节 · 32 km/h', {exact:true}).waitFor();
        await page.locator('#train-search').fill('');
        await page.getByRole('button', { name: /734918272331199232/ }).click();
        await page.locator('#operations').click();
        await page.locator('#map-dispatch').click();
        const canvas = page.locator('#map');
        const spot = await canvas.evaluate(c => ({x:c.clientWidth/2+24, y:c.clientHeight/2+88}));
        await canvas.hover({position:spot});
        await canvas.hover({position:{...spot,y:spot.y-40}});
        await page.getByText(/车长 70.0 m · 占用 2 段/).waitFor({timeout:4000});
        const colors = await canvas.evaluate(c => [35, 55].map(x => Array.from(c.getContext('2d').getImageData(
          c.width/2+(x-50)*8, c.height/2+x*.8, 1, 1).data).slice(0,3)));
        assert.deepEqual(colors, [[36,245,220],[36,245,220]]);
        page.once('dialog', dialog => dialog.accept());
        await Promise.all([page.waitForResponse(r => r.url().endsWith('/api/dispatch')),canvas.click({position:{...spot,y:spot.y-40}})]);
        const sent = operations.findLast(op => op.payload?.action === 'manual-dispatch');
        assert.equal(sent.payload.section,'B');
        assert.ok(!('coordinate' in sent.payload));
        train.mode = '手动调车';
        await page.locator('#shunt-branches button').waitFor({state:'attached',timeout:5000});
        await canvas.hover({position:spot});
        await canvas.hover({position:{...spot,y:spot.y-40}});
        await page.getByText(/进路 1 通过时/).waitFor({timeout:4000});
        page.once('dialog', dialog => dialog.accept());
        await Promise.all([page.waitForResponse(r => r.url().endsWith('/api/shunt')),canvas.click({position:{...spot,y:spot.y-40}})]);
        assert.equal(operations.findLast(op => op.payload?.action === 'choose').payload.section,'B');
        train.mode = '时刻表';
        await page.locator('#operations').click();
        await page.locator('#destination').selectOption('30');
        await page.getByRole('button', { name: '下发调度' }).click();
        await page.getByText('已下发', { exact: true }).waitFor();
        await Promise.all([page.waitForResponse(response => response.url().endsWith('/api/dispatch')),
          page.locator('#quick-hold').click()]);
        assert.deepEqual(await page.locator('#route-platform option').evaluateAll(options => options.map(option => option.value)), ['30']);
        await page.locator('#route-name').fill('试验线路');
        await page.getByRole('button', { name: '添加停站' }).click();
        await page.getByRole('button', { name: '保存站序' }).click();
        await page.getByText(/已保存线路/).waitFor();
        await page.getByText('独立停站规则', { exact: true }).click();
        await page.locator('#stop-dwell').fill('10000');
        await page.getByRole('button', { name: '保存规则' }).click();
        await page.getByText('已更新停站规则', { exact: true }).waitFor();
        await page.getByText('电梯设置', { exact: true }).click();
        await page.locator('#lift-id').selectOption('11');
        await page.locator('[data-cabin="width"]').fill('4');
        await page.getByRole('button', { name: '保存电梯设置' }).click();
        await page.getByText('电梯设置已保存', { exact: true }).waitFor();
        await page.getByRole('link', { name: '账号管理' }).click();
        const create = page.locator('#create-account');
        await create.getByLabel('账号', { exact: true }).fill('new-viewer');
        await create.getByLabel('初始密码').fill(viewerPassword);
        await create.getByRole('button', { name: '创建账号' }).click();
        await page.getByRole('heading', { name: 'new-viewer' }).waitFor();
        await page.getByRole('link', { name: '返回地图' }).click();
        await page.getByRole('button', { name: '退出' }).click();
        await page.waitForURL(`${origin}/login`);
        await signIn('new-viewer', viewerPassword);
        assert.equal(await page.locator('#dispatch').isVisible(), false);
        assert.equal(await page.locator('#accounts-link').isVisible(), false);
        assert.deepEqual(errors, []);
      } finally { await browser.close(); }
    }
  } finally {
    await stop(web);
    await new Promise(resolve => bridge.close(resolve));
    await rm(directory, { recursive: true, force: true });
  }
});


test('public HTTP origin supports login through a TCP port mapping', { timeout: 15000 }, async () => {
  const directory = await mkdtemp(join(tmpdir(), 'mtr-dispatch-tcp-'));
  const reservation = createServer();
  const port = await listen(reservation);
  await new Promise(resolve => reservation.close(resolve));
  const forwarder = createTcpServer(client => {
    const upstream = connect(port, '127.0.0.1');
    client.on('error', () => upstream.destroy());
    upstream.on('error', () => client.destroy());
    client.pipe(upstream).pipe(client);
  });
  let web;
  try {
    const publicPort = await listen(forwarder);
    const origin = `http://203.0.113.10:${publicPort}`;
    const env = { ...process.env, DISPATCH_DATA_DIR: directory, DISPATCH_PORT: `${port}`, DISPATCH_BIND: '0.0.0.0',
      DISPATCH_ORIGIN: origin, DISPATCH_DIRECT: 'false', DISPATCH_TLS_CERT: '', DISPATCH_TLS_KEY: '', LCCUC_MTR_BRIDGE_TOKEN: bridgeToken };
    const bootstrap = spawn(process.execPath, [serverFile, 'bootstrap', 'operator'], {
      env: { ...env, DISPATCH_BOOTSTRAP_PASSWORD: adminPassword }, stdio: ['ignore', 'ignore', 'inherit'],
    });
    assert.equal((await once(bootstrap, 'exit'))[0], 0);
    web = spawn(process.execPath, [serverFile], { env, stdio: ['ignore', 'pipe', 'inherit'] });
    await Promise.race([once(web.stdout, 'data'), once(web, 'exit').then(() => { throw new Error('Website exited'); })]);
    const url = `http://127.0.0.1:${publicPort}`;
    const headers = { Host: new URL(origin).host, Connection: 'close' };
    const page = await fetch(`${url}/login`, { headers });
    assert.equal(page.status, 200);
    await page.text();
    function login(requestOrigin, target = url) {
      return fetch(`${target}/api/login`, {
        method: 'POST', headers: { ...headers, Origin: requestOrigin, 'Content-Type': 'application/json' },
        body: JSON.stringify({ username: 'operator', password: adminPassword }),
      });
    }
    const mismatch = await login(`http://203.0.113.10:${port}`);
    assert.equal(mismatch.status, 200);
    await mismatch.text();
    const localOrigin = `http://127.0.0.1:${port}`;
    const localLogin = await login(localOrigin, localOrigin);
    assert.equal(localLogin.status, 200);
    await localLogin.text();
    const wrongPort = await login(localOrigin);
    assert.equal(wrongPort.status, 200);
    await wrongPort.text();
    const loggedIn = await login(origin);
    assert.equal(loggedIn.status, 200);
    const cookie = loggedIn.headers.get('set-cookie');
    assert.match(cookie, /^mtr_dispatch=.*; HttpOnly; SameSite=Strict/);
    assert.doesNotMatch(cookie, /; Secure/i);
    await loggedIn.text();
    const home = await fetch(url, { headers: { ...headers, Cookie: cookie.split(';')[0] }, redirect: 'manual' });
    assert.equal(home.status, 200);
    await home.text();
  } finally {
    await stop(web);
    await new Promise(resolve => forwarder.close(resolve));
    await rm(directory, { recursive: true, force: true });
  }
});
