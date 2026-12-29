(() => {
  const toggle = document.querySelector('#large-text');
  const key = 'aict.codex.largeText';
  try { toggle.checked = localStorage.getItem(key) === '1'; } catch {}
  function apply() {
    const list = document.querySelector('#messages');
    const bottom = list.scrollHeight - list.scrollTop - list.clientHeight < 48;
    document.documentElement.classList.toggle('large-text', toggle.checked);
    if (bottom) list.scrollTop = list.scrollHeight;
    window.dispatchEvent(new Event('resize'));
  }
  apply();
  toggle.onchange = () => {
    apply();
    try { localStorage.setItem(key, toggle.checked ? '1' : '0'); } catch {}
  };
  document.querySelector('#enter-call').onclick = () => {
    if (window.aictVoiceCall?.active) return document.querySelector('#settings').close();
    if (!window.aictVoiceChat?.current()) return alert('请先连接本机并打开一个对话，再进入语音通话。');
    document.querySelector('#settings').close();
    window.location.href = 'aict://voice/start';
  };
})();
