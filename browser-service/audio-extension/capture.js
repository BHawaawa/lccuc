let stream, context;
let generation = 0;
window.stopCapture = async () => {
  generation++;
  if (stream) stream.getTracks().forEach(track => track.stop());
  stream = null;
  if (context) await context.close();
  context = null;
};
window.startCapture = async tabId => {
  await window.stopCapture();
  const current = generation;
  const id = await chrome.tabCapture.getMediaStreamId({ targetTabId: tabId });
  stream = await navigator.mediaDevices.getUserMedia({ audio: { mandatory: { chromeMediaSource: 'tab', chromeMediaSourceId: id } }, video: false });
  for (const track of stream.getTracks()) track.onended = () => { if (current === generation) window.__lccucAudioFault().catch(() => {}); };
  context = new AudioContext({ sampleRate: 22050, sinkId: { type: 'none' } });
  await context.audioWorklet.addModule('pcm.js');
  const source = context.createMediaStreamSource(stream);
  const worklet = new AudioWorkletNode(context, 'lccuc-pcm');
  worklet.port.onmessage = event => {
    const bytes = new Uint8Array(event.data);
    let binary = ''; for (const byte of bytes) binary += String.fromCharCode(byte);
    if (current === generation) window.__lccucPCM(btoa(binary)).catch(() => {});
  };
  source.connect(worklet); worklet.connect(context.destination);
  await context.resume();
  return { state: context.state, sink: context.sinkId };
};
