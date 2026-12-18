import http from 'node:http';
import { describeMedia } from './media.mjs';
import { createHash, timingSafeEqual } from 'node:crypto';
import { promises as fs } from 'node:fs';
import path from 'node:path';
import { chromium } from 'playwright';
import { navigationUrl, allowRequest } from './policy.mjs';
import { BrowserAudio, SAMPLE_RATE, AUDIO_EXTENSION_ID, AUDIO_EXTENSION_PATH } from './audio.mjs';

const configArgument = process.argv.indexOf('--config');
const configPath = path.resolve(configArgument >= 0 ? process.argv[configArgument + 1] :
  process.env.LCCUC_BROWSER_CONFIG || '../config/lccuc-browser/config.json');
const config = JSON.parse(await fs.readFile(configPath, 'utf8'));
if (typeof config.token !== 'string' || config.token.length < 32) throw new Error('配置需要至少 32 字符的 token');
const endpoint = new URL(config.endpoint || 'http://127.0.0.1:18765');
if (!['127.0.0.1', 'localhost', '[::1]'].includes(endpoint.hostname)) {
  throw new Error('服务仅允许监听本机回环地址，请通过安全隧道连接远程 Minecraft 服务');
}
const width = Math.max(320, Math.min(1280, Number(config.width) || 960));
const height = Math.max(180, Math.min(720, Number(config.height) || 540));
const maxTabs = Math.max(1, Math.min(12, Number(config.maxTabs) || 12));
const maxSessions = Math.max(1, Math.min(32, Number(config.maxSessions) || 8));
const root = path.resolve(path.dirname(configPath), config.dataDirectory || 'profiles');
await fs.mkdir(root, { recursive: true });
const sessions = new Map();
const opening = new Map();
let closing = false;

async function atomicJson(file, data) {
  const temp = `${file}.tmp`;
  await fs.writeFile(temp, JSON.stringify(data), { mode: 0o600 });
  await fs.rename(temp, file);
}

class Session {
  constructor(id, directory, context, saved, audio) {
    this.id = id;
    this.directory = directory;
    this.context = context;
    this.tabs = [];
    this.active = 0;
    this.sequence = 0;
    this.error = '';
    this.pressed = new Map();
    this.queue = Promise.resolve();
    this.saved = saved;
    this.archived = false;
    this.suspended = false;
    this.lastAccess = Date.now();
    this.audio = audio;
  }

  serial(task) {
    const result = this.queue.then(task);
    this.queue = result.catch(() => {});
    return result;
  }

