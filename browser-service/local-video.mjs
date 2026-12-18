import { chromium } from 'playwright';
import { createInterface } from 'node:readline';
import { allowRequest, navigationUrl } from './policy.mjs';
import { playbackTarget } from './media.mjs';

// No listening port, cookies, or server token. The owning game process controls this pipe.
const players = new Map();
const desired = new Map();
const changing = new Set();
import { BrowserAudio, AUDIO_EXTENSION_ID, AUDIO_EXTENSION_PATH } from './audio.mjs';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
console.warn = (...args) => console.error(...args);
let shuttingDown = false;
let outputBlocked = false;
process.stdout.on('drain', () => { outputBlocked = false; });
function output(value) {
  if (!outputBlocked) outputBlocked = !process.stdout.write(JSON.stringify(value) + '\n');
}

async function dispose(id) {
  const player = players.get(id);
  if (!player) return;
  players.delete(id);
  await player.audio?.close();
  await player.context?.close().catch(() => {});
  if (player.directory) await rm(player.directory, { recursive: true, force: true }).catch(() => {});
}

async function open(id, message) {
  if (players.size >= 4) throw new Error('最多同时本地播放四个视频');
  const p = { id, latest: message, received: performance.now(), touched: performance.now(), nextFrame: 0, busy: false, gain: 0 };
  players.set(id, p);
  try {
    navigationUrl(message.media.source);
    if (!await allowRequest(message.media.source, process.env.LCCUC_LOCAL_VIDEO_TEST_PRIVATE === '1')) throw new Error('视频地址不可由客户端访问');
    p.directory = await mkdtemp(path.join(tmpdir(), 'lccuc-local-video-'));
    p.context = await chromium.launchPersistentContext(p.directory, {
      channel: 'chromium', headless: true, viewport: { width: message.media.pixelWidth, height: message.media.pixelHeight }, serviceWorkers: 'block',
      ignoreDefaultArgs: ['--mute-audio', '--disable-extensions'],
      args: [`--disable-extensions-except=${AUDIO_EXTENSION_PATH}`, `--load-extension=${AUDIO_EXTENSION_PATH}`,
        `--allowlisted-extension-id=${AUDIO_EXTENSION_ID}`, '--disable-audio-output',
        '--autoplay-policy=no-user-gesture-required', '--disable-background-timer-throttling', '--disable-renderer-backgrounding']
    });
    p.audio = new BrowserAudio(id, { audioEnabled: true }); p.audio.attach(p.context);
    await p.context.route('**/*', async route => {
      if (route.request().url().startsWith(`chrome-extension://${AUDIO_EXTENSION_ID}/`) || await allowRequest(route.request().url(), process.env.LCCUC_LOCAL_VIDEO_TEST_PRIVATE === '1')) await route.continue();
      else await route.abort();
    });
    p.page = await p.context.newPage();
    await p.page.setContent('<!doctype html><html><body style="margin:0;background:black;overflow:hidden"><video style="width:100vw;height:100vh" playsinline></video></body></html>');
    await p.page.evaluate(m => {
      const v = document.querySelector('video');
      v.muted = true; v.src = m.source; v.style.objectFit = m.fit; v.style.objectPosition = m.position;
      v.load();
    }, message.media);
    await p.page.waitForFunction(() => document.querySelector('video').readyState >= 2, null, { timeout: 12000 });
    if (players.get(id) !== p) { await p.context.close(); return; }
    await p.audio.capture(p.page);
    if (!p.audio.ready) throw new Error(p.audio.error);
    p.cdp = await p.context.newCDPSession(p.page);
    p.cdp.on('Page.screencastFrame', event => {
      p.cdp.send('Page.screencastFrameAck', { sessionId: event.sessionId }).catch(() => {});
      const now = performance.now();
      if (players.get(id) !== p || !p.synced || outputBlocked || now + .5 < p.nextFrame) return;
      // Advance the deadline independently of callbacks so a slightly late frame does not halve FPS.
      const interval = 1000 / p.latest.fps;
      p.nextFrame = p.nextFrame < now - interval ? now + interval : p.nextFrame + interval;
      output({ type: 'frame', id, key: p.latest.media.key, source: p.latest.media.source, data: event.data });
    });
    p.initialized = true;
    await apply(p);
    await p.cdp.send('Page.startScreencast', { format: 'jpeg', quality: message.jpegQuality,
      maxWidth: message.media.pixelWidth, maxHeight: message.media.pixelHeight, everyNthFrame: 1 });
  } catch (e) {
    output({ type: 'error', id, message: String(e.message).slice(0, 180) });
    desired.delete(id); await dispose(id);
  }
}

