// BrowScript-compatible YAML test runner on playwright-core + the SYSTEM chromium
// (no browser download). Implements the spec/BrowScript DSL subset: goto, fill, click, has, no.
import { chromium } from 'playwright-core';
import { load } from 'js-yaml';
import fs from 'node:fs';

const tests = load(fs.readFileSync(process.argv[2], 'utf8'));
const browser = await chromium.launch({
  executablePath: '/usr/bin/chromium', headless: true, args: ['--no-sandbox', '--disable-gpu']
});
let failures = 0;
for (const [name, steps] of Object.entries(tests)) {
  const page = await browser.newPage();
  try {
    for (const step of steps) {
      if (step.goto) await page.goto(step.goto, { waitUntil: 'load' });
      if (step.fill) for (const [sel, val] of Object.entries(step.fill)) await page.fill(sel, val);
      if (step.click) await page.click(step.click);
      if (typeof step.has === 'string') await page.waitForSelector(step.has, { timeout: 5000 });
      else if (step.has && typeof step.has === 'object') for (const [sel, txt] of Object.entries(step.has)) {
        const el = await page.waitForSelector(sel, { timeout: 5000 });
        const actual = ((await el.textContent()) || '').trim();
        if (!actual.includes(txt)) throw new Error(`has ${sel}="${txt}" but got "${actual}"`);
      }
      if (step.no) {
        await page.waitForSelector(step.no, { state: 'detached', timeout: 5000 }).catch(() => {
          throw new Error(`expected no ${step.no} but it is present`);
        });
      }
    }
    console.log(`PASS  ${name}`);
  } catch (e) {
    failures++; console.log(`FAIL  ${name}: ${e.message}`);
  }
  await page.close();
}
await browser.close();
console.log(failures === 0 ? '\nALL TESTS PASSED' : `\n${failures} TEST(S) FAILED`);
process.exit(failures ? 1 : 0);
