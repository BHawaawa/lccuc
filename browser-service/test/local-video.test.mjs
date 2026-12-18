import test from 'node:test';
import assert from 'node:assert/strict';
import { chromium } from 'playwright';
import { spawn, spawnSync } from 'node:child_process';
import { createInterface } from 'node:readline';
import { promises as fs } from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import http from 'node:http';
import { fileURLToPath } from 'node:url';
import { playbackTarget, describeMedia } from '../media.mjs';
const pause = ms => new Promise(resolve => setTimeout(resolve, ms));

function jpegSize(bytes) {
  for (let offset = 2; offset + 8 < bytes.length;) {
    if (bytes[offset] !== 255) return null;
    const marker = bytes[offset + 1];
    if (marker === 192 || marker === 194) {
      return { width: bytes.readUInt16BE(offset + 7), height: bytes.readUInt16BE(offset + 5) };
    }
    if (marker === 218) return null;
    offset += 2 + bytes.readUInt16BE(offset + 2);
  }
  return null;
}


test('media clock handles pause, rate, end and looping', () => {
  const m = { time: 2, rate: 2, duration: 10, paused: false, loop: false };
  assert.equal(playbackTarget(m, 2), 6);
  assert.equal(playbackTarget({ ...m, paused: true }, 100), 2);
  assert.equal(playbackTarget(m, 100), 9.98);
  assert.equal(playbackTarget({ ...m, loop: true }, 5), 2);
});