  async addTab(url = 'about:blank', restored = null) {
    if (this.tabs.length >= maxTabs) throw new Error(`最多打开 ${maxTabs} 个标签页`);
    const page = await this.context.newPage();
    page.on('popup', popup => popup.close().catch(() => {}));
    page.setDefaultTimeout(4000);
    page.on('dialog', dialog => dialog.dismiss().catch(() => {}));
    page.on('download', download => download.cancel().catch(() => {}));
    page.on('close', () => {
      const index = this.tabs.indexOf(page);
      if (index >= 0) this.tabs.splice(index, 1);
      this.active = Math.max(0, Math.min(this.active, this.tabs.length - 1));
    });
    page.on('framenavigated', frame => {
      if (frame === page.mainFrame()) this.error = '';
    });
    this.tabs.push(page);
    if (restored) {
      const elapsed = config.advanceMediaOnRestart === false || this.saved?.suspended ? 0 : Math.max(0, (Date.now() - (this.saved?.savedAt || Date.now())) / 1000);
      await page.addInitScript(({ states, elapsedSeconds }) => {
        const state = states.find(s => s.url === location.href);
        if (!state) return;
        for (const entry of state.sessionStorage || []) {
          try { sessionStorage.setItem(entry.name, entry.value); } catch {}
        }
        const restore = () => {
          scrollTo(state.scrollX || 0, state.scrollY || 0);
          const controls = document.querySelectorAll('input:not([type=password]):not([type=file]),textarea,select');
          for (const savedInput of state.inputs || []) {
            const input = controls[savedInput.index];
            if (!input || input.type !== savedInput.type || input.name !== savedInput.name) continue;
            if ('checked' in input) input.checked = savedInput.checked;
            if (savedInput.value !== undefined) input.value = savedInput.value;
          }
          const restoredMedia = new WeakSet();
          const applyMedia = () => {
            document.querySelectorAll('video,audio').forEach((media, index) => {
              const savedMedia = (state.media || [])[index];
              if (!savedMedia || restoredMedia.has(media)) return;
              restoredMedia.add(media);
              const apply = () => {
                let time = (savedMedia.time || 0) + (savedMedia.paused ? 0 : elapsedSeconds * (savedMedia.rate || 1));
                if (media.loop && Number.isFinite(media.duration) && media.duration > 0) time %= media.duration;
                if (Number.isFinite(media.duration)) time = Math.min(time, Math.max(0, media.duration - 0.05));
                try { media.currentTime = time; } catch {}
                media.playbackRate = savedMedia.rate || 1;
                media.muted = savedMedia.muted;
                media.volume = savedMedia.volume ?? 1;
                if (!savedMedia.paused) media.play().catch(() => {});
                else media.pause();
              };
              if (media.readyState >= 1) apply();
              else media.addEventListener('loadedmetadata', apply, { once: true });
            });
          };
          applyMedia();
          const observer = new MutationObserver(applyMedia);
          observer.observe(document.documentElement, { childList: true, subtree: true });
          setTimeout(() => observer.disconnect(), 10000);
        };
        addEventListener('DOMContentLoaded', restore, { once: true });
      }, { states: restored.frames || [], elapsedSeconds: elapsed });
    }
    try {
      await page.goto(navigationUrl(url), { waitUntil: 'domcontentloaded', timeout: 20000 });
    } catch (error) { this.error = String(error.message).slice(0, 180); }
    if (url === 'about:blank') {
      await page.setContent('<!doctype html><html><head><title></title></head><body style="margin:0;background:#000"></body></html>');
    }
    return page;
  }

  current() {
    const page = this.tabs[this.active];
    if (!page || page.isClosed()) throw new Error('当前没有打开的标签页');
    return page;
  }

  async state(readyKey = null) {
    return {
      media: await describeMedia(this.current(), readyKey, source => allowRequest(source, process.env.LCCUC_LOCAL_VIDEO_TEST_PRIVATE === '1')),
      id: this.id, active: this.active, width, height, error: this.error,
      audio: { enabled: !!config.audioEnabled, ready: this.audio.ready, error: this.audio.error, sampleRate: SAMPLE_RATE },
      tabs: await Promise.all(this.tabs.map(async page => ({
        url: page.url(), title: (await page.title().catch(() => '')).slice(0, 120)
      })))
    };
  }

  async save() {
    if (this.context.isClosed?.()) return;
    const tabs = [];
    for (const page of this.tabs) {
      if (page.isClosed()) continue;
      const frames = [];
      for (const frame of page.frames()) {
        try {
          frames.push(await frame.evaluate(() => ({
            url: location.href, scrollX, scrollY,
            sessionStorage: Object.keys(sessionStorage).slice(0, 100).map(name => ({ name, value: sessionStorage.getItem(name) })),
            inputs: [...document.querySelectorAll('input:not([type=password]):not([type=file]),textarea,select')]
              .slice(0, 200).map((input, index) => ({ index, type: input.type, name: input.name,
                value: String(input.value || '').slice(0, 4096), checked: !!input.checked })),
            media: [...document.querySelectorAll('video,audio')].slice(0, 16).map(media => ({
              time: media.currentTime, paused: media.paused, rate: media.playbackRate,
              volume: media.volume, muted: media.muted
            }))
          })));
        } catch { /* A navigating frame is retried at the next checkpoint. */ }
      }
      tabs.push({ url: page.url(), frames });
    }
    const storage = await this.context.storageState({ indexedDB: true });
    await atomicJson(path.join(this.directory, 'session.json'), {
      savedAt: Date.now(), active: this.active, tabs, storage, archived: this.archived, suspended: this.suspended
    });
  }