async function apply(p) {
  if (!p.initialized || p.busy) return;
  p.busy = true;
  try {
    const m = p.latest.media;
    const target = playbackTarget(m, (performance.now() - p.received) / 1000);
    if (!p.audio.ready) throw new Error("Local audio capture disconnected");
    const playback = await p.page.evaluate(async ({ m, target, gain }) => {
      const v = document.querySelector('video');
      if (v.error) throw new Error(v.error.message || '本地视频加载失败');
      let drift = target - v.currentTime;
      if (m.loop && Math.abs(drift) > m.duration / 2) drift -= Math.sign(drift) * m.duration;
      const seek = Math.abs(drift) > (m.paused ? .04 : .65);
      if (!v.seeking && seek) v.currentTime = target;
      v.loop = m.loop;
      // Smooth small clock differences to avoid recurring seeks and audio dropouts.
      v.playbackRate = !m.paused && !seek && Math.abs(drift) > .08
        ? m.rate * (1 + Math.max(-.08, Math.min(.08, drift * .25))) : m.rate;
      v.volume = Math.max(0, Math.min(1, m.volume)); v.muted = m.muted;
      if (m.paused) v.pause(); else await v.play();
      return { ready: v.readyState >= 2 && !v.seeking, time: v.currentTime };
    }, { m, target, gain: p.gain });
    const difference = Math.abs(playback.time - target);
    const aligned = (m.loop ? Math.min(difference, Math.abs(difference - m.duration)) : difference) < (m.paused ? .1 : .7);
    if (!aligned) {
      p.misalignedSince ??= performance.now();
      if (performance.now() - p.misalignedSince > 3000) throw new Error('Video cannot seek to the server playback position');
    } else p.misalignedSince = null;
    p.synced = playback.ready && aligned;
    if (p.synced && (!p.sentFirst || m.paused && Math.abs((p.lastStillTime ?? -1) - m.time) > .03)) {
      p.lastStillTime = m.time;
      p.sentFirst = true;
      const image = await p.page.screenshot({ type: 'jpeg', quality: p.latest.jpegQuality });
      output({ type: 'frame', id: p.id, key: m.key, source: m.source, data: image.toString('base64') });
    }
    if (process.env.LCCUC_LOCAL_VIDEO_TEST_PRIVATE === '1') {
      const position = await p.page.evaluate(() => { const v = document.querySelector('video'); return { time: v.currentTime, paused: v.paused, duration: v.duration, seeking: v.seeking, ready: v.readyState, seekable: Array.from({length:v.seekable.length},(_,i)=>[v.seekable.start(i),v.seekable.end(i)]) }; });
      output({ type: 'position', id: p.id, target, ...position });
    }
  } finally { p.busy = false; }
}

function sameMedia(a, b) {
  return a.key === b.key && a.source === b.source && a.pixelWidth === b.pixelWidth && a.pixelHeight === b.pixelHeight;
}
async function reconcile(id) {
  if (changing.has(id)) return;
  const next = desired.get(id), current = players.get(id);
  if (next && current && sameMedia(next.message.media, current.latest.media) && next.message.jpegQuality === current.latest.jpegQuality) {
    current.latest = next.message; current.received = next.received; current.touched = next.received; return;
  }
  changing.add(id);
  try {
    await dispose(id);
    const latest = desired.get(id);
    if (latest && performance.now() - latest.received < 2500) await open(id, latest.message);
  } finally { changing.delete(id); }
}
const lines = createInterface({ input: process.stdin });
lines.on('line', line => {
  try {
    if (line.length > 16384) return;
    const message = JSON.parse(line), id = message.id;
    if (!/^[0-9a-f-]{36}$/.test(id)) return;
    if (message.type === 'close') { desired.delete(id); void reconcile(id); return; }
    if (message.type === 'gain') return;
    if (message.type !== 'sync' || !message.media) return;
    message.fps = Math.max(1, Math.min(60, Number(message.fps) || 30));
    message.jpegQuality = Math.round(Math.max(65, Math.min(93, Number(message.jpegQuality) || 80)));
    desired.set(id, { message, received: performance.now() });
    const p = players.get(id);
    if (p && sameMedia(p.latest.media, message.media) && message.jpegQuality === p.latest.jpegQuality) {
      if (p.latest.fps !== message.fps) p.nextFrame = 0;
      p.latest = message; p.received = performance.now(); p.touched = performance.now();
    }
    void reconcile(id).catch(e => output({ type: 'error', id, message: String(e.message) }));
  } catch (e) { console.error(e.message); }
});
const timer = setInterval(() => {
  for (const [id, next] of desired) if (performance.now() - next.received > 2500) desired.delete(id);
  for (const id of new Set([...desired.keys(), ...players.keys()])) {
    void reconcile(id).catch(e => output({ type: 'error', id, message: String(e.message) }));
  }
  for (const [id, p] of players) {
    if (!desired.has(id)) continue;
    if (p.audio?.ready && p.synced) {
      const pcm = p.audio.read(p.audioSequence || 0);
      if (pcm.length > 8 && !outputBlocked) {
        p.audioSequence = Number(pcm.readBigInt64BE());
        output({ type: 'audio', id, key: p.latest.media.key, source: p.latest.media.source,
          sequence: p.audioSequence, data: pcm.subarray(8).toString('base64') });
      }
    }
    void apply(p).catch(async e => {
      output({ type: 'error', id, message: String(e.message).slice(0, 180) }); desired.delete(id); await dispose(id);
    });
  }
}, 100);
lines.on('close', async () => {
  if (shuttingDown) return;
  shuttingDown = true; clearInterval(timer); await Promise.all([...players.keys()].map(dispose)); process.exit(0);
});
process.on('SIGTERM', async () => { await Promise.all([...players.keys()].map(dispose)); process.exit(0); });
