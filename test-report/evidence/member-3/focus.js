const puppeteer = require('puppeteer-core');
(async () => {
  const b = await puppeteer.launch({ executablePath: '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', headless: 'new' });
  const p = await b.newPage();
  p.on('response', r => { if (r.status() === 404) console.log('404:', r.url()); });
  await p.goto('http://localhost:18081/admin.html', { waitUntil: 'networkidle0' });
  for (let i = 0; i < 3; i++) await p.keyboard.press('Tab');
  console.log('focused:', await p.evaluate(() => document.activeElement.id || document.activeElement.textContent.trim()),
    await p.evaluate(() => { const s = getComputedStyle(document.activeElement); return s.outlineStyle + ' ' + s.outlineWidth + ' ' + s.outlineColor; }));
  await p.screenshot({ path: process.argv[2], clip: { x: 0, y: 0, width: 1280, height: 260 } });
  await b.close();
})();
