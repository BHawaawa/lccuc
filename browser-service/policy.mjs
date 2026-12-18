import { lookup } from 'node:dns/promises';
import { isIP } from 'node:net';

export function privateAddress(address) {
  let ip = address.toLowerCase().replace(/^\[|\]$/g, '');
  if (ip.startsWith('::ffff:')) {
    const tail = ip.slice(7);
    if (tail.includes('.')) return privateAddress(tail);
    const parts = tail.split(':');
    if (parts.length === 2) {
      const value = parseInt(parts[0], 16) * 65536 + parseInt(parts[1], 16);
      return privateAddress([value >>> 24, (value >>> 16) & 255, (value >>> 8) & 255, value & 255].join('.'));
    }
  }
  if (isIP(ip) === 6) {
    // Only globally routable unicast; excludes loopback, link-local and ULA.
    return !/^[23][0-9a-f]{3}:/.test(ip) || ip.startsWith('2001:db8:');
  }
  if (isIP(ip) !== 4) return true;
  const [a, b] = ip.split('.').map(Number);
  return a === 0 || a === 10 || a === 127 || a >= 224 ||
    (a === 100 && b >= 64 && b <= 127) || (a === 169 && b === 254) ||
    (a === 172 && b >= 16 && b <= 31) || (a === 192 && (b === 168 || b === 0)) ||
    (a === 198 && (b === 18 || b === 19));
}

export function navigationUrl(value) {
  if (value === 'about:blank') return value;
  if (typeof value !== 'string' || value.length > 2048) throw new Error('网址过长或无效');
  const url = new URL(value);
  if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password) {
    throw new Error('仅支持不含账号密码的 HTTP / HTTPS 地址');
  }
  return url.href;
}

export async function allowRequest(value, allowPrivate) {
  let url;
  try { url = new URL(value); } catch { return false; }
  if (['data:', 'blob:', 'about:'].includes(url.protocol)) return true;
  if (!['http:', 'https:', 'ws:', 'wss:'].includes(url.protocol)) return false;
  if (url.username || url.password) return false;
  if (allowPrivate) return true;
  const host = url.hostname.replace(/^\[|\]$/g, '');
  if (host === 'localhost' || host.endsWith('.localhost') || host.endsWith('.local')) return false;
  try {
    const addresses = await lookup(host, { all: true });
    return addresses.length > 0 && addresses.every(a => !privateAddress(a.address));
  } catch { return false; }
}
