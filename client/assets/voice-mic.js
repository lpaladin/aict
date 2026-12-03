class MicFrames extends AudioWorkletProcessor {
  constructor() {
    super();
    this.frame = new Int16Array(320);
    this.offset = 0;
    this.port.onmessage = () => {
      if (this.offset) this.send();
      this.port.postMessage('flushed');
    };
  }

  send() {
    this.port.postMessage(this.frame.buffer, [this.frame.buffer]);
    this.frame = new Int16Array(320);
    this.offset = 0;
  }

  process(inputs) {
    for (const sample of inputs[0]?.[0] ?? []) {
      this.frame[this.offset++] = Math.max(-32768, Math.min(32767, Math.round(sample * 32768)));
      if (this.offset === this.frame.length) this.send();
    }
    return true;
  }
}

registerProcessor('mic-frames', MicFrames);