  async action(action) {
    const page = this.current();
    const index = Number(action.index);
    switch (action.type) {
      case 'addTab':
        await this.addTab(navigationUrl(action.url || 'about:blank'));
        this.active = this.tabs.length - 1;
        break;
      case 'selectTab':
        if (!Number.isInteger(index) || !this.tabs[index]) throw new Error('标签页不存在');
        this.active = index;
        break;
      case 'closeTab':
        if (!Number.isInteger(index) || !this.tabs[index]) throw new Error('标签页不存在');
        if (index < this.active) this.active--;
        await this.tabs[index].close();
        if (!this.tabs.length) await this.addTab();
        break;
      case 'navigate': {
        const target = Number.isInteger(index) ? this.tabs[index] : page;
        if (!target) throw new Error('标签页不存在');
        await target.goto(navigationUrl(action.url), { waitUntil: 'domcontentloaded', timeout: 20000 });
        break;
      }
      case 'reload': await page.reload({ waitUntil: 'domcontentloaded', timeout: 20000 }); break;
      case 'back': await page.goBack({ waitUntil: 'domcontentloaded', timeout: 20000 }); break;
      case 'forward': await page.goForward({ waitUntil: 'domcontentloaded', timeout: 20000 }); break;
      case 'move': case 'down': case 'up': {
        const x = Math.max(0, Math.min(1, Number(action.x) || 0)) * (width - 1);
        const y = Math.max(0, Math.min(1, Number(action.y) || 0)) * (height - 1);
        await page.mouse.move(x, y);
        const button = ['left', 'right', 'middle'][Math.max(0, Math.min(2, Number(action.button) || 0))];
        let pressed = this.pressed.get(page);
        if (!pressed) { pressed = new Set(); this.pressed.set(page, pressed); }
        if (action.type === 'down' && !pressed.has(button)) { await page.mouse.down({ button }); pressed.add(button); }
        if (action.type === 'up' && pressed.delete(button)) await page.mouse.up({ button });
        break;
      }
      case 'wheel': await page.mouse.wheel(0, Math.max(-1200, Math.min(1200, Number(action.delta) || 0))); break;
      case 'text':
        if (typeof action.text !== 'string' || action.text.length > 256) throw new Error('输入文本过长');
        await page.keyboard.insertText(action.text); break;
      case 'key': {
        const key = String(action.key || '');
        if (key.length > 64 || !/^(?:(?:Control|Shift|Alt|Meta)\+)*(?:[a-zA-Z0-9]|F(?:[1-9]|1[0-2])|Enter|Tab|Backspace|Delete|Escape|Home|End|PageUp|PageDown|Arrow(?:Left|Right|Up|Down)|Space)$/.test(key)) {
          throw new Error('不支持的按键');
        }
        await page.keyboard.press(key); break;
      }
      case 'release':
        for (const [target, pressed] of this.pressed) {
          for (const button of pressed) await target.mouse.up({ button }).catch(() => {});
        }
        this.pressed.clear();
        break;
      case 'pageUp': await page.keyboard.press('PageUp'); break;
      case 'pageDown': await page.keyboard.press('PageDown'); break;
      default: throw new Error('不支持的操作');
    }
    if (this.current().url() === 'about:blank') {
      await this.current().setContent('<!doctype html><html><body style="margin:0;background:#000"></body></html>');
    }
    await this.current().bringToFront();
    await this.audio.capture(this.current());
    this.error = '';
    if (['addTab', 'closeTab', 'selectTab', 'navigate', 'reload', 'back', 'forward'].includes(action.type)) await this.save();
    return this.state();
  }
}

