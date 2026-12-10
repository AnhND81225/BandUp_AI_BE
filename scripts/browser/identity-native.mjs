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
  for (const width of [390, 1440]) {
    await page.setViewportSize({width,height:1000});
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    await page.screenshot({path:fixture.artifacts+'/native-login-'+width+'.png',fullPage:true});
  }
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
    for (const width of [390, 1440]) {
      await register.setViewportSize({width,height:1100});
      assert.ok(await register.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
      await register.screenshot({path:fixture.artifacts+'/native-register-'+width+'.png',fullPage:true});
    }
  } finally { await registration.close(); }
  // Returned to the parent fixture in memory, never logged or written to an artifact.
  process.stdout.write(JSON.stringify({access_token:issued.access_token}));
} catch(error) {
  console.error('Synthetic native page:',(await page.locator('body').innerText()).slice(0,1000));
  throw error;
} finally { await context.close(); await browser.close(); }
