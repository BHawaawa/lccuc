import { spawn } from 'node:child_process';
import { promises as fs } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const directory = path.dirname(fileURLToPath(import.meta.url));
const configPath = path.resolve(process.argv[2]);
const root = path.dirname(configPath);
const lockPath = path.join(root, 'browser-supervisor.pid');
for (let attempt = 0; attempt < 3; attempt++) {
  try {
    const lock = await fs.open(lockPath, 'wx');
    await lock.writeFile(String(process.pid)); await lock.close();
    break;
  } catch (error) {
    if (error.code !== 'EEXIST') throw error;
    let alive = false;
    try { const pid = Number(await fs.readFile(lockPath, 'utf8')); if (pid > 0) { process.kill(pid, 0); alive = true; } } catch {}
    const recent = Date.now() - (await fs.stat(lockPath)).mtimeMs < 30000;
    if (alive || recent) { console.log('已有浏览器后台进程正在准备或运行。'); process.exit(0); }
    await fs.unlink(lockPath).catch(() => {});
    if (attempt === 2) throw new Error('无法获取浏览器后台进程锁');
  }
}
// All binaries and dependencies are extracted from the mod. Never invoke npm/install.
process.env.PLAYWRIGHT_BROWSERS_PATH = path.resolve(directory, '..', 'browsers');
process.env.PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD = '1';
console.log('灵创工艺：使用完整内置离线运行环境，无需下载 Node、Playwright 或 Chromium。');
// Import after setting the browser path: Playwright reads it during module initialization.
const { chromium } = await import('playwright');
const config = JSON.parse(await fs.readFile(configPath, 'utf8'));
if (config.chromiumExecutable) await fs.access(config.chromiumExecutable);
await fs.access(path.join(directory, 'audio-extension/manifest.json'));
await fs.access(path.join(directory, 'audio-extension/capture.js'));
await fs.access(path.join(directory, 'audio-extension/pcm.js'));
console.log('灵创工艺：离线依赖检查完成，启动常驻浏览器。');
while (true) {
  await new Promise(resolve => {
    const child = spawn(process.execPath, [path.join(directory, 'server.mjs'), '--config', configPath],
      { cwd: directory, windowsHide: true, stdio: 'inherit' });
    child.once('error', error => { console.error(error); resolve(); });
    child.once('exit', code => { console.error(`浏览器服务退出 (${code})，5 秒后重试`); resolve(); });
  });
  await new Promise(resolve => setTimeout(resolve, 5000));
}