async function createSession(id, saved = null) {
  const directory = path.join(root, id);
  await fs.mkdir(directory, { recursive: true });
  if (!saved) {
    try { saved = JSON.parse(await fs.readFile(path.join(directory, 'session.json'), 'utf8')); } catch {}
  }
  const audio = new BrowserAudio(id, config);
  let context;
  try { context = await chromium.launchPersistentContext(path.join(directory, 'chromium'), {
    channel: 'chromium', headless: true, viewport: { width, height }, acceptDownloads: false,
    executablePath: config.chromiumExecutable || undefined,
    proxy: config.browserProxy ? { server: config.browserProxy } : undefined,
    serviceWorkers: 'block',
    ignoreDefaultArgs: config.audioEnabled ? ['--mute-audio', '--disable-extensions'] : [],
    args: [...(config.audioEnabled ? [`--disable-extensions-except=${AUDIO_EXTENSION_PATH}`,
      `--load-extension=${AUDIO_EXTENSION_PATH}`, `--allowlisted-extension-id=${AUDIO_EXTENSION_ID}`] : []),
      '--disable-audio-output', '--autoplay-policy=no-user-gesture-required', '--disable-background-timer-throttling',
      '--disable-backgrounding-occluded-windows', '--disable-renderer-backgrounding']
  }); } catch (error) { await audio.close(); throw error; }
  audio.attach(context);
  context.on('close', () => audio.close().catch(() => {}));
  await context.route('**/*', async route => {
    try {
      if (route.request().url().startsWith(`chrome-extension://${AUDIO_EXTENSION_ID}/`)
          || await allowRequest(route.request().url(), config.allowPrivateNetworks === true)) await route.continue();
      else await route.abort('blockedbyclient');
    } catch { await route.abort().catch(() => {}); }
  });
  await context.routeWebSocket('**/*', async socket => {
    if (await allowRequest(socket.url(), config.allowPrivateNetworks === true)) socket.connectToServer();
    else socket.close();
  });
  if (saved?.storage?.cookies) await context.addCookies(saved.storage.cookies).catch(() => {});
  if (saved?.storage?.origins) {
    await context.addInitScript(origins => {
      const origin = origins.find(entry => entry.origin === location.origin);
      for (const entry of origin?.localStorage || []) {
        if (localStorage.getItem(entry.name) === null) localStorage.setItem(entry.name, entry.value);
      }
    }, saved.storage.origins);
  }
  for (const page of context.pages()) await page.close();
  const session = new Session(id, directory, context, saved, audio);
  sessions.set(id, session);
  try {
    const tabs = saved?.tabs?.length ? saved.tabs.slice(0, maxTabs) : [{ url: 'about:blank' }];
    for (const tab of tabs) await session.addTab(tab.url, tab);
    session.active = Math.max(0, Math.min(Number(saved?.active) || 0, session.tabs.length - 1));
    await session.current().bringToFront();
    await audio.capture(session.current());
    await session.save();
    return session;
  } catch (error) {
    sessions.delete(id);
    await context.close();
    await audio.close();
    throw error;
  }
}

async function getSession(id) {
  if (opening.has(id)) return opening.get(id);
  if (sessions.has(id)) { const session = sessions.get(id); session.lastAccess = Date.now(); return session; }
  if (new Set([...sessions.keys(), ...opening.keys()]).size >= maxSessions) throw new Error(`已达到 ${maxSessions} 个常驻处理器上限`);
  const promise = createSession(id);
  opening.set(id, promise);
  try { return await promise; } finally { opening.delete(id); }
}

function authorized(req) {
  const supplied = Buffer.from(String(req.headers.authorization || ''));
  const expected = Buffer.from(`Bearer ${config.token}`);
  return supplied.length === expected.length && timingSafeEqual(supplied, expected);
}

async function body(req) {
  const chunks = [];
  let size = 0;
  for await (const chunk of req) {
    size += chunk.length;
    if (size > 16384) throw new Error('请求过大');
    chunks.push(chunk);
  }
  return JSON.parse(Buffer.concat(chunks).toString('utf8') || '{}');
}

function json(res, status, value) {
  res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' });
  res.end(JSON.stringify(value));
}

