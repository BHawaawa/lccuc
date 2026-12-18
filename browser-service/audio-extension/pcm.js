class Pcm extends AudioWorkletProcessor {
  constructor() { super(); this.samples = new Int16Array(4410); this.offset = 0; }
  process(inputs) {
    const channels = inputs[0];
    const count = channels[0]?.length || 128;
    for (let i = 0; i < count; i++) {
      for (let side = 0; side < 2; side++) {
        const value = (channels[side] || channels[0])?.[i] || 0;
        this.samples[this.offset++] = Math.round(Math.max(-1, Math.min(1, value)) * 32767);
      }
      if (this.offset === this.samples.length) {
        this.port.postMessage(this.samples.buffer, [this.samples.buffer]);
        this.samples = new Int16Array(4410); this.offset = 0;
      }
    }
    return true;
  }
}
registerProcessor('lccuc-pcm', Pcm);