test('client Chromium downloads, decodes, synchronizes, emits stereo PCM and stops on lease expiry', { timeout: 70000 }, async () => {
  const directory = await fs.mkdtemp(path.join(os.tmpdir(), 'lccuc-local-playback-test-'));
  const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
  const browser = await chromium.launch({ channel: 'chromium', headless: true });
  let child, fixture, timer;
  let log = '', downloads = 0;
  const messages = [];
  try {
    const page = await browser.newPage({ viewport: { width: 640, height: 360 } });
    const recording = await page.evaluate(async () => {
      const canvas = document.createElement('canvas'); canvas.width = 320; canvas.height = 180;
      const ctx = canvas.getContext('2d'), stream = canvas.captureStream(30);
      const audio = new AudioContext(), oscillator = audio.createOscillator(), sink = audio.createMediaStreamDestination();
      oscillator.frequency.value = 440; oscillator.connect(sink); oscillator.start(); await audio.resume();
      stream.addTrack(sink.stream.getAudioTracks()[0]);
      const recorder = new MediaRecorder(stream, { mimeType: 'video/webm;codecs=vp8,opus' }), chunks = [];
      recorder.ondataavailable = e => chunks.push(e.data);
      const done = new Promise(resolve => recorder.onstop = resolve); recorder.start();
      for (let i = 0; i < 100; i++) {
        ctx.fillStyle = i % 2 ? '#f40' : '#04f'; ctx.fillRect(0, 0, 320, 180);
        await new Promise(resolve => setTimeout(resolve, 33));
      }
      recorder.stop(); await done; oscillator.stop(); await audio.close();
      return [...new Uint8Array(await new Blob(chunks).arrayBuffer())];
    });
    const input = path.join(directory, 'recording.webm'), output = path.join(directory, 'clip.webm');
    await fs.writeFile(input, Buffer.from(recording));
    const cache = path.resolve(path.dirname(chromium.executablePath()), '..', '..');
    const ffmpeg = process.env.FFMPEG_PATH || (process.platform === 'win32'
      ? path.join(cache, 'ffmpeg-1011', 'ffmpeg-win64.exe') : 'ffmpeg');
    const remux = spawnSync(ffmpeg,
      ['-y', '-i', input, '-c', 'copy', output], { windowsHide: true });
    assert.ifError(remux.error);
    assert.equal(remux.status, 0, remux.stderr?.toString());
    const clip = await fs.readFile(output);
    fixture = http.createServer((req, res) => {
      if (req.url === '/clip.webm') {
        downloads++;
        const range = /bytes=(\d+)-(\d*)/.exec(req.headers.range || '');
        const start = range ? Number(range[1]) : 0, end = range && range[2] ? Number(range[2]) : clip.length - 1;
        const headers = { 'Content-Type': 'video/webm', 'Content-Length': end - start + 1, 'Accept-Ranges': 'bytes' };
        if (range) headers['Content-Range'] = `bytes ${start}-${end}/${clip.length}`;
        res.writeHead(range ? 206 : 200, headers); res.end(clip.subarray(start, end + 1));
      }
      else { res.writeHead(200, { 'Content-Type': 'text/html' }); res.end('<style>body{margin:0}video{width:640px;height:360px;object-fit:contain}</style><video src="/clip.webm"></video>'); }
    });
    await new Promise(resolve => fixture.listen(0, '127.0.0.1', resolve));
    await page.goto(`http://127.0.0.1:${fixture.address().port}`);
    await page.waitForFunction(() => document.querySelector('video').readyState >= 2);
    const media = await describeMedia(page);
    assert.ok(media?.source.endsWith('/clip.webm'), 'actual HTML5 video must produce a replay descriptor');
    assert.ok(Number.isFinite(media.duration));
    await page.evaluate(() => {
      const overlay = document.createElement('div'); overlay.style = 'position:fixed;inset:0;background:black'; overlay.id = 'fixture-overlay'; document.body.append(overlay);
    });
    assert.equal(await describeMedia(page), null, 'a dialog covering video must retain shared-page rendering');
    await page.evaluate(() => document.getElementById('fixture-overlay').remove());
    assert.equal((await describeMedia(page, 'stale-key')).offloaded, false);
    await page.evaluate(() => { document.querySelector('video').controls = true; });
    const transferred = await describeMedia(page, media.key);
    assert.equal(transferred.offloaded, true, 'a ready client transfers the real shared video to a clock');
    assert.ok(transferred.controls > 0, 'native controls are replaced with shared play and seek controls');
    await page.waitForFunction(() => Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'readyState').get.call(document.querySelector('video')) === 0);
    await page.evaluate(async () => {
      const video = document.querySelector('video'); video.currentTime = 1.5; await video.play();
    });
    await pause(350);
    assert.ok((await describeMedia(page)).time > 1.7, 'the shared clock advances without a decoder');
    await page.getByRole('button', { name: 'Pause' }).click();
    const paused = await describeMedia(page);
    assert.equal(paused.paused, true);
    await pause(200);
    assert.equal((await describeMedia(page)).time, paused.time, 'the shared button pauses the clock');
    assert.equal(await page.locator('video').getAttribute('src'), '', 'media requests remain detached after play and seek');
    await describeMedia(page, '');
    await page.waitForFunction(time => {
      const video = document.querySelector('video');
      return video.getAttribute('src') === '/clip.webm' && video.readyState >= 2 && Math.abs(video.currentTime - time) < .15;
    }, paused.time);
    assert.equal((await describeMedia(page)).offloaded, false, 'loss of readiness must restore server playback at the shared position');
    const baselineDownloads = downloads;
    child = spawn(process.execPath, [process.env.LCCUC_TEST_VIDEO_WORKER || 'local-video.mjs'], { cwd: root, windowsHide: true,
      env: { ...process.env, LCCUC_LOCAL_VIDEO_TEST_PRIVATE: '1' }, stdio: ['pipe', 'pipe', 'pipe'] });
    child.stderr.on('data', bytes => { log += bytes; });
    createInterface({ input: child.stdout }).on('line', line => { try { messages.push({ at: Date.now(), ...JSON.parse(line) }); } catch { log += line; } });
    const id = '11111111-2222-4333-8444-555555555555';
    let desired = { ...media, paused: false, time: .5, loop: true, rate: 1, muted: false };
    let desiredEpoch = Date.now(), fps = 30;
    const send = () => {
      const current = { ...desired, time: playbackTarget(desired, (Date.now() - desiredEpoch) / 1000) };
      child.stdin.write(JSON.stringify({ type: 'sync', id, media: current, fps }) + '\n');
    };
    async function waitFor(predicate, timeout = 15000) {
      const end = Date.now() + timeout;
      while (Date.now() < end) {
        const error = messages.find(m => m.type === 'error');
        assert.equal(error, undefined, JSON.stringify(error) + log);
        if (predicate()) return;
        await pause(50);
      }
      assert.fail('Timed out: ' + log + JSON.stringify(messages.filter(m => m.type !== 'frame' && m.type !== 'audio').slice(-5)));
    }
    timer = setInterval(send, 500); send();
    await waitFor(() => messages.some(m => m.type === 'frame') && messages.some(m => m.type === 'audio'));
    assert.ok(downloads > baselineDownloads, 'the client worker must fetch its own media bytes');
    const frame = Buffer.from(messages.find(m => m.type === 'frame').data, 'base64');
    assert.equal(frame.readUInt16BE(0), 0xffd8);
    await waitFor(() => messages.some(m => m.type === 'audio' && Buffer.from(m.data, 'base64').some(v => v > 20)));
    assert.equal(Buffer.from(messages.find(m => m.type === 'audio').data, 'base64').length % 8820, 0);
    desired = { ...desired, paused: true, time: 1.5 }; desiredEpoch = Date.now(); const pausedAt = Date.now(); send();
    await waitFor(() => messages.some(m => m.at > pausedAt && m.type === 'position' && m.paused && Math.abs(m.time - 1.5) < .1));
    desired = { ...desired, paused: false, time: 1, rate: 2 }; desiredEpoch = Date.now(); const resumedAt = Date.now(); send();
    await waitFor(() => messages.some(m => m.at > resumedAt && m.type === 'position' && !m.paused && m.time > 1.2));
    const highStart = Date.now(); await pause(1600);
    const highFrames = messages.filter(m => m.type === 'frame' && m.at > highStart).length;
    fps = 5; send(); await pause(500);
    const lowStart = Date.now(); await pause(1600);
    const lowFrames = messages.filter(m => m.type === 'frame' && m.at > lowStart).length;
    assert.ok(lowFrames <= 9 && lowFrames < highFrames, `Custom FPS must throttle frames: high=${highFrames}, low=${lowFrames}`);
    console.log(`本地帧率采样（各 1.6 秒）：30 FPS 目标 ${highFrames} 帧，5 FPS 目标 ${lowFrames} 帧。`);
    if (!process.env.LCCUC_TEST_VIDEO_WORKER) {
      desired = { ...desired, pixelWidth: 1920, pixelHeight: 1080 };
      desiredEpoch = Date.now();
      const hdStart = Date.now(); send();
      let checked = 0;
      await waitFor(() => messages.slice(checked).some(m => {
        checked += 1;
        if (m.type !== 'frame' || m.at < hdStart) return false;
        const info = jpegSize(Buffer.from(m.data, 'base64'));
        return info?.width === 1920 && info.height === 1080;
      }));
    }
    clearInterval(timer); timer = null;
    await pause(4000);
    const settled = messages.length; await pause(700);
    assert.equal(messages.length, settled, 'no decoding or audio events after watcher lease expires');
    console.log('客户端本地下载、JPEG 帧、立体声、暂停/跳转/倍速同步与无人观看释放测试通过。');
  } finally {
    clearInterval(timer);
    if (child && child.exitCode === null) {
      child.stdin.end(); await new Promise(resolve => { const timeout = setTimeout(resolve, 10000); child.once('exit', () => { clearTimeout(timeout); resolve(); }); });
      if (child.exitCode === null) child.kill();
    }
    await browser.close();
    if (fixture) await new Promise(resolve => fixture.close(resolve));
  }
});
