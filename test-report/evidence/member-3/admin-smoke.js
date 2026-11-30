const puppeteer = require('puppeteer-core');
const out = process.argv[2];
const base = 'http://localhost:18081';
const day = '2026-11-30';
const shot = async (page, name) => page.screenshot({ path: `${out}/${name}.png`, fullPage: true });
const log = [];
(async () => {
  const browser = await puppeteer.launch({ executablePath: '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', headless: 'new' });
  const page = await browser.newPage();
  page.on('console', m => { if (m.type() === 'error') log.push('console error: ' + m.text()); });
  page.on('pageerror', e => log.push('page error: ' + e.message));
  await page.setViewport({ width: 1280, height: 900 });
  await page.goto(base + '/admin.html', { waitUntil: 'networkidle0' });
  log.push('login form visible: ' + await page.$eval('#login-section', e => !e.hidden));

  // 键盘登录：Tab 到账号框、输入、Tab 到密码、回车提交
  await page.focus('#staff-username');
  await page.keyboard.type('admin');
  await page.keyboard.press('Tab');
  await page.keyboard.type('Admin@123');
  await page.keyboard.press('Enter');
  await page.waitForSelector('#staff-panel:not([hidden])');
  log.push('after login msg: ' + await page.$eval('#admin-msg', e => e.textContent));

  await page.$eval('#range-from', e => e.value = '2026-12-01');
  await page.$eval('#range-to', e => e.value = '2026-12-03');
  await page.click('#range-form button[type=submit]');
  await page.waitForFunction(() => document.querySelectorAll('#room-grid td.cell').length === 9);
  log.push('grid cells: ' + await page.$$eval('#room-grid td.cell', c => c.length));
  await shot(page, `TC-DS-UI-STAFF_${day}_01-room-grid`);

  // 点 room 1 / 2026-12-01（seed 订单 R20261118001 占用）→ 改成不可售
  await page.click('#room-grid button[data-room="1"][data-date="2026-12-01"]');
  await page.select('#update-status', 'BLOCKED');
  await page.click('#update-form button[type=submit]');
  await page.waitForSelector('#conflict-box:not([hidden])');
  log.push('conflict list: ' + await page.$eval('#conflict-list', e => e.textContent));
  log.push('focus after conflict: ' + await page.evaluate(() => document.activeElement.id));
  const before = await (await fetch(base + '/api/rooms/search?checkIn=2026-12-03&checkOut=2026-12-04&roomCount=1')).text();
  await shot(page, `TC-FR-19_${day}_02-conflict-confirm`);

  await page.click('#conflict-confirm');
  await page.waitForFunction(() => document.querySelector('#admin-msg').textContent.includes('已保存'));
  log.push('after confirm msg: ' + await page.$eval('#admin-msg', e => e.textContent));
  await page.waitForFunction(() => document.querySelector('#room-grid button[data-room="1"][data-date="2026-12-01"]').textContent.includes('不可售'));
  log.push('cell now: ' + await page.$eval('#room-grid button[data-room="1"][data-date="2026-12-01"]', e => e.textContent));
  await shot(page, `TC-FR-07_${day}_03-after-confirm`);

  // 订单：选择 R20261118001 → 改为已入住
  await page.waitForSelector('#booking-list button[data-booking]');
  await page.click('#booking-list button[data-booking="R20261118001"]');
  await page.select('#op-status', 'CHECKED_IN');
  await page.click('#op-status-btn');
  await page.waitForFunction(() => document.querySelector('#admin-msg').textContent.includes('已入住'));
  log.push('status msg: ' + await page.$eval('#admin-msg', e => e.textContent));
  // 退款超额 → 错误提示
  await page.type('#op-refund-amount', '99999');
  await page.click('#op-refund-btn');
  await page.waitForFunction(() => document.querySelector('#admin-msg').className.includes('error'));
  log.push('refund error msg: ' + await page.$eval('#admin-msg', e => e.textContent));
  await shot(page, `TC-FR-20_${day}_04-bookings-refund-error`);

  // 键盘焦点可见
  await page.focus('#op-status-btn');
  const outline = await page.$eval('#op-status-btn', e => getComputedStyle(e).outlineStyle + ' ' + getComputedStyle(e).outlineWidth);
  log.push('focus outline on keyboard focus: ' + outline);
  // 44px
  const small = await page.$$eval('button, input, select', els => els.filter(e => e.offsetParent && (e.getBoundingClientRect().height < 44)).map(e => e.id || e.textContent.trim()));
  log.push('controls under 44px tall: ' + JSON.stringify(small));

  // 200%：1280 宽窗口放大 200% = 640 CSS px 视口
  await page.setViewport({ width: 640, height: 900, deviceScaleFactor: 2 });
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth > window.innerWidth + 1);
  log.push('page wider than viewport at 200%: ' + overflow);
  await shot(page, `TC-DS-UI-A11Y_${day}_05-zoom-200`);

  // 帮助页
  await page.setViewport({ width: 1280, height: 900 });
  await page.goto(base + '/help.html', { waitUntil: 'networkidle0' });
  await shot(page, `TC-DS-UI-A11Y_${day}_06-help`);

  await browser.close();
  console.log(log.join('\n'));
})().catch(e => { console.error('FAILED', e); console.log(log.join('\n')); process.exit(1); });
