import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { spawn } from 'node:child_process';
import { promises as fs } from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';

const serviceRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const pause = ms => new Promise(resolve => setTimeout(resolve, ms));
const audioTest = process.env.LCCUC_TEST_AUDIO === '1';

test('real Chromium: authorization, shared input, tabs, cookies and restart recovery', { timeout: 150000 }, async () => {
  const directory = await fs.mkdtemp(path.join(os.tmpdir(), 'lccuc-browser-test-'));
  const cookieHeaders = [];
  let child;
  let processLog = '';
  const fixture = http.createServer((req, res) => {
    cookieHeaders.push(req.headers.cookie || '');
    if (req.url === '/clip.webm') {
      res.writeHead(200, { 'Content-Type': 'video/webm' });
      return fs.readFile(path.join(directory, 'clip.webm')).then(bytes => res.end(bytes));
    }
    res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Set-Cookie': 'lccuc_cookie=retained; Max-Age=86400; Path=/; SameSite=Lax' });
    res.end(`<!doctype html><html><meta charset="utf-8"><title>初始页面</title>
      <style>body{margin:0;background:#123;color:white;font:20px sans-serif}input{position:absolute;left:20px;top:20px;width:300px;height:30px}button{position:absolute;left:20px;top:70px;width:200px;height:40px}video{position:absolute;left:20px;top:150px;width:320px;height:180px}</style>
      <input name="note" id="note"><button id="button">开始播放</button>
      <video id="video" src="/clip.webm" ${audioTest ? '' : 'muted'} loop></video>
      <script>
      if(sessionStorage.getItem('lccuc_session')==='retained')document.title='会话恢复';
      sessionStorage.setItem('lccuc_session','retained');
      localStorage.setItem('lccuc_local','retained');
      const dbRequest=indexedDB.open('lccuc_test',1);dbRequest.onupgradeneeded=()=>dbRequest.result.createObjectStore('data');
      dbRequest.onsuccess=()=>dbRequest.result.transaction('data','readwrite').objectStore('data').put('retained','key');
      note.oninput=()=>document.title='输入:'+note.value;
      button.onclick=()=>{video.currentTime=2;video.play();document.title='播放中';};
      let releases=0;addEventListener('mouseup',e=>{if(e.button===2)document.title='right-release:'+ ++releases;});
      addEventListener('keydown',e=>{if(e.key==='PageDown')document.title='下一页';if(e.key==='PageUp')document.title='上一页';});
      </script></html>`);
  });
  await new Promise(resolve => fixture.listen(0, '127.0.0.1', resolve));
  const fixtureUrl = `http://127.0.0.1:${fixture.address().port}`;
  const freePort = http.createServer();
  await new Promise(resolve => freePort.listen(0, '127.0.0.1', resolve));
  const port = freePort.address().port;
  await new Promise(resolve => freePort.close(resolve));
  const endpoint = `http://127.0.0.1:${port}`;
  const token = 'lccuc-test-authorization-token-1234567890';
  const id = '11111111-2222-4333-8444-555555555555';
  const configPath = path.join(directory, 'config.json');
  await fs.writeFile(configPath, JSON.stringify({ endpoint, token, width: 640, height: 360,
    allowPrivateNetworks: true, maxTabs: 3, advanceMediaOnRestart: true, audioEnabled: audioTest }));

  async function api(route, value, auth = token, extraHeaders = {}) {
    const response = await fetch(endpoint + route, { headers: { Authorization: `Bearer ${auth}`, 'Content-Type': 'application/json', ...extraHeaders },
      method: value === undefined ? 'GET' : 'POST', body: value === undefined ? undefined : JSON.stringify(value) });
    return response;
  }
  async function action(value) {
    const response = await api(`/session/${id}/action`, value);
    const body = await response.json();
    assert.equal(response.status, 200, JSON.stringify(body));
    return body;
  }
  async function start() {
    child = spawn(process.execPath, ['server.mjs', '--config', configPath], { cwd: serviceRoot, windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] });
    child.stdout.on('data', bytes => { processLog += bytes; });
    child.stderr.on('data', bytes => { processLog += bytes; });
    for (let attempt = 0; attempt < 100; attempt++) {
      try { if ((await api('/health')).ok) return; } catch {}
      if (child.exitCode !== null) throw new Error(processLog);
      await pause(200);
    }
    throw new Error('Service did not start: ' + processLog);
  }
  async function stop() {
    if (!child || child.exitCode !== null) return;
    child.kill('SIGTERM');
    await new Promise(resolve => child.once('exit', resolve));
  }
  try {
    // Generate a portable WebM fixture using real Chromium's canvas recorder.
    const browser = await chromium.launch({ channel: 'chromium', headless: true });
    const page = await browser.newPage();
    const recording = await page.evaluate(async () => {
      const canvas = document.createElement('canvas'); canvas.width=160;canvas.height=90;
      const context=canvas.getContext('2d'); const stream=canvas.captureStream(10);
      const audio=new AudioContext(); await audio.resume();
      const oscillator=audio.createOscillator(); oscillator.frequency.value=440;
      const destination=audio.createMediaStreamDestination(); oscillator.connect(destination); oscillator.start();
      stream.addTrack(destination.stream.getAudioTracks()[0]);
      const recorder=new MediaRecorder(stream,{mimeType:'video/webm;codecs=vp8,opus'}); const chunks=[];
      recorder.ondataavailable=e=>chunks.push(e.data); const done=new Promise(resolve=>recorder.onstop=resolve);
      recorder.start();
      for(let i=0;i<40;i++){context.fillStyle=i%2?'#f80':'#08f';context.fillRect(0,0,160,90);await new Promise(resolve=>setTimeout(resolve,100));}
      recorder.stop();await done; oscillator.stop(); await audio.close();
      return [...new Uint8Array(await new Blob(chunks).arrayBuffer())];
    });
    await fs.writeFile(path.join(directory, 'clip.webm'), Buffer.from(recording));
    await browser.close();
    await start();
    assert.equal((await api('/health', undefined, 'wrong')).status, 401);
    const unusedId = '11111111-2222-4333-8444-555555555557';
    assert.equal((await api(`/session/${unusedId}/archive`, {})).status, 200);
    assert.equal((await (await api('/health')).json()).sessions, 0, 'archiving an unused processor must not start Chromium');
    assert.equal((await api(`/session/${id}/state`)).status, 200);
    // Verify the actual encoded image, rather than only checking the blank URL.
    const inspector = await chromium.launch({ channel: 'chromium', headless: true });
    try {
      const decoder = await inspector.newPage();
      async function assertBlack() {
        const response = await api(`/session/${id}/frame`);
        const jpeg = Buffer.from(await response.arrayBuffer());
        const peak = await decoder.evaluate(async data => {
          const image = new Image(); image.src = 'data:image/jpeg;base64,' + data; await image.decode();
          const canvas = document.createElement('canvas'); canvas.width = image.width; canvas.height = image.height;
          const ctx = canvas.getContext('2d'); ctx.drawImage(image, 0, 0);
          const pixels = ctx.getImageData(0, 0, canvas.width, canvas.height).data;
          let peak = 0; for (let i = 0; i < pixels.length; i++) if (i % 4 !== 3) peak = Math.max(peak, pixels[i]);
          return peak;
        }, jpeg.toString('base64'));
        assert.ok(peak <= 2, `Unconfigured/cleared screen must be black, peak=${peak}`);
      }
      await assertBlack();
      const frameRoute = `/session/${id}/frame`;
      const staticFrame = await api(frameRoute);
      const etag = staticFrame.headers.get('etag');
      assert.ok(etag, 'JPEG responses must include a frame validator');
      await staticFrame.arrayBuffer();
      const unchanged = await api(frameRoute, undefined, token, { 'If-None-Match': etag });
      assert.equal(unchanged.status, 304, 'An unchanged screen must reuse the cached JPEG');
      assert.equal((await unchanged.arrayBuffer()).byteLength, 0);
      await action({ type: 'navigate', url: fixtureUrl });
      const changedFrame = await api(frameRoute, undefined, token, { 'If-None-Match': etag });
      assert.equal(changedFrame.status, 200, 'A changed screen must return a new JPEG');
      assert.notEqual(changedFrame.headers.get('etag'), etag);
      await changedFrame.arrayBuffer();
      const beforeRelease = (await action({ type: 'release' })).tabs[0].title;
      assert.equal((await action({ type: 'up', x: .9, y: .9, button: 1 })).tabs[0].title, beforeRelease,
        'unmatched releases on GUI exit must not synthesize a right click');
      await action({ type: 'navigate', url: 'about:blank' });
      await assertBlack();
      const cleared = JSON.parse(await fs.readFile(path.join(directory, 'profiles', id, 'session.json'), 'utf8'));
      assert.equal(cleared.tabs[cleared.active].url, 'about:blank', 'save must persist before acknowledging');
    } finally { await inspector.close(); }
    await action({ type: 'navigate', url: fixtureUrl });
    await action({ type: 'down', x: 0.12, y: 0.10, button: 0 });
    await action({ type: 'up', x: 0.12, y: 0.10, button: 0 });
    const typed = await action({ type: 'text', text: '灵创工艺 restart' });
    assert.match(typed.tabs[0].title, /灵创工艺 restart/);
    await action({ type: 'pageDown' });
    assert.equal((await action({ type: 'pageUp' })).tabs[0].title, '上一页');
    await action({ type: 'down', x: 0.15, y: 0.25, button: 0 });
    assert.equal((await action({ type: 'up', x: 0.15, y: 0.25, button: 0 })).tabs[0].title, '播放中');
    if (audioTest) {
      let audible = false;
      for (let attempt = 0; attempt < 30; attempt++) {
        await pause(100);
        const pcm = Buffer.from(await (await api(`/session/${id}/audio`)).arrayBuffer());
        for (let offset = 8; offset + 1 < pcm.length; offset += 2) if (Math.abs(pcm.readInt16LE(offset)) > 1000) audible = true;
        if (audible) break;
      }
      assert.ok(audible, 'real Chromium must produce audible PCM from the recorded video');
      const silentId = '11111111-2222-4333-8444-555555555556';
      const silentResponse = await api(`/session/${silentId}/state`);
      assert.equal(silentResponse.status, 200, await silentResponse.text());
      let silent;
      for (let attempt = 0; attempt < 30; attempt++) {
        await pause(100);
        silent = Buffer.from(await (await api(`/session/${silentId}/audio`)).arrayBuffer());
        if (silent.length > 8) break;
      }
      assert.ok(silent.length > 8, 'second processor must have its own capture stream');
      let silentPeak = 0;
      for (let offset = 8; offset + 1 < silent.length; offset += 2) silentPeak = Math.max(silentPeak, Math.abs(silent.readInt16LE(offset)));
      // The tab PCM conversion may dither silence by a few least-significant bits.
      assert.ok(silentPeak < 10, `another processor must not hear the first browser (peak ${silentPeak})`);
      await api(`/session/${silentId}/archive`, {});
      console.log(`真实标签页音频测试通过：视频声音采集、PCM 输出、不同处理器音频隔离（静音峰值 ${silentPeak}）。`);
    }
    const frame = await api(`/session/${id}/frame`);
    assert.equal(frame.headers.get('content-type'), 'image/jpeg');
    const bytes = Buffer.from(await frame.arrayBuffer());
    assert.equal(bytes.readUInt16BE(0), 0xffd8);
    await fs.mkdir(path.join(serviceRoot, '.test-data'), { recursive: true });
    await fs.writeFile(path.join(serviceRoot, '.test-data', 'browser-frame.jpg'), bytes);
    await action({ type: 'addTab', url: fixtureUrl + '/second' });
    await action({ type: 'selectTab', index: 0 });
    await pause(700);
    assert.equal((await api('/checkpoint', {})).status, 200);
    const savedPath = path.join(directory, 'profiles', id, 'session.json');
    const before = JSON.parse(await fs.readFile(savedPath, 'utf8'));
    assert.equal(before.tabs.length, 2);
    assert.equal(before.active, 0);
    assert.ok(before.storage.cookies.some(cookie => cookie.name === 'lccuc_cookie'));
    assert.ok(before.storage.origins.some(origin => origin.localStorage.some(entry => entry.name === 'lccuc_local')));
    assert.ok(before.storage.origins.some(origin => origin.indexedDB?.length));
    assert.equal(before.tabs[0].frames[0].inputs[0].value, '灵创工艺 restart');
    assert.equal(before.tabs[0].frames[0].media[0].paused, false);
    assert.ok(before.tabs[0].frames[0].sessionStorage.some(entry => entry.name === 'lccuc_session' && entry.value === 'retained'));

    // A hard service stop exercises the five-second/explicit checkpoint, not just graceful shutdown.
    await stop();
    await pause(1200);
    await start();
    const restoredResponse = await api(`/session/${id}/state`);
    const restored = await restoredResponse.json();
    assert.equal(restored.tabs.length, 2);
    assert.equal(restored.active, 0);
    assert.equal(restored.tabs[0].title, '会话恢复');
    if (audioTest) assert.equal(restored.audio.ready, true, 'audio capture must return after service restart');
    await pause(1200);
    await api('/checkpoint', {});
    const after = JSON.parse(await fs.readFile(savedPath, 'utf8'));
    assert.equal(after.tabs[0].frames[0].inputs[0].value, '灵创工艺 restart');
    assert.equal(after.tabs[0].frames[0].media[0].paused, false);
    assert.ok(cookieHeaders.some(header => header.includes('lccuc_cookie=retained')));
    const rejected = await api(`/session/${id}/action`, { type: 'navigate', url: 'file:///etc/passwd' });
    assert.equal(rejected.status, 400);
    await action({ type: 'closeTab', index: 1 });
    assert.equal((await action({ type: 'selectTab', index: 0 })).tabs.length, 1);
    // No API consumers means no page remains alive or downloading after the grace period.
    await pause(12000);
    assert.equal((await (await api('/health')).json()).sessions, 0, 'idle pages must release Chromium');
    const suspended = JSON.parse(await fs.readFile(savedPath, 'utf8'));
    assert.equal(suspended.suspended, true);
    const resumeResponse = await api(`/session/${id}/state`);
    assert.equal(resumeResponse.status, 200, await resumeResponse.clone().text());
    assert.equal((await resumeResponse.json()).tabs.length, 1, 'returning viewer resumes saved page');
    await api('/checkpoint', {});
    const resumed = JSON.parse(await fs.readFile(savedPath, 'utf8'));
    assert.equal(resumed.suspended, false);
    assert.ok(resumed.storage.cookies.some(cookie => cookie.name === 'lccuc_cookie'));
    assert.equal((await api(`/session/${id}/archive`, {})).status, 200);
    assert.equal(JSON.parse(await fs.readFile(savedPath, 'utf8')).archived, true);
    assert.equal((await api(`/session/${id}/archive`, {})).status, 200);
    assert.equal((await (await api('/health')).json()).sessions, 0, 'archiving twice must not reopen the browser');
    console.log('真实 Chromium 集成测试通过：中文输入、翻页、画面、Cookie、IndexedDB、播放恢复和归档。');
  } catch (error) {
    console.error(processLog);
    throw error;
  } finally {
    await stop();
    await new Promise(resolve => fixture.close(resolve));
    // Temporary profiles are retained on failure for diagnosis and are outside the repository.
  }
});
