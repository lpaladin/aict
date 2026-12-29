(() => {
  if (window.aictVoiceCall?.active) {
    window.aictVoiceCall.stop();
    return true;
  }
  const chat = window.aictVoiceChat;
  const thread = chat?.current();
  if (!thread) return false;

  const composer = document.querySelector('.composer-shell');
  if (!composer?.parentNode) return false;
  const panel = document.createElement('section');
  panel.setAttribute('aria-label', 'AICT 语音通话');
  panel.style.cssText = 'box-sizing:border-box;width:100%;max-width:780px;margin:0 auto;border:1px solid var(--line);border-radius:18px;padding:12px 14px;background:var(--paper,Canvas);color:var(--ink,CanvasText);display:flex;align-items:center;gap:14px';
  const details = document.createElement('div');
  details.style.cssText = 'flex:1;min-width:0';
  const title = document.createElement('div');
  title.style.cssText = 'font-size:14px;font-weight:650';
  title.textContent = 'AICT 语音通话';
  const status = document.createElement('div');
  status.setAttribute('aria-live', 'polite');
  status.style.cssText = 'font-size:13px;margin-top:3px;max-height:4em;overflow:auto;overflow-wrap:anywhere';
  status.textContent = '正在接通…';
  const speakerButton = document.createElement('button');
  speakerButton.type = 'button';
  speakerButton.textContent = '免提';
  speakerButton.setAttribute('aria-pressed', 'false');
  speakerButton.disabled = true;
  speakerButton.style.cssText = 'min-width:52px;min-height:44px;flex:none;padding:0 8px;border:1px solid var(--line);border-radius:12px;background:transparent;color:inherit;font:inherit';
  const hangup = document.createElement('button');
  hangup.type = 'button';
  hangup.textContent = '挂断';
  hangup.style.cssText = 'min-width:72px;min-height:44px;flex:none;border:0;border-radius:12px;background:#b42318;color:white;font:inherit';
  details.append(title, status);
  panel.append(details, speakerButton, hangup);
  let speakerRequest = false;
  speakerButton.onclick = () => { speakerRequest = true; speakerButton.disabled = true; };

  const approval = document.getElementById('approval');
  const display = composer.style.getPropertyValue('display');
  const displayPriority = composer.style.getPropertyPriority('display');
  composer.before(panel);
  composer.style.setProperty('display', 'none', 'important');

  let microphone, context, socket, source, timer, speechTimer, job, spoken = '', utterance = '';
  let muted = false, speaking = false, workTimer;
  let cueUntil = 0, cueLevel = 0.27;
  let active = true, ready = false, serial = 0, replyId, starting = false, interrupted = false;
  const early = [], queue = [], streamed = new Set();
  const playback = new Set();
  let nextAudioTime = 0;
  const format = text => text
    .replace(/\[([^\]]+)\]\([^)]+\)/g, '$1')
    .replace(/https?:\/\/\S+/g, '')
    .replace(/[*#`_]/g, '').trim();
  function matchCueLevel(buffer) {
    const samples = buffer.getChannelData(0);
    const frameSize = Math.round(buffer.sampleRate * 0.02);
    let power = 0, count = 0;
    for (let offset = 0; offset + frameSize <= samples.length; offset += frameSize) {
      let energy = 0;
      for (let i = offset; i < offset + frameSize; i++) energy += samples[i] ** 2;
      if (energy / frameSize < 0.0004) continue;
      power += energy;
      count += frameSize;
    }
    if (count) cueLevel = Math.max(0.12, Math.min(0.55, 1.7 * Math.sqrt(power / count)));
  }

  function cue(pitches) {
    if (context?.state !== 'running') return;
    let t = Math.max(context.currentTime, cueUntil);
    for (const pitch of pitches) {
      const oscillator = context.createOscillator();
      const gain = context.createGain();
      oscillator.frequency.value = pitch;
      gain.gain.setValueAtTime(0.0001, t);
      gain.gain.exponentialRampToValueAtTime(cueLevel, t + 0.008);
      gain.gain.setValueAtTime(cueLevel, t + 0.050);
      gain.gain.exponentialRampToValueAtTime(0.0001, t + 0.068);
      oscillator.connect(gain).connect(context.destination);
      oscillator.onended = () => { oscillator.disconnect(); gain.disconnect(); };
      oscillator.start(t);
      oscillator.stop(t + 0.07);
      t += 0.083;
    }
    cueUntil = t;
    return t;
  }

  function workingSound() {
    if (!active || !(starting || replyId) || playback.size || (approval && !approval.hidden)) return;
    cue([440]);
  }

  function settleVoice() {
    if (!active || !ready || starting || replyId || job || queue.length || playback.size || utterance) return;
    if (speaking) {
      speaking = false;
      cue([880, 659]);
    }
    cue([523, 784]);
    status.textContent = '请说话';
  }

  function clearSpeech() {
    clearTimeout(speechTimer);
    spoken = '';
    queue.length = 0;
    if (job && socket?.readyState === WebSocket.OPEN) socket.send(JSON.stringify({type: 'cancel'}));
    job = null;
    for (const audio of playback) audio.stop();
    playback.clear();
    nextAudioTime = 0;
  }
  function hangUp() {
    if (!active) return;
    active = false;
    clearTimeout(timer);
    clearInterval(workTimer);
    chat.unsubscribe(onChat);
    document.removeEventListener('visibilitychange', onVisibility);
    window.removeEventListener('pagehide', hangUp);
    clearSpeech();
    socket?.close();
    microphone?.getTracks().forEach(track => track.stop());
    context?.close().catch(() => {});
    composer.style.setProperty('display', display, displayPriority);
    panel.remove();
    window.aictVoiceCall = null;
  }
  function fail(message) {
    hangUp();
    window.alert(message);
  }
  function onVisibility() { if (document.hidden) hangUp(); }
  function synthesizeNext() {
    if (!active || job || !queue.length || playback.size >= 2) return;
    const text = queue.shift();
    job = ++serial;
    socket.send(JSON.stringify({type: 'tts', id: job, text}));
  }
  function sentenceEnd(text, idle) {
    for (const match of text.matchAll(/[。！？!?]+|\n+|\./g)) {
      const end = match.index + match[0].length;
      if (match[0] !== '.') return end;
      if (end === text.length ? !idle : !/[\s"”’')\]]/.test(text[end])) continue;
      const word = text.slice(0, end).match(/[A-Za-z.]+$/)?.[0] || '';
      if (/^[A-Za-z]\.$/.test(word) || /^(?:Mr|Mrs|Ms|Dr|Prof|Sr|Jr|vs|e\.g|i\.e)\.$/i.test(word)) continue;
      return end;
    }
    return 0;
  }
  function phraseEnd(text, idle) {
    const firstAudio = nextAudioTime === 0;
    const limit = firstAudio ? 60 : 96;
    const tentative = text.slice(0, limit);
    for (const match of tentative.matchAll(/[，、；：,;:]/g)) {
      if (match.index >= (firstAudio ? 9 : 14) && (idle || text.length >= (firstAudio ? 16 : 28))) return match.index + 1;
    }
    if (text.length < limit && !(idle && text.length >= (firstAudio ? 14 : 24))) return 0;
    // Wait for the next delta rather than splitting a trailing English word on a pause.
    if (idle && text.length < limit && /[A-Za-z0-9]$/.test(tentative)) {
      const boundary = tentative.lastIndexOf(' ');
      return boundary >= 14 ? boundary + 1 : 0;
    }
    const whitespace = tentative.lastIndexOf(' ');
    return whitespace > 12 ? whitespace + 1 : tentative.length;
  }
  function queueSpeech(flush = false, idle = false) {
    clearTimeout(speechTimer);
    while (spoken) {
      const sentence = sentenceEnd(spoken, idle || flush);
      const end = Math.min(
        (sentence && sentence <= 96 ? sentence : phraseEnd(spoken, idle) || sentence) ||
        (flush ? spoken.length : 0), 175
      );
      if (!end) break;
      const text = format(spoken.slice(0, end));
      spoken = spoken.slice(end).trimStart();
      if (/[\p{L}\p{N}]/u.test(text)) queue.push(text);
    }
    synthesizeNext();
    if (spoken && !idle && !flush) speechTimer = setTimeout(() => queueSpeech(false, true), nextAudioTime === 0 ? 240 : 380);
  }
  async function play(data) {
    const id = new DataView(data).getUint32(0);
    if (job !== id) return;
    const buffer = await context.decodeAudioData(data.slice(4));
    if (!active || job !== id) return;
    matchCueLevel(buffer);
    job = null;
    const audio = context.createBufferSource();
    audio.buffer = buffer;
    audio.connect(context.destination);
    playback.add(audio);
    audio.onended = () => {
      playback.delete(audio);
      if (!active) return;
      synthesizeNext();
      if (!playback.size && !job && !queue.length) {
        if (replyId) status.textContent = 'AICT 正在回答…';
        else settleVoice();
      }
    };
    if (!speaking) {
      speaking = true;
      cue([659, 880]);
    }
    const start = Math.max(nextAudioTime, cueUntil, context.currentTime);
    audio.start(start);
    nextAudioTime = start + buffer.duration;
    status.textContent = 'AICT 正在说话';
    synthesizeNext();
  }
  function interrupt() {
    if (interrupted || (!replyId && !starting && !job && !playback.size && !queue.length)) return;
    interrupted = true;
    if (speaking) cue([880, 659]);
    speaking = false;
    clearSpeech();
    if (replyId) chat.interrupt(thread, replyId).catch(() => {});
  }
  async function submit() {
    if (!utterance || replyId || starting || !active) return;
    const text = utterance;
    utterance = '';
    starting = true;
    cue([784, 523]);
    interrupted = false;
    streamed.clear();
    status.textContent = 'AICT 正在回答…';
    try {
      const id = await chat.send(thread, text);
      if (!active) return;
      replyId = id;
      starting = false;
      if (interrupted) chat.interrupt(thread, id).catch(() => {});
      for (const message of early.splice(0)) onChat(message);
    } catch (error) {
      if (active) fail(error.message);
    }
  }
  function onChat(message) {
    if (!active) return;
    if (chat.current() !== thread || message.method === 'aict/disconnected') {
      hangUp();
      return;
    }
    const p = message.params || {};
    const id = p.turnId || p.turn?.id;
    if (p.threadId !== thread || !id) return;
    if (starting) { early.push(message); return; }
    if (!replyId || id !== replyId) return;
    if (message.method === 'item/agentMessage/delta' && !interrupted) {
      streamed.add(p.itemId);
      spoken += p.delta;
      queueSpeech();
    }
    if (message.method === 'item/completed' && !interrupted && p.item?.type === 'agentMessage') {
      if (!streamed.has(p.item.id)) spoken += p.item.text || '';
      queueSpeech(true);
    }
    if (message.method === 'turn/completed') {
      replyId = null;
      if (!interrupted && p.turn.status === 'completed') queueSpeech(true);
      submit();
      settleVoice();
      if (p.turn.status === 'failed' && !starting && !playback.size) status.textContent = '回答失败，可以重试';
    }
  }

  async function start() {
    context = new AudioContext({sampleRate: 16000});
    await context.resume();
    if (!active) return;
    microphone = await navigator.mediaDevices.getUserMedia({
      audio: {channelCount: 1, echoCancellation: true, noiseSuppression: true, autoGainControl: true}
    });
    if (!active) { microphone.getTracks().forEach(track => track.stop()); return; }
    microphone.getAudioTracks().forEach(track => { track.enabled = !muted; });
    const worklet = URL.createObjectURL(new Blob([MIC_PROCESSOR], {type: 'text/javascript'}));
    try { await context.audioWorklet.addModule(worklet); }
    finally { URL.revokeObjectURL(worklet); }
    if (!active) return;
    socket = new WebSocket('ws://127.0.0.1:18770/call');
    socket.binaryType = 'arraybuffer';
    timer = setTimeout(() => fail('语音服务接通超时'), 12000);
    socket.onclose = () => { if (active) fail('语音连接已断开'); };
    socket.onmessage = ({data}) => {
      if (!active) return;
      if (typeof data !== 'string') { play(data).catch(() => { if (active) fail('音频播放失败'); }); return; }
      const message = JSON.parse(data);
      if (message.type === 'error') { fail(message.message); return; }
      if (message.type === 'tts-error' && message.id === job) { fail('语音合成失败'); return; }
      if (message.type === 'ready' && !ready) {
        ready = true;
        clearTimeout(timer);
        const mic = new AudioWorkletNode(context, 'mic-frames');
        source = context.createMediaStreamSource(microphone);
        source.connect(mic).connect(context.destination);
        mic.port.onmessage = ({data: frame}) => {
          if (socket.readyState !== WebSocket.OPEN || !active) return;
          if (socket.bufferedAmount > 128000) { fail('音频上传超时'); return; }
          socket.send(frame);
        };
        workTimer = setInterval(workingSound, 1750);
        settleVoice();
      }
      if ((message.type === 'partial' || message.type === 'final') && message.text?.trim()) {
        if (approval && !approval.hidden) return;
        interrupt();
        status.textContent = message.text;
        if (message.type === 'final') {
          utterance = [utterance, message.text].filter(Boolean).join(' ');
          submit();
        }
      }
    };
  }
  hangup.onclick = hangUp;
  chat.subscribe(onChat);
  document.addEventListener('visibilitychange', onVisibility);
  window.addEventListener('pagehide', hangUp);
  window.aictVoiceCall = {
    active: true, stop: hangUp,
    takeSpeakerRequest() {
      const pending = speakerRequest;
      speakerRequest = false;
      return pending;
    },
    setSpeaker(available, enabled, error) {
      speakerButton.disabled = !available || speakerRequest;
      speakerButton.setAttribute('aria-pressed', String(enabled));
      speakerButton.style.background = enabled ? 'var(--selected,#e5eaf4)' : 'transparent';
      if (error) status.textContent = error;
    },
    mute(value) {
      muted = value;
      microphone?.getAudioTracks().forEach(track => { track.enabled = !muted; });
    }
  };
  start().catch(error => { if (active) fail('无法接通语音：' + error.message); });
  return true;
})()
