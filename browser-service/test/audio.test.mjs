import test from 'node:test';
import assert from 'node:assert/strict';
import { BrowserAudio, BLOCK_BYTES, AUDIO_EXTENSION_ID, AUDIO_EXTENSION_PATH } from '../audio.mjs';
import { randomUUID } from 'node:crypto';

test('PCM framing keeps sample boundaries, bounds backlog and resumes from a cursor', () => {
  const audio = new BrowserAudio('test', {});
  const block = Buffer.alloc(BLOCK_BYTES, 17);
  audio.accept(block.subarray(0, 123));
  assert.equal(audio.read(0).length, 8);
  audio.accept(Buffer.concat([block.subarray(123), block]));
  const initial = audio.read(0);
  assert.equal(initial.length, 8 + 2 * BLOCK_BYTES);
  const sequence = Number(initial.readBigInt64BE());
  assert.equal(audio.read(sequence).length, 8);
  audio.accept(block);
  assert.equal(audio.read(sequence).length, 8 + BLOCK_BYTES);
  audio.accept(Buffer.alloc(BLOCK_BYTES * 40));
  assert.equal(audio.blocks.length, 20);
  assert.equal(audio.read(sequence).length, 8 + BLOCK_BYTES * 5);
});

test('headless tab audio without host output: capture, recovery, and failure isolation', { timeout: 45000 }, async () => {
  const { chromium } = await import('playwright');
  const { mkdtemp } = await import('node:fs/promises');
  const { tmpdir } = await import('node:os');
  const { join } = await import('node:path');
  const context = await chromium.launchPersistentContext(await mkdtemp(join(tmpdir(), 'lccuc-no-soundcard-')), {
    channel: 'chromium', headless: true, ignoreDefaultArgs: ['--disable-extensions', '--mute-audio'],
    args: [`--disable-extensions-except=${AUDIO_EXTENSION_PATH}`, `--load-extension=${AUDIO_EXTENSION_PATH}`,
      `--allowlisted-extension-id=${AUDIO_EXTENSION_ID}`, '--disable-audio-output', '--autoplay-policy=no-user-gesture-required']
  });
  const audio = new BrowserAudio(randomUUID(), { audioEnabled: true }); audio.attach(context);
  const target = await context.newPage();
  try {
    await target.goto('data:text/html,<title>shared page</title>');
    await audio.capture(target);
    assert.equal(audio.ready, true, audio.error);
    await target.evaluate(async () => {
      const audio = new AudioContext(); const tone = audio.createOscillator();
      tone.frequency.value = 440; const stereo = audio.createChannelMerger(2); tone.connect(stereo, 0, 0); stereo.connect(audio.destination); tone.start(); await audio.resume(); window.audio = audio;
    });
    async function audible() {
      for (let attempt = 0; attempt < 40; attempt++) {
        await new Promise(resolve => setTimeout(resolve, 100));
        const pcm = audio.read(0);
        for (let i = 8; i + 1 < pcm.length; i += 2) if (Math.abs(pcm.readInt16LE(i)) > 1000) return true;
      }
      return false;
    }
    assert.ok(await audible(), 'tab PCM must be audible while host audio output is disabled');
    const stereoPcm = audio.read(0); let leftPeak = 0, rightPeak = 0;
    for (let offset = 8; offset + 3 < stereoPcm.length; offset += 4) {
      leftPeak = Math.max(leftPeak, Math.abs(stereoPcm.readInt16LE(offset)));
      rightPeak = Math.max(rightPeak, Math.abs(stereoPcm.readInt16LE(offset + 2)));
    }
    assert.ok(leftPeak > 1000 && rightPeak < 10, `Stereo channel separation must survive capture: ${leftPeak}/${rightPeak}`);
    const oldCapture = audio.page;
    await oldCapture.close();
    assert.equal(audio.ready, false);
    await audio.recover();
    assert.equal(audio.ready, true, audio.error);
    assert.ok(await audible(), 'audio resumes on the same target after capture-page failure');
    assert.equal(await target.title(), 'shared page', 'audio restart must not reload the shared page');
    await audio.page.close();
    const realContext = audio.context;
    audio.context = { newPage: async () => { throw new Error('injected capture failure'); } };
    await audio.recover();
    assert.equal(audio.ready, false);
    assert.match(audio.error, /injected capture failure/);
    assert.equal(await target.title(), 'shared page', 'audio failures must leave browser interaction working');
    audio.context = realContext; audio.retryAfter = 0;
    await audio.recover();
    assert.ok(await audible(), 'capture automatically recovers after a transient failure');
  } finally { await audio.close(); await context.close(); }
});
