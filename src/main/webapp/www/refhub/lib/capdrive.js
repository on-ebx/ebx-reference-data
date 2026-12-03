/* capture driver for the v3 video: every animated view of the Reference Data Hub */
(function () {
  const sleep = ms => new Promise(r => setTimeout(r, ms));
  const F = 1000 / 15;                       // capture at 15 fps, interpolated to 30 later
  const tab = async t => { document.querySelector(`[data-tab=${t}]`).click(); await sleep(2500); __freeze(); };
  const act = async (fn, wait) => { const r = fn(); if (r && r.then) await r; await sleep(wait || 600); __freeze(); };
  const shoot = (c, n, ms) => __shoot(c, n, ms || F);
  const hold = (c, n) => __shoot(c, n, F);
  const sun = code => { const p = [...document.querySelectorAll('#sun path')].find(p => p.__data__ && String(p.__data__.data.code) === code); if (p) p.dispatchEvent(new MouseEvent('click', { bubbles: true })); return !!p; };
  window.__clipCounts = {};
  const clip = async (name, body) => { const before = __capLog.length; window.__capStatus = 'clip ' + name; await body(name); __clipCounts[name] = __capLog.length - before; };
  window.__CLIPS = {
    sources: async c => { await tab('sources'); window.__scrollY = 0; await hold(c, 18);
      const b = document.querySelector('[data-sim="1298"]'); await act(() => b.click(), 300); await hold(c, 6);
      for (let i = 0; i < 60 && /Simulating/.test(b.innerHTML); i++) await sleep(500); __freeze(); await hold(c, 14);
      const link = document.querySelector('#res-' + b.dataset.sid + ' .planlink'); if (link) { await act(() => link.click(), 400); await shoot(c, 10); await hold(c, 22);
        const q = document.getElementById('planq'); q.value = "'BR'"; q.dispatchEvent(new Event('input')); __freeze(); await hold(c, 12);
        const d = document.querySelector('#plist details'); if (d) { d.open = true; } await hold(c, 22); closePlan(); __step(400); } },
    map_metric: async c => { await tab('map'); await act(() => setMetric('continent'), 1500); await shoot(c, 14);
      for (const m of ['LegalForm', 'Subdivision', 'RegistrationAuthority', 'continent']) { await act(() => document.querySelector(`#metrics [data-m=${m}]`).click(), 1500); await shoot(c, 16); await hold(c, 10); } },
    map_country: async c => { await act(() => setMetric('continent'), 1200); await shoot(c, 4);
      await act(() => selectCountry('FR', true), 1500); await shoot(c, 18); await hold(c, 14);
      await act(() => showRegions('FR'), 2500); await shoot(c, 24); await hold(c, 10);
      await act(() => { const p = [...document.querySelectorAll('#regmap path')].find(p => p.__data__ && p.__data__._hub && p.__data__._hub.code === 'FR-33'); if (p) p.dispatchEvent(new MouseEvent('click', { bubbles: true })); }, 400); await hold(c, 16);
      await act(() => hideRegions(), 400); await shoot(c, 6);
      await act(() => selectCountry('BR', true), 1500); await shoot(c, 18); await hold(c, 14); },
    currencies: async c => { await tab('cur'); await shoot(c, 10); for (const k of ['EUR', 'XOF', 'USD']) { await act(() => selectCurrency(k), 900); await shoot(c, 14); await hold(c, 12); } },
    fx: async c => { await tab('fx'); ['fxtable', 'fxgrid'].forEach(id => { const e = document.getElementById(id); if (e) e.style.display = 'none'; }); await shoot(c, 75, F); for (const r of ['31', '92', '183', '366']) { await act(() => document.querySelector(`#ranges [data-r="${r}"]`).click(), 500); await shoot(c, 12); await hold(c, 6); }
      await act(() => { const a = document.getElementById('amt'); a.value = '250000'; a.dispatchEvent(new Event('input')); }, 300); await hold(c, 12); },
    languages: async c => { await tab('lang'); await shoot(c, 10); for (const k of ['es', 'ar', 'fr']) { await act(() => selectLanguage(k), 900); await shoot(c, 14); await hold(c, 10); } },
    cls_naics: async c => { await tab('cls'); await act(() => openSystem('n2012'), 4000); await shoot(c, 14);
      for (const k of ['33', '336', '3361']) { await act(() => sun(k), 200); await shoot(c, 12); await hold(c, 8); } await act(() => sun('336111'), 200); await hold(c, 14); },
    cls_icd: async c => { await act(() => openSystem('icd'), 30000); await shoot(c, 16);
      for (const k of ['CH01', 'A75', 'A77']) { await act(() => sun(k), 200); await shoot(c, 12); await hold(c, 8); } await act(() => sun('A77.0'), 200); await hold(c, 14); },
    cls_ta: async c => { await act(() => openSystem('ta'), 3000); await shoot(c, 14); await act(() => sun('IMM'), 200); await shoot(c, 12); await hold(c, 8); await act(() => sun('AVEL'), 200); await shoot(c, 12); await hold(c, 16); },
    cls_gics: async c => { await act(() => openSystem('gics'), 4000); await shoot(c, 12); },
    cls_diff: async c => { await act(() => openSystem('diff'), 4000); await shoot(c, 24); await hold(c, 14); }
  };
  window.__runAll = async (names) => { window.__capStatus = 'start'; try { for (const n of names) await clip('v3_' + n, __CLIPS[n]); window.__capStatus = 'done'; } catch (e) { window.__capStatus = 'error ' + e.message; } };
})();
