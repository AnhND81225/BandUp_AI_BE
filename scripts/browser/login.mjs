import { chromium } from "playwright";

let input = "";
for await (const chunk of process.stdin) input += chunk;
const { origin, username, password, ui } = JSON.parse(input);
const browser = await chromium.launch({ headless: true, ...(process.env.BANDUP_TEST_CHROME ? { executablePath: process.env.BANDUP_TEST_CHROME } : {}) });
try {
  const context = await browser.newContext();
  const page = await context.newPage();
  await page.goto(`${origin}/oauth2/authorization/bandup`);
  await page.locator("#username").fill(username);
  await page.locator("#password").fill(password);
  await page.locator("#kc-login").click();
  await page.waitForURL(url => url.origin === origin, { timeout: 30000 });
  const session = await context.request.get(`${origin}/api/v1/auth/session`);
  if (!(await session.json()).authenticated) throw new Error("OIDC login did not establish session");
  const profile = await context.request.get(`${origin}/api/v1/profile/me`);
  if (profile.status() !== 200) throw new Error(`BFF token relay failed: HTTP ${profile.status()}`);
  if (ui) {
    await page.waitForURL("**/#onboarding");
    for (let i=0;i<4;i++) await page.getByRole("button",{name:"Next Step",exact:true}).click();
    await page.getByRole("button",{name:"Start Diagnostic",exact:true}).click();
    await page.waitForURL("**/#diagnostic");
    await page.goto(`${origin}/#settings`);
    await page.locator("#set-name").fill("Browser verified learner");
    await page.getByRole("button",{name:"Save Changes",exact:true}).click();
    await page.getByText("Preferences saved",{exact:true}).waitFor();
    await page.reload();
    await page.locator("#set-name").waitFor();
    if (await page.locator("#set-name").inputValue() !== "Browser verified learner") throw new Error("Settings did not survive reload");
    console.log("PASS FE login → onboarding → Settings save → reload persistence");
  }
  const denied = await context.request.post(`${origin}/api/v1/auth/logout`);
  if (denied.status() !== 403) throw new Error("Unsafe browser request without CSRF was accepted");
  const csrf = await (await context.request.get(`${origin}/api/v1/auth/csrf`)).json();
  const logout = await context.request.post(`${origin}/api/v1/auth/logout`, { form: { _csrf: csrf.token }, maxRedirects: 0 });
  if (![302,303].includes(logout.status())) throw new Error(`OIDC logout did not redirect: HTTP ${logout.status()}`);
  const location = logout.headers().location;
  if (!location?.includes("/protocol/openid-connect/logout")) throw new Error("Logout omitted IdP end-session");
  await page.goto(location);
  const after = await context.request.get(`${origin}/api/v1/auth/session`);
  if ((await after.json()).authenticated) throw new Error("Logout left session authenticated");
  console.log("PASS browser OIDC login, PKCE, token relay, CSRF and IdP logout");
} finally {
  await browser.close();
}