const server = http.createServer(async (req, res) => {
  res.setHeader('X-Content-Type-Options', 'nosniff');
  if (!authorized(req)) return json(res, 401, { error: 'unauthorized' });
  if (closing) return json(res, 503, { error: '服务正在关闭' });
  const pathname = new URL(req.url, 'http://localhost').pathname;
  try {
    if (pathname === '/health' && req.method === 'GET') return json(res, 200, { ready: true, serviceVersion: '0.6.1', sessions: sessions.size, width, height, audioEnabled: !!config.audioEnabled });
    if (pathname === '/checkpoint' && req.method === 'POST') {
      await Promise.all([...sessions.values()].map(s => s.serial(() => s.save())));
      return json(res, 200, { saved: true });
    }
    const match = /^\/session\/([0-9a-f-]{36})\/(state|frame|audio|action|archive)$/.exec(pathname);
    if (!match) return json(res, 404, { error: 'not found' });
    const [, id, operation] = match;
    if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(id)) throw new Error('处理器 ID 无效');
    if (operation === 'archive' && req.method === 'POST' && !sessions.has(id) && !opening.has(id)) {
      const file = path.join(root, id, 'session.json');
      try {
        const saved = JSON.parse(await fs.readFile(file, 'utf8'));
        saved.archived = true;
        await atomicJson(file, saved);
      } catch (error) { if (error.code !== 'ENOENT') throw error; }
      return json(res, 200, { archived: true });
    }
    const session = await getSession(id);
    if (operation === 'audio' && req.method === 'GET') {
      const bytes = session.audio.read(new URL(req.url, 'http://localhost').searchParams.get('after'));
      res.writeHead(200, { 'Content-Type': 'application/octet-stream', 'Cache-Control': 'no-store' });
      return res.end(bytes);
    }
    if (operation === 'state' && req.method === 'GET') {
      const readyKey = new URL(req.url, 'http://localhost').searchParams.get('localReady');
      return json(res, 200, await session.serial(() => session.state(readyKey)));
    }
    if (operation === 'frame' && req.method === 'GET') {
      const frame = await session.serial(async () => {
        let quality = Math.max(25, Math.min(85, Number(config.jpegQuality) || 65));
        let bytes = await session.current().screenshot({ type: 'jpeg', quality, timeout: 5000 });
        if (bytes.length > 240000) bytes = await session.current().screenshot({ type: 'jpeg', quality: 25, timeout: 5000 });
        if (bytes.length > 240000) throw new Error('画面数据过大，请降低浏览器分辨率');
        return bytes;
      });
      const etag = `"${createHash('sha256').update(frame).digest('base64url')}"`;
      const headers = { ETag: etag, 'Cache-Control': 'private, no-cache', 'X-Frame-Sequence': String(++session.sequence) };
      if (req.headers['if-none-match'] === etag) {
        res.writeHead(304, headers);
        return res.end();
      }
      res.writeHead(200, { ...headers, 'Content-Type': 'image/jpeg' });
      return res.end(frame);
    }
    if (operation === 'action' && req.method === 'POST') {
      const action = await body(req);
      try { return json(res, 200, await session.serial(() => session.action(action))); }
      catch (error) { session.error = String(error.message).slice(0, 180); throw error; }
    }
    if (operation === 'archive' && req.method === 'POST') {
      await session.serial(async () => {
        session.archived = true;
        await session.save();
        await session.context.close();
        await session.audio.close();
      });
      sessions.delete(id);
      return json(res, 200, { archived: true });
    }
    return json(res, 405, { error: 'method not allowed' });
  } catch (error) {
    json(res, 400, { error: String(error.message).slice(0, 300) });
  }
});
server.requestTimeout = 30000;
server.headersTimeout = 10000;
server.on('error', error => { console.error(`浏览器服务启动失败: ${error.message}`); process.exitCode = 1; });
await new Promise((resolve, reject) => { server.once('error', reject); server.listen(Number(endpoint.port) || 18765, endpoint.hostname.replace(/^\[|\]$/g, ''), resolve); });
console.log(`灵创工艺浏览器服务已启动 ${endpoint.origin} (${width}×${height})`);

// Restore on demand. An empty server must not load remote pages or continue downloading video.
const idleTimer = setInterval(() => {
  for (const session of sessions.values()) {
    if (Date.now() - session.lastAccess < 10000 || session.suspending) continue;
    session.suspending = true;
    session.serial(async () => {
      if (Date.now() - session.lastAccess < 10000) return;
      session.suspended = true;
      await session.save();
      await session.audio.close();
      await session.context.close();
      sessions.delete(session.id);
    }).catch(error => console.error(`Suspend failed: ${error.message}`)).finally(() => { session.suspending = false; });
  }
}, 1000);
const timer = setInterval(() => {
  for (const session of sessions.values()) {
    session.audio.recover().catch(error => console.error(`音频恢复失败: ${error.message}`));
    session.serial(() => session.save()).catch(error => console.error(`保存会话失败: ${error.message}`));
  }
}, 5000);

async function shutdown() {
  if (closing) return;
  closing = true;
  clearInterval(timer); clearInterval(idleTimer);
  server.close();
  await Promise.all([...sessions.values()].map(session => session.serial(async () => {
    await session.save().catch(() => {});
    await session.context.close();
    await session.audio.close();
  })));
}
process.on('SIGINT', () => shutdown().then(() => process.exit(0)));
process.on('SIGTERM', () => shutdown().then(() => process.exit(0)));
