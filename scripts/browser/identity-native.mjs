// Only called by the disposable Keycloak fixture, with generated test credentials over stdin.
import assert from 'node:assert/strict';
import { chromium } from 'playwright';
import { mkdir } from 'node:fs/promises';
let input = '';
for await (const chunk of process.stdin) input += chunk;
const fixture = JSON.parse(input);
const browser = await chromium.launch({headless:true, executablePath:fixture.chrome || undefined});
const context = await browser.newContext();
const page = await context.newPage();
async function checkAlignment(form, selectors, width) {
  await form.evaluate(() => document.fonts.ready);
  await form.mouse.move(0, 0);
  const button = form.locator('#kc-form-buttons input[type="submit"]');
  const colors = await button.evaluate(el => {
    const style = getComputedStyle(el);
    return [style.backgroundColor, style.color];
  });
  assert.deepEqual(colors, ['rgb(11, 29, 58)', 'rgb(255, 255, 255)'], 'Readable primary action');
  const bounds = await form.evaluate(selectors => selectors.map(selector => {
    const { left, right } = document.querySelector(selector).getBoundingClientRect();
    return { left, right };
  }), selectors);
  for (const [i, box] of bounds.entries()) {
    assert.ok(Math.abs(box.left - bounds[0].left) < 2 && Math.abs(box.right - bounds[0].right) < 2,
      `${selectors[i]} does not align at ${width}px: ${JSON.stringify(bounds)}`);
  }
}

try {
  await mkdir(fixture.artifacts,{recursive:true});
  const destination = new URL(fixture.redirectUri);
  page.on('requestfailed', request => {
    const uri = new URL(request.url());
    console.error('Synthetic request failed:',uri.origin+uri.pathname);
  });
  await page.goto(fixture.origin + '/realms/bandup/protocol/openid-connect/auth?' + fixture.query);
  await page.locator('#username').waitFor();
  assert.ok(await page.locator('link[href*="bandup.css"]').count());
  for (const width of [320, 390, 767, 768, 1440]) {
    await page.setViewportSize({width,height:width === 320 ? 568 : width === 390 ? 844 : 900});
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    await checkAlignment(page, ['#username', '#kc-page-title', '.pf-c-input-group', '#kc-login', '#kc-info-wrapper'], width);
    await page.screenshot({path:fixture.artifacts+'/native-login-'+width+'.png',fullPage:true});
  }
  const recovery = await browser.newPage();
  try {
    await recovery.goto(fixture.origin + '/realms/bandup/protocol/openid-connect/auth?' + fixture.query);
    await recovery.locator('a[href*="reset-credentials"]').click();
    await recovery.locator('#kc-reset-password-form').waitFor();
    for (const width of [320, 1440]) {
      await recovery.setViewportSize({width, height:width === 320 ? 568 : 900});
      await checkAlignment(recovery, ['#username', '#kc-page-title', '#kc-form-buttons input'], width);
      assert.ok(await recovery.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
      await recovery.screenshot({path:fixture.artifacts+'/native-reset-'+width+'.png',fullPage:true});
    }
  } finally { await recovery.close(); }
  await page.setViewportSize({width:390,height:844});
  await page.locator('#username').fill('missing@example.invalid');
  await page.locator('#password').fill('invalid-test-only');
  await page.locator('#kc-login').click();
  await page.locator('#input-error').waitFor();
  await checkAlignment(page, ['#username', '.pf-c-input-group', '#kc-login'], 390);
  await page.screenshot({path:fixture.artifacts+'/native-error-390.png',fullPage:true});
  const toggle = page.locator('[data-password-toggle]');
  await toggle.click();
  assert.equal(await page.locator('#password').getAttribute('type'), 'text');
  await toggle.click();
  assert.equal(await page.locator('#password').getAttribute('type'), 'password');
  await page.locator('#username').fill('owner@example.invalid');
  await page.locator('#password').fill(fixture.password);
  await page.locator('#kc-login').click();
  await page.waitForURL(url => url.origin === destination.origin && url.pathname === destination.pathname);
  const callback = new URL(page.url());
  assert.equal(callback.searchParams.get('state'),'synthetic-state');
  const code = callback.searchParams.get('code'); assert.ok(code);
  const response = await context.request.post(fixture.origin+'/realms/bandup/protocol/openid-connect/token',{
    headers:{Authorization:'Basic '+Buffer.from('bandup-bff:'+fixture.secret).toString('base64')},
    form:{grant_type:'authorization_code',code,redirect_uri:fixture.redirectUri,code_verifier:fixture.verifier}
  });
  assert.equal(response.status(),200);
  const issued = await response.json();
  const registration = await browser.newContext();
  try {
    const register = await registration.newPage();
    await register.goto(fixture.origin+'/realms/bandup/protocol/openid-connect/registrations?'+fixture.query);
    // Keycloak 26.8 verifies email before asking a newly registered user for a password.
    try { await register.locator('#email').waitFor(); }
    catch(error) {
      console.error('Synthetic registration page:',(await register.locator('body').innerText()).slice(0,1500));
      throw error;
    }
    assert.ok(await register.locator('link[href*="bandup.css"]').count());
    for (const width of [320, 390, 767, 768, 1440]) {
      await register.setViewportSize({width,height:width === 320 ? 568 : width === 390 ? 844 : 900});
      assert.ok(await register.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
      await checkAlignment(register, ['#email', '#kc-page-title', '#firstName', '#lastName', '#kc-form-buttons input'], width);
      await register.screenshot({path:fixture.artifacts+'/native-register-'+width+'.png',fullPage:true});
    }
  } finally { await registration.close(); }
  // Returned to the parent fixture in memory, never logged or written to an artifact.
  process.stdout.write(JSON.stringify({access_token:issued.access_token}));
} catch(error) {
  console.error('Synthetic native page:',(await page.locator('body').innerText()).slice(0,1000));
  throw error;
} finally { await context.close(); await browser.close(); }
