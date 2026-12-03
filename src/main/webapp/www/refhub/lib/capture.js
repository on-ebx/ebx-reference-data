/* Reference Data Hub: frame-accurate UHD capture (only loaded with ?cap=1).
   A virtual clock drives d3 timers and pauses every CSS animation, each frame is rasterised in the
   page with html-to-image at 2x (3840x2160) and uploaded through the DAMA REST API. */
(function () {
  // animation frames from timers: an occluded window gets no requestAnimationFrame, d3 binds it at load
  const rafQ = []; window.requestAnimationFrame = cb => { rafQ.push(cb); return rafQ.length; }; window.cancelAnimationFrame = () => {};
  const runRaf = () => { const q = rafQ.splice(0); q.forEach(cb => { try { cb(performance.now()); } catch (e) {} }); };
  setInterval(runRaf, 250);
  let vt = performance.now();
  performance.now = () => vt;
  const advanceCss = ms => document.getAnimations().forEach(a => { try { if (a.playState !== 'paused') a.pause(); a.currentTime = (a.currentTime || 0) + ms; } catch (e) {} });
  window.__step = ms => { vt += ms; try { d3.timerFlush(); } catch (e) {} advanceCss(ms); };
  window.__freeze = () => advanceCss(0);
  // d3 caches its clock until the next animation frame: let one frame pass before flushing the timers
  window.__stepA = async ms => { vt += ms; runRaf(); try { d3.timerFlush(); } catch (e) {} runRaf(); advanceCss(ms); await new Promise(r => setTimeout(r, 0)); };
  window.__scrollY = 0;
  let fontCSS = null, seq = 0;
  const W = () => document.documentElement.clientWidth, H = () => Math.round(W() * 9 / 16), PR = () => 3840 / W();
  async function upload(blob, name) {
    const q = new URLSearchParams({ tablePath: '/root/Substance', primaryKey: 'CAFFEINE', fieldPath: '/structure' });
    const fd = new FormData(); fd.append('file', new File([blob], name, { type: 'image/jpeg' }));
    for (let i = 0; i < 3; i++) { const r = await fetch('/ebx-addon-dama/rest/v1/asset/BReferenceData/ReferenceDataHub:upload?' + q, { method: 'POST', body: fd }); if (r.ok) return; await new Promise(z => setTimeout(z, 800)); }
    throw new Error('upload failed ' + name);
  }
  const within = (p, ms) => Promise.race([p, new Promise((_, rej) => setTimeout(() => rej(new Error('timeout')), ms))]);
  window.__frame = async (clip) => { for (let k = 0; k < 4; k++) { try { return await within(frameOnce(clip), 30000); } catch (e) { window.__capErr = (window.__capErr || 0) + 1; } } throw new Error('frame failed'); };
  const frameOnce = async (clip) => {
    if (fontCSS === null) { try { fontCSS = await htmlToImage.getFontEmbedCSS(document.body); } catch (e) { fontCSS = ''; } }
    const url = await htmlToImage.toJpeg(document.body, { pixelRatio: PR(), width: W(), height: H(), quality: 0.92, backgroundColor: '#f5f5fa', fontEmbedCSS: fontCSS, cacheBust: false,
      filter: n => !(n.getAttribute && (n.tagName === 'path' || n.tagName === 'text') && (n.getAttribute('fill-opacity') === '0' || n.getAttribute('fill-opacity') === 0)),
      style: { marginTop: (-window.__scrollY) + 'px' } });
    const blob = await (await fetch(url)).blob();
    const name = `${clip}_${String(seq++).padStart(4, '0')}.jpg`;
    await upload(blob, name); window.__capLog.push(name); return name;
  };
  window.__capLog = [];
  window.__resetSeq = () => { seq = 0; };
  // shoot n frames, stepping ms between frames
  window.__shoot = async (clip, n, ms) => { for (let i = 0; i < n; i++) { await window.__frame(clip); await window.__stepA(ms); } };
  window.__hold = async (clip, n) => window.__shoot(clip, n, 1000 / 30);
})();
