import path from 'node:path';
import { fileURLToPath } from 'node:url';
export const SAMPLE_RATE = 22050;
export const BLOCK_BYTES = SAMPLE_RATE / 10 * 4;
export const AUDIO_EXTENSION_ID = 'ebkdhfglimaecjhbeohdnehhpaopnjam';
export const AUDIO_EXTENSION_PATH = path.join(path.dirname(fileURLToPath(import.meta.url)), 'audio-extension');

// Chromium tab audio is digital PCM. No WASAPI, audio driver, sound card or host playback.
// The Minecraft client performs final sound-device playback.
export class BrowserAudio {
  constructor(id, config) {
    this.id = id; this.config = config;
    this.blocks = []; this.pending = Buffer.alloc(0);
    this.sequence = Date.now(); this.ready = false; this.error = ''; this.closed = false;
  }

  attach(context) { this.context = context; }

  async capture(target) {
    if (!this.config.audioEnabled || this.closed) return;
    const changed = this.target !== target;
    this.target = target;
    if (this.ready && this.captured === target) return;
    await this.recovering;
    if (changed) this.retryAfter = 0;
    await this.recover();
  }

  accept(bytes) {
    this.pending = Buffer.concat([this.pending, bytes]);
    while (this.pending.length >= BLOCK_BYTES) {
      this.blocks.push({ sequence: ++this.sequence, bytes: Buffer.from(this.pending.subarray(0, BLOCK_BYTES)) });
      this.pending = this.pending.subarray(BLOCK_BYTES);
    }
    if (this.blocks.length > 20) this.blocks.splice(0, this.blocks.length - 20);
  }

  read(after) {
    const cursor = Number(after) || 0;
    const chunks = this.blocks.filter(block => block.sequence > cursor).slice(cursor ? -5 : -2);
    const header = Buffer.alloc(8);
    header.writeBigInt64BE(BigInt(chunks.at(-1)?.sequence || cursor));
    return Buffer.concat([header, ...chunks.map(block => block.bytes)]);
  }

  async recover() {
    if (!this.config.audioEnabled || this.closed || !this.target || this.target.isClosed()
        || this.ready && this.captured === this.target || this.recovering || Date.now() < (this.retryAfter || 0)) return;
    this.retryAfter = Date.now() + 5000;
    this.recovering = (async () => {
      const target = this.target;
      this.ready = false;
      this.blocks = []; this.pending = Buffer.alloc(0);
      if (!this.page || this.page.isClosed()) {
        const page = await this.context.newPage();
        this.page = page;
        page.setDefaultTimeout(10000);
        page.on('close', () => { if (this.page === page) { this.ready = false; this.retryAfter = 0; } });
        await page.exposeFunction('__lccucPCM', data => {
          if (!this.closed && this.page === page && typeof data === 'string' && data.length <= 12000)
            this.accept(Buffer.from(data, 'base64'));
        });
        await page.exposeFunction('__lccucAudioFault', () => {
          if (!this.closed && this.page === page) { this.ready = false; this.error = '音频传输中断，正在自动重连'; }
        });
        await page.goto(`chrome-extension://${AUDIO_EXTENSION_ID}/capture.html`);
      }
      await target.bringToFront();
      const tabId = await this.page.evaluate(async () => (await chrome.tabs.query({ active: true, lastFocusedWindow: true }))[0]?.id);
      if (!Number.isInteger(tabId)) throw new Error('无法定位共享网页标签页');
      await this.page.evaluate(id => Promise.race([window.startCapture(id),
        new Promise((_, reject) => setTimeout(() => reject(new Error('标签页音频连接超时')), 8000))]), tabId);
      this.captured = target; this.ready = true; this.error = ''; this.lastReportedError = '';
    })().catch(async error => {
      const page = this.page; this.page = null;
      await page?.close().catch(() => {});
      this.ready = false;
      this.error = `音频暂不可用，网页可继续使用：${String(error.message).slice(0, 180)}`;
      if (this.error !== this.lastReportedError) console.warn(`[${this.id}] ${this.error}`);
      this.lastReportedError = this.error;
    }).finally(() => { this.recovering = null; });
    await this.recovering;
  }

  async close() {
    if (this.closePromise) return this.closePromise;
    this.closed = true;
    this.closePromise = (async () => {
      await this.recovering;
      this.ready = false;
      await this.page?.close().catch(() => {});
      this.page = null; this.blocks = []; this.pending = Buffer.alloc(0);
    })();
    return this.closePromise;
  }
}
