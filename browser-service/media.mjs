// Once a seekable video is handed over, the shared document keeps its controls and clock.
export async function describeMedia(page, readyKey = null, canLoadLocally = async () => true) {
  const candidate = readyKey ? await page.evaluate(readyKey => {
    const video = [...document.querySelectorAll('video')].find(v => v.readyState >= 2 && !v[Symbol.for('lccuc.mediaClock')] && globalThis.__lccucMediaIds?.get(v)?.key === readyKey);
    return video?.currentSrc;
  }, readyKey).catch(() => null) : null;
  const approvedSource = candidate && /^https?:\/\//.test(candidate) && await canLoadLocally(candidate) ? candidate : null;
  return page.evaluate(({ readyKey, approvedSource }) => {
    const key = Symbol.for('lccuc.mediaClock');
    const videos = [...document.querySelectorAll('video')];
    const visible = videos.filter(video => {
      const r = video.getBoundingClientRect();
      return r.width > 32 && r.height > 24 && getComputedStyle(video).visibility === 'visible';
    });
    const video = videos.find(video => video[key]) ?? visible[0];
    if (!video) return null;
    let clock = video[key];
    const rect = video.getBoundingClientRect(), css = getComputedStyle(video);
    const drawable = visible.length === 1 && visible[0] === video && rect.left >= 0 && rect.top >= 0 &&
      rect.right <= innerWidth && rect.bottom <= innerHeight && css.transform === 'none' &&
      ['contain', 'fill', 'cover'].includes(css.objectFit) &&
      [[.1,.1],[.9,.1],[.5,.5],[.1,.9],[.9,.9]].every(([x,y]) => {
        const hit = document.elementFromPoint(rect.left + rect.width * x, rect.top + rect.height * y);
        return hit === video || !!clock?.bar?.contains(hit);
      });
    if (!clock && (!drawable || !/^https?:\/\//.test(video.currentSrc) || video.currentSrc.length > 4096 ||
        video.mediaKeys || video.readyState < 2 || !Number.isFinite(video.duration) || video.duration <= 0 ||
        [...document.querySelectorAll('audio')].some(audio => !audio.paused && !audio.muted))) return null;
    globalThis.__lccucMediaIds ??= new WeakMap();
    let identity = globalThis.__lccucMediaIds.get(video);
    if (identity?.source !== video.currentSrc) {
      identity = { source: video.currentSrc, key: globalThis.crypto?.randomUUID?.() ?? `${Date.now()}-${Math.random()}` };
      globalThis.__lccucMediaIds.set(video, identity);
    }
    if (clock) {
      if (identity.key === readyKey) clock.renew();
      if (readyKey === '' || (readyKey && readyKey !== identity.key)) {
        clock.restore();
        return null;
      }
    }
    if (!clock && identity.key === readyKey && video.currentSrc === approvedSource && video.seekable.length) clock = installClock();
    const controls = clock?.layout(rect, drawable) ?? 0;
    return { key: identity.key, source: video.currentSrc, time: video.currentTime,
      paused: video.paused || video.ended, rate: video.playbackRate, duration: video.duration, loop: video.loop,
      muted: video.muted, volume: video.volume, sampledAt: Date.now(), offloaded: !!clock, visible: drawable,
      controls, nativeControls: video.controls, x: rect.left / innerWidth, y: rect.top / innerHeight, width: rect.width / innerWidth, height: rect.height / innerHeight,
      pixelWidth: Math.max(32, Math.min(1280, Math.ceil(rect.width))), pixelHeight: Math.max(24, Math.min(720, Math.ceil(rect.height))),
      videoWidth: video.videoWidth, videoHeight: video.videoHeight,
      fit: css.objectFit, position: css.objectPosition };

    function installClock() {
      const source = video.currentSrc, duration = video.duration, seekable = video.seekable;
      const intrinsicWidth = video.videoWidth, intrinsicHeight = video.videoHeight;
      const originalSrc = video.getAttribute('src'), originalControls = video.controls;
      const background = video.style.backgroundColor;
      const proto = HTMLMediaElement.prototype;
      let time = video.currentTime, rate = video.playbackRate, paused = video.paused, stamp = performance.now();
      let bar, toggle, seekBar;
      let lease = performance.now() + 4000;
      const emit = type => queueMicrotask(() => video.dispatchEvent(new Event(type)));
      const position = () => {
        const current = time + (paused ? 0 : (performance.now() - stamp) / 1000 * rate);
        return video.loop ? current % duration : Math.min(current, duration);
      };
      const setTime = value => { time = Math.max(0, Math.min(duration, value)); stamp = performance.now(); };
      const setPaused = value => {
        if (paused === value) return;
        setTime(position()); paused = value;
        for (const event of paused ? ['pause'] : ['play', 'playing']) emit(event);
      };
      const play = () => { if (position() >= duration) setTime(0); setPaused(false); return Promise.resolve(); };
      const seek = value => {
        if (!Number.isFinite(Number(value))) throw new TypeError('Invalid media time');
        setTime(Number(value));
        for (const event of ['seeking', 'timeupdate', 'seeked']) emit(event);
      };
      const virtual = {
        currentSrc: { get: () => source }, duration: { get: () => duration }, seekable: { get: () => seekable },
        currentTime: { get: position, set: seek }, paused: { get: () => paused },
        ended: { get: () => !video.loop && position() >= duration }, error: { get: () => null },
        readyState: { get: () => 4 }, networkState: { get: () => 1 },
        videoWidth: { get: () => intrinsicWidth }, videoHeight: { get: () => intrinsicHeight },
        playbackRate: { get: () => rate, set: value => {
          if (!Number.isFinite(Number(value)) || value <= 0) return;
          setTime(position()); rate = Number(value); emit('ratechange');
        } },
        play: { value: play }, pause: { value: () => setPaused(true) }, fastSeek: { value: seek },
        load: { value: () => { release(); proto.load.call(video); } }
      };
      // Leave player frameworks with their own media API overrides on the compatibility path.
      if (Object.keys(virtual).some(property => Object.hasOwn(video, property))) return null;
      const suppress = event => { if (event.isTrusted) event.stopImmediatePropagation(); };
      const decoderEvents = ['abort', 'emptied', 'error', 'pause', 'timeupdate', 'durationchange', 'resize'];
      for (const event of decoderEvents) video.addEventListener(event, suppress, true);
      for (const [property, descriptor] of Object.entries(virtual)) {
        Object.defineProperty(video, property, { ...descriptor, configurable: true });
      }
      // An empty src prevents Chromium from selecting the original <source> children.
      video.setAttribute('src', '');
      video.controls = false;
      video.style.backgroundColor = '#000';
      if (originalControls) {
        bar = document.createElement('div');
        bar.style.cssText = 'position:fixed;z-index:2147483646;display:flex;align-items:center;gap:6px;padding:0 5px;box-sizing:border-box;background:#171717;color:white;';
        toggle = document.createElement('button'); toggle.type = 'button';
        toggle.onclick = () => paused ? play() : setPaused(true);
        seekBar = document.createElement('input'); seekBar.type = 'range'; seekBar.min = '0'; seekBar.max = String(duration); seekBar.step = '.01';
        seekBar.style.cssText = 'min-width:0;flex:1'; seekBar.setAttribute('aria-label', 'Playback position');
        seekBar.oninput = () => seek(seekBar.valueAsNumber);
        bar.append(toggle, seekBar); document.documentElement.append(bar);
      }
      function release() {
        observer.disconnect(); clearInterval(ticker); bar?.remove(); delete video[key];
        for (const event of decoderEvents) video.removeEventListener(event, suppress, true);
        for (const property of Object.keys(virtual)) delete video[property];
        if (video.isConnected && video.getAttribute('src') === '') {
          if (originalSrc === null) video.removeAttribute('src'); else video.setAttribute('src', originalSrc);
        }
        video.controls = originalControls;
        video.style.backgroundColor = background;
      }
      const observer = new MutationObserver(records => {
        if (video.getAttribute('src') !== '' || records.some(record => record.target !== video || record.type === 'childList')) release();
      });
      observer.observe(video, { attributeFilter: ['src'], childList: true, subtree: true });
      function restore() {
        const resumeTime = position(), resumeRate = rate, resumePlaying = !paused;
        release();
        video.addEventListener('loadedmetadata', () => {
          video.currentTime = Math.min(resumeTime, video.duration);
          video.playbackRate = resumeRate;
          if (resumePlaying) void video.play().catch(() => {});
        }, { once: true });
        proto.load.call(video);
      }
      const ticker = setInterval(() => {
        if (!video.isConnected) { release(); return; }
        if (performance.now() > lease) { restore(); return; }
        if (paused) return;
        emit('timeupdate');
        if (video.ended) { setPaused(true); emit('ended'); }
      }, 250);
      return video[key] = { bar, restore, renew: () => { lease = performance.now() + 4000; }, layout: (bounds, visible) => {
        if (!bar) return 0;
        bar.style.display = visible ? 'flex' : 'none';
        bar.style.pointerEvents = visible ? 'auto' : 'none';
        if (!visible) return 0;
        const height = Math.min(30, bounds.height / 3);
        Object.assign(bar.style, { left: `${bounds.left}px`, top: `${bounds.bottom - height}px`, width: `${bounds.width}px`, height: `${height}px` });
        const label = paused ? 'Play' : 'Pause';
        if (toggle.textContent !== label) toggle.textContent = label;
        if (!seekBar.matches(':active')) seekBar.value = String(position());
        return height / bounds.height;
      } };
    }
  }, { readyKey, approvedSource }).catch(() => null);
}

export function playbackTarget(media, elapsed) {
  let time = media.time + (media.paused ? 0 : Math.max(0, elapsed) * media.rate);
  if (media.loop && media.duration > 0) time %= media.duration;
  return Math.max(0, Math.min(time, Math.max(0, media.duration - .02)));
}
