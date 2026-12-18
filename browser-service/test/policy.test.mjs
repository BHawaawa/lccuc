import test from 'node:test';
import assert from 'node:assert/strict';
import { privateAddress, navigationUrl, allowRequest } from '../policy.mjs';

test('private and special-use IPs are not exposed to web pages', () => {
  for (const ip of ['127.0.0.1', '10.0.0.1', '172.16.0.1', '192.168.1.1', '169.254.169.254', '100.64.0.1',
    '::1', 'fe80::1', 'fc00::1', '::ffff:127.0.0.1', '::ffff:7f00:1', '0.0.0.0']) {
    assert.equal(privateAddress(ip), true, ip);
  }
  for (const ip of ['1.1.1.1', '8.8.8.8', '2606:4700:4700::1111']) assert.equal(privateAddress(ip), false, ip);
});

test('navigation excludes local files, scripts and credentials', () => {
  for (const url of ['file:///etc/passwd', 'javascript:alert(1)', 'data:text/html,hello', 'https://a:b@example.com', 'nonsense']) {
    assert.throws(() => navigationUrl(url), undefined, url);
  }
  assert.equal(navigationUrl('https://example.com'), 'https://example.com/');
  assert.equal(navigationUrl('about:blank'), 'about:blank');
});

test('private network access is an explicit server setting', async () => {
  assert.equal(await allowRequest('http://127.0.0.1/test', false), false);
  assert.equal(await allowRequest('http://127.0.0.1/test', true), true);
  assert.equal(await allowRequest('file:///tmp/test', true), false);
  assert.equal(await allowRequest('http://localhost', false), false);
});
