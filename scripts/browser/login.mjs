import { createOnboarding } from "./onboarding.mjs";
import { chromium } from "playwright";
import assert from "node:assert/strict";
import { m7, m7Import } from "./m7.mjs";
import { m6 } from "./m6.mjs";
import { m8 } from "./m8.mjs";
import { m9 } from "./m9.mjs";
import { m10a } from "./m10a.mjs";
import { createInterface } from "node:readline";

const lines = createInterface({ input: process.stdin })[Symbol.asyncIterator]();
const config = JSON.parse((await lines.next()).value);
const { origin, username, password, ui, onboarding, skills, content, identity, adminToken, adminRefreshToken, adminExpiresAt, mailSink, speaking, speakingOnly, voiceUI, exams } = config;
const browser = await chromium.launch({ headless: true, ...(speaking?{args:["--use-fake-device-for-media-stream"]}:{}), ...(process.env.BANDUP_TEST_CHROME ? { executablePath: process.env.BANDUP_TEST_CHROME } : {}) });
let refreshToken = adminRefreshToken;
const admin = async (path, method = "GET", data) => {
  // Refresh before fixture operations; never replay an Admin mutation after a 401.
  const renewal = await fetch(`${identity}/realms/master/protocol/openid-connect/token`, {
    method: "POST", signal: AbortSignal.timeout(10000), body: new URLSearchParams({grant_type:"refresh_token",client_id:"admin-cli",refresh_token:refreshToken})
  });
  assert.ok(renewal.ok, `Test admin renewal failed: HTTP ${renewal.status}`);
  const renewed = await renewal.json();
  refreshToken = renewed.refresh_token;

  const response = await fetch(`${identity}/admin/realms/bandup${path}`, { method, signal: AbortSignal.timeout(10000),
    headers: { Authorization: `Bearer ${renewed.access_token}`, "Content-Type": "application/json" }, ...(data ? { body: JSON.stringify(data) } : {}) });
  assert.ok(response.ok, `Test admin operation failed: HTTP ${response.status}`);
  return [201,204].includes(response.status) ? undefined : response.json();
};
const profile = async context => {
  const response = await context.request.get(`${origin}/api/v1/profile/me`);
  if (response.status() !== 200) {
    const problem = await response.json().catch(() => ({}));
    const code = /^[A-Z_]+$/.test(problem.code) ? problem.code : "UNKNOWN";
    throw new Error(`BFF token relay HTTP ${response.status()}; code ${code}`);
  }
  return response.json();
};
async function login(context, name, secret) {
  const page = await context.newPage();
  await page.goto(`${origin}/oauth2/authorization/bandup`);
  await page.locator("#username").fill(name);
  await page.locator("#password").fill(secret);
  await page.locator("#kc-login").click();
  await page.waitForURL(url => url.origin === origin, { timeout: 30000 });
  const session = await context.request.get(`${origin}/api/v1/auth/session`);
  if (!(await session.json()).authenticated) throw new Error(`Login returned path ${new URL(page.url()).pathname}; session HTTP ${session.status()}`);
  return page;
}
async function actionLink(email, after) {
  for (let i = 0; i < 40; i++) {
    const messages = await (await fetch(`${mailSink}/messages`)).json();
    for (const entry of messages.slice(after).reverse()) {
      const message = Buffer.from(entry, "base64").toString().replace(/=\r?\n/g, "").replace(/=3D/gi, "=");
      if (!message.includes(email)) continue;
      const link = message.match(/https?:\/\/[^<>\s"']+\/login-actions\/action-token\?[^<>\s"']+/)?.[0];
      if (link) return link.replaceAll("&amp;", "&");
    }
    await new Promise(resolve => setTimeout(resolve, 250));
  }
  throw new Error("Test email action did not arrive");
}
const messageCount = async () => (await (await fetch(`${mailSink}/messages`)).json()).length;
async function logout(context, page, throughUi = false) {
  assert.equal((await context.request.post(`${origin}/api/v1/auth/logout`)).status(), 403, "Missing-CSRF logout must be denied");
  if (throughUi) {
    await page.goto(`${origin}/#settings`);
    await page.getByRole("button", { name: "Sign out", exact: true }).click();
    await page.waitForURL(url => url.origin === origin && url.pathname === "/" && url.hash === "");
    assert.equal((await (await context.request.get(`${origin}/api/v1/auth/session`)).json()).authenticated, false, "Logout left BFF session authenticated");
    return;
  }
  const csrf = await (await context.request.get(`${origin}/api/v1/auth/csrf`)).json();
  const response = await context.request.post(`${origin}/api/v1/auth/logout`, { form: { _csrf: csrf.token }, maxRedirects: 0 });
  assert.ok([302, 303].includes(response.status()));
  assert.ok(response.headers().location?.includes("/protocol/openid-connect/logout"));
  await page.goto(response.headers().location);
  assert.equal((await (await context.request.get(`${origin}/api/v1/auth/session`)).json()).authenticated, false, "Logout left BFF session authenticated");
}
let phase = "initial login";
const {capture, firstLesson, returningLearner} = createOnboarding({origin, profile, content, enabled:onboarding, step: name => phase = name});
async function registerLearner() {
  phase = "hosted registration";
  const registration = await browser.newContext();
  const registerPage = await registration.newPage();
  const email = `registered-${Date.now()}@example.invalid`;
  const newPassword = password + "registered";
  const count = await messageCount();
  if (onboarding) {
    await registerPage.goto(origin);
    const entry = registerPage.getByRole("button", {name:/^(Log in|Đăng nhập)$/}).first();
    await entry.waitFor();
    await capture(registerPage, "01-landing");
    await entry.click();
    const create = registerPage.getByRole("button", {name:/New here|Chưa có tài khoản/});
    await create.waitFor();
    await capture(registerPage, "02-account");
    await create.click();
  } else {
    await registerPage.goto(`${origin}/oauth2/authorization/bandup`);
    await registerPage.getByRole("link", { name: "Register", exact: true }).click();
  }
  phase = "registration email";
  await registerPage.locator("#email").waitFor();
  await capture(registerPage, "03-register");
  await registerPage.locator("#email").fill(email);
  for (const [field, value] of [["firstName", "Registered"], ["lastName", "Learner"]]) {
    const input = registerPage.locator(`[name="${field}"]`);
    if (await input.count()) await input.fill(value);
  }
  await registerPage.locator('input[type="submit"], button[type="submit"]').click();
  await registerPage.getByText(/verify your email|email verification/i).first().waitFor();
  assert.equal((await (await registration.request.get(`${origin}/api/v1/auth/session`)).json()).authenticated, false);
  await capture(registerPage, "04-verify");
  phase = "email verification";
  await registerPage.goto(await actionLink(email, count));
  // Keycloak 26.8 verifies the email before collecting a new account's password.
  phase = "registration password after verified email";
  await registerPage.locator("#password-new").waitFor();
  await capture(registerPage, "05-password");
  await registerPage.locator("#password-new").fill(newPassword);
  await registerPage.locator("#password-confirm").fill(newPassword);
  await registerPage.locator('#kc-passwd-update-form [name="login"]').click();
  await registerPage.waitForURL(url => url.origin === origin, { timeout: 30000 });
  const registered = await profile(registration);
  const users = await admin(`/users?email=${encodeURIComponent(email)}&exact=true`);
  assert.equal(users.length, 1);
  assert.equal(users[0].emailVerified, true);
  const roles = await admin(`/users/${users[0].id}/role-mappings/realm/composite`);
  assert.deepEqual(roles.filter(r => ["LEARNER", "ADMIN", "CONTENT_AUTHOR", "CONTENT_REVIEWER"].includes(r.name)).map(r => r.name), ["LEARNER"]);
  assert.equal(registered.name, ""); assert.equal(registered.onboardingStatus, "INCOMPLETE");
  if (onboarding) await firstLesson(registerPage, registration, registered);
  await logout(registration, registerPage, onboarding);
  phase = "password reset";
  const resetCount = await messageCount();
  await registerPage.goto(`${origin}/oauth2/authorization/bandup`);
  await registerPage.locator("#username").waitFor();
  await capture(registerPage,"12-login");
  await registerPage.getByRole("link", { name: /forgot password/i }).click();
  await registerPage.locator("#username").waitFor();
  await capture(registerPage,"13-recovery");
  await registerPage.locator("#username").fill(email);
  await registerPage.locator('input[type="submit"], button[type="submit"]').click();
  await registerPage.goto(await actionLink(email, resetCount));
  await registerPage.locator("#password-new").fill(newPassword + "reset");
  await registerPage.locator("#password-confirm").fill(newPassword + "reset");
  await registerPage.locator('#kc-passwd-update-form [name="login"]').click();
  await registerPage.waitForURL(url => url.origin === origin, { timeout: 30000 });
  const resetDevice = await browser.newContext();
  const resetPage = await login(resetDevice, email, newPassword + "reset");
  assert.equal((await profile(resetDevice)).ownerId, registered.ownerId);
  return {email,newPassword,resetDevice,resetPage,users,registered};
}
async function run() {
try {
  if (voiceUI || exams || config.coach) {
    phase = config.coach ? "Coach login" : exams ? "Exam login" : "Speaking login";
    const context = await browser.newContext();
    const page = await login(context, username, password);
    await page.getByRole("button", { name: "English", exact: true }).click();
    await page.getByRole("button", { name: "Skip setup", exact: true }).click();
    await page.waitForURL("**/#today");
    if (config.coach) {
      const { checkCoach } = await import("./coach.mjs");
      await checkCoach({ extended: config.extendedCoach, quality: config.qualityCoach, live: config.liveCoach, browser, context, page, origin, content, admin, login, password, lines, step: name => phase = name });
      return;
    }
    if (exams) {
      const { checkExams } = await import("./exam.mjs");
      await checkExams({ browser, context, page, origin, content, admin, login, password, lines, step: name => phase = name });
      return;
    }
    await m10a({ browser, page, context, origin, ui, fresh:true, admin, login, password,
      step: name => phase = name });
    return;
  }
  if (config.adaptive) {
    const { checkAdaptive } = await import("./adaptive.mjs");
    await checkAdaptive({ origin, browser, login, username, password, admin, profile, content, step: name => phase = name });
    return;
  }
  if (skills) {
    const { checkSkills } = await import("./skills.mjs");
    await checkSkills({ origin, browser, login, username, password, admin, content, step: name => phase = name });
    return;
  }
  if (onboarding) {
    const {resetDevice,resetPage,users,registered} = await registerLearner();
    await returningLearner(resetPage, resetDevice, registered, admin, users[0].id);
    return;
  }
  const context = await browser.newContext();
  const loadedScripts=new Set();
  context.on("response",response=>{
    if(new URL(response.url()).pathname==="/api/v1/content/items") console.log((response.ok()?"PASS ":"FAIL ")+"catalog HTTP "+response.status());
  });
  context.on("request",request=>{if(request.resourceType()==="script")loadedScripts.add(new URL(request.url()).pathname);});
  let firstAttemptId;
  const page = await login(context, username, password);
  const cookie = (await context.cookies()).find(cookie => cookie.name === "SESSION");
  assert.ok(cookie?.httpOnly); assert.equal(cookie.sameSite, "Lax");
  phase = "initial profile";
  const initial = await profile(context);
  assert.equal(initial.onboardingStatus, "INCOMPLETE");
  assert.equal(initial.officialScore, null);
  // Check the fresh account before setup creates a plan and changes nextAction.
  phase="M12 learner coverage";
  const dashboardResponse=await context.request.get(origin+"/api/v1/profile/dashboard");
  assert.equal(dashboardResponse.status(),200);
  const dashboard=await dashboardResponse.json();
  assert.deepEqual(dashboard.coverage,[]);
  assert.deepEqual(dashboard.nextAction,{kind:"DIAGNOSTIC",reasonCode:"BASELINE_REQUIRED"});
  assert.deepEqual(dashboard.relatedPatterns,[]);
  assert.equal((await context.request.get(origin+"/api/v1/profile/dashboard?minutes=7")).status(),422);
  assert.equal(dashboard.scheduledWords,0);
  console.log("PASS M12 fresh learner has no recorded assessments or scheduled vocabulary");
  if (ui) {
    phase = "UI onboarding skip";
    await page.waitForURL("**/#onboarding");
    await page.getByRole("button",{name:"English",exact:true}).click();
    await page.getByRole("button", { name: "Skip setup", exact: true }).click();
    await page.waitForURL("**/#today");
    await page.reload();
    await page.getByRole("button", { name: "Continue setup", exact: true }).waitFor();
    assert.equal((await profile(context)).onboardingStatus, "INCOMPLETE");
    await page.getByRole("button", { name: "Continue setup", exact: true }).click();
    phase = "UI complete onboarding";
    for (let i = 0; i < 2; i++) await page.getByRole("button", { name: "Next Step", exact: true }).click();
    await page.getByRole("button", { name: "Prepare my lesson", exact: true }).click();
    await page.waitForURL("**/#today");
    const configured = await profile(context);
    assert.equal(configured.preferredLanguage,"en");
    assert.equal(configured.onboardingStatus, "COMPLETED");
    const setupPlan = await context.request.get(origin + "/api/v1/profile/plans/today?minutes=" + configured.dailyMinutes);
    assert.equal(setupPlan.status(), 200);
    assert.ok((await setupPlan.json()).id);
    phase = "UI Settings save";
    await page.goto(`${origin}/#settings`);
    await page.locator("#set-name").fill("Browser verified learner");
    await page.getByRole("button", { name: "Save Changes", exact: true }).click();
    await page.getByText("Preferences saved", { exact: true }).waitFor();
    await page.reload();
    await page.locator("#set-name").waitFor();
    assert.equal(await page.locator("#set-name").inputValue(), "Browser verified learner");
    phase="Learning Hub published catalog";
    await page.goto(`${origin}/#learning-hub`);
    await page.getByRole("button", {name:"Start Synthetic published transport practice",exact:true}).click();
    assert.ok(![...loadedScripts].some(path=>path.includes("AdminAccessView-")),"Admin route chunk must not load in learner onboarding");
    await page.locator("#essay-editor").fill("private first-account draft");
    // Wait for the debounce/server receipt, not a manual save or localStorage label.
    await page.getByRole("status").filter({hasText:/^Saved on server$/}).waitFor();
    const attempts=await (await context.request.get(`${origin}/api/v1/practice/attempts?contentVersionId=${content.versionId}`)).json();
    firstAttemptId=attempts[0].id;
    const serverAttempt=await (await context.request.get(`${origin}/api/v1/practice/attempts/${firstAttemptId}`)).json();
    assert.equal(serverAttempt.text,"private first-account draft");
    assert.ok([...loadedScripts].some(path=>path.includes("CatalogWritingView-")),"Studio must load its own dynamic chunk");
    console.log("PASS route chunks load on demand and draft is saved authoritatively on server");
    console.log("PASS FE skip persists incomplete → complete onboarding → Settings save → reload");
  }
  if(speakingOnly){phase="M10a recorded Speaking";await m10a({browser,page,context,origin,ui,fresh:true,admin,login,password});return;}
  phase = "published Content catalog";
  const catalogResponse=await context.request.get(`${origin}/api/v1/content/items`);
  assert.equal(catalogResponse.status(),200);
  const catalogBody=await catalogResponse.json();
  assert.ok(catalogBody.items.some(item=>item.versionId===content.versionId));
  assert.ok(!JSON.stringify(catalogBody).includes("answer_key"));
  assert.equal((await context.request.post(`${origin}/api/v1/admin/content/items`,{data:{}})).status(),403);
  console.log("PASS published Content catalog through BFF, exact version and learner write denial");
  phase = "second device login";
  const device = await browser.newContext();
  const devicePage = await login(device, username, password);
  assert.equal((await profile(device)).ownerId, initial.ownerId);
  assert.equal((await profile(device)).name, (await profile(context)).name);
  if(ui){
    phase="M20 language across sessions";
    const preferences=await context.newPage();
    await preferences.goto(origin+"/#settings");
    const picker=preferences.locator(".ui-workspace-topbar select");
    await picker.selectOption("vi");
    await preferences.locator('html[lang="vi"]').waitFor();
    await preferences.close();
    await devicePage.goto(origin+"/#settings");
    await devicePage.reload();
    await devicePage.getByRole("heading",{name:"Hồ sơ và cài đặt",exact:true}).waitFor();
    await devicePage.locator(".settings-page select[aria-label='Ngôn ngữ']").selectOption("en");
    await devicePage.locator('html[lang="en"]').waitFor();
    await page.reload();
    await page.locator("#essay-editor").waitFor();
    assert.equal(await page.locator("#essay-editor").inputValue(),"private first-account draft");
    assert.equal((await profile(context)).preferredLanguage,"en");
    console.log("PASS M20 two devices restore language and keep the same draft");
    phase="Practice two-device conflict";
    await devicePage.goto(`${origin}/#learning-hub`);
    await devicePage.getByRole("button",{name:"Start Synthetic published transport practice",exact:true}).click();
    await devicePage.locator("#essay-editor").waitFor();
    assert.equal(await devicePage.locator("#essay-editor").inputValue(),"private first-account draft");
    await devicePage.locator("#essay-editor").fill("Second device saved draft");
    await devicePage.getByRole("button",{name:"Save draft",exact:true}).click();
    await devicePage.getByRole("status").filter({hasText:/^Saved on server$/}).waitFor();
    await page.locator("#essay-editor").fill("private first-account draft retained after conflict");
    await page.getByRole("button",{name:"Save draft",exact:true}).click();
    await page.getByRole("heading",{name:"Server draft for comparison",exact:true}).waitFor();
    assert.equal(await page.locator("#essay-editor").inputValue(),"private first-account draft retained after conflict");
    await page.getByRole("button",{name:"Keep my text and save against latest revision",exact:true}).click();
    await page.getByRole("button",{name:"Save draft",exact:true}).click();
    await page.getByRole("status").filter({hasText:/^Saved on server$/}).waitFor();
    await devicePage.reload();await devicePage.locator("#essay-editor").waitFor();
    assert.equal(await devicePage.locator("#essay-editor").inputValue(),"private first-account draft retained after conflict");
    await devicePage.getByRole("button",{name:"Submit response",exact:true}).click();
    await devicePage.getByRole("status").filter({hasText:"Submitted · waiting for assessment"}).waitFor();
    assert.equal(await devicePage.locator("#essay-editor").getAttribute("readonly"),"");
    await page.locator("#essay-editor").fill("Unsynced writing after another device submitted");
    await page.getByRole("button",{name:"Save draft",exact:true}).click();
    await page.getByText("Unsynced device buffer (not submitted)",{exact:true}).click();
    await page.getByText("Unsynced writing after another device submitted",{exact:true}).waitFor();
    assert.equal(await page.locator("#essay-editor").inputValue(),"private first-account draft retained after conflict");
    console.log("PASS Practice multi-device restore, explicit conflict resolution, retained unsynced buffer and read-only pending submission");
    phase="M5 grounded assessment and correction";
    await devicePage.getByRole("button",{name:"Start linked reattempt",exact:true}).click();
    await devicePage.locator("#essay-editor:not([readonly])").waitFor();
    await devicePage.locator("#essay-editor").fill("Many student goes to university. This is a synthetic saved assessment fixture.");
    await devicePage.getByRole("button",{name:"Save draft",exact:true}).click();
    await devicePage.getByRole("status").filter({hasText:/^Saved on server$/}).waitFor();
    await devicePage.getByRole("button",{name:"Submit response",exact:true}).click();
    await devicePage.getByRole("status").filter({hasText:"Submitted · waiting for assessment"}).waitFor();
    await devicePage.getByRole("button",{name:"Open saved assessment",exact:true}).click();
    await devicePage.getByRole("heading",{name:"Writing feedback",exact:true}).waitFor({timeout:60000});
    await devicePage.getByText("Band estimate unavailable",{exact:true}).waitFor();
    await devicePage.locator("button.essay-highlight").filter({hasText:"student goes"}).waitFor();
    await devicePage.getByRole("textbox",{name:"Your correction",exact:true}).fill("Many students go to university.");
    await devicePage.getByRole("button",{name:"Check my correction",exact:true}).click();
    for(let i=0;i<30;i++){
      await devicePage.getByRole("button",{name:"Check correction status",exact:true}).click();
      if(await devicePage.getByText("Correction accepted for this finding.",{exact:false}).count())break;
      await new Promise(resolve=>setTimeout(resolve,1000));
    }
    await devicePage.getByText("Correction accepted for this finding.",{exact:false}).waitFor();
    await devicePage.reload();
    await devicePage.getByRole("textbox",{name:"Your correction",exact:true}).waitFor();
    assert.equal(await devicePage.getByRole("textbox",{name:"Your correction",exact:true}).inputValue(),"Many students go to university.");
    await devicePage.getByText("Correction accepted for this finding.",{exact:false}).waitFor();
    console.log("PASS M5 persisted grounded feedback, UTF-16 evidence, null uncalibrated scores and restored targeted correction");
    for(const speaking of [false,true]){
      phase=speaking?"M5 text speaking bridge":"M5 saved coach";
      await devicePage.goto(`${origin}/#${speaking?"speaking-studio":"ai-studio"}`);
      if (!speaking) await devicePage.getByRole("button",{name:"Show AI Coach",exact:true}).click();
      const box=devicePage.locator(speaking?"#speaking-turn":"#coach-question");await box.fill(speaking?"I would improve buses because they serve many students.":"How can I check subject verb agreement?");
      const section=speaking?box.locator(".."):devicePage;await section.getByRole("button",{name:speaking?"Send":"Send question to AI Coach",exact:true}).click();
      for(let i=0;i<30;i++){
        await section.getByRole("button",{name:speaking?"Refresh saved reply":"Refresh saved conversation",exact:true}).click();
        if(await section.getByText("Synthetic tutor reply:",{exact:false}).count())break;
        await new Promise(resolve=>setTimeout(resolve,1000));
      }
      await section.getByText("Synthetic tutor reply:",{exact:false}).waitFor();
      await devicePage.reload();
      if (!speaking) await devicePage.getByRole("button",{name:"Show AI Coach",exact:true}).click();
      await devicePage.getByText("Synthetic tutor reply:",{exact:false}).first().waitFor();
      if(speaking)assert.equal(await devicePage.getByRole("heading",{name:"Speaking practice · text only",exact:true}).count(),1);
    }
    console.log("PASS M5 owned coach and text-only speaking restore saved turns without fabricated audio scores");
    phase="M6 adaptive learning";
    await m6({page:devicePage,context:device,origin,content});
    await m7({page:devicePage,context:device,origin,content});
    phase="M8 integration resilience";
    await m8({page:devicePage,context:device,origin,content});

  }

  if(speaking){phase="M10a recorded Speaking";await m10a({browser,page:devicePage,context:device,origin,ui,admin,login,password});}

  // Token lifespan is shortened only in the disposable realm; this crosses actual expiry.
  await new Promise(resolve => setTimeout(resolve, 17000));
  for (const active of [context,device]) {
    const requests=await Promise.all(["me","dashboard","mistakes"].map(path=>active.request.get(origin+"/api/v1/profile/"+path)));
    for(const result of requests) assert.equal(result.status(),200,"Concurrent profile reads must survive expiry on both devices");
    assert.equal((await requests[0].json()).ownerId,initial.ownerId);
  }
  console.log("PASS two-device profile persistence and refresh after access-token expiry");
  console.log("READY gateway restart");
  await lines.next();
  phase = "session after gateway restart";
  await profile(context);
  console.log("PASS Redis-backed BFF session and authorized client survive gateway restart");
  phase = "FE logout and independent second device";
  await logout(context, page, ui);
  await profile(device);
  phase = "hosted password change";
  await devicePage.goto(`${origin}/oauth2/authorization/bandup?action=password`);
  // Extended M7 UI checks can exceed Keycloak's action-authentication age.
  // Complete the actual challenge with this disposable account; do not relax realm policy.
  await devicePage.locator("#password-new, #password").first().waitFor();
  if(await devicePage.locator("#password").isVisible()) {
    await devicePage.locator("#password").fill(password);
    await devicePage.locator("#kc-login").click();
  }
  await devicePage.locator("#password-new").fill(password + "changed");
  await devicePage.locator("#password-confirm").fill(password + "changed");
  await devicePage.locator('#kc-passwd-update-form [name="login"]').click();
  await devicePage.waitForURL(url => url.origin === origin);
  const fresh = await browser.newContext();
  await login(fresh, username, password + "changed");
  console.log("PASS hosted password change, independent device sessions and CSRF/IdP logout");

  const {email,newPassword,resetDevice,resetPage,users} = await registerLearner();
  if (ui) {
    // Exercise the rendered editor, independently of the storage key implementation.
    await login(context, email, newPassword + "reset");
    await page.goto(`${origin}/#onboarding`);
    await page.reload();
    await page.getByRole("button",{name:"English",exact:true}).click();
    await page.getByRole("button", {name:"Skip setup",exact:true}).click();
    await page.waitForURL("**/#today");
    phase="Learning Hub published catalog";
    await page.goto(`${origin}/#learning-hub`);
    await page.getByRole("button", {name:"Start Synthetic published transport practice",exact:true}).click();
    await page.locator("#essay-editor").waitFor();
    assert.notEqual(await page.locator("#essay-editor").inputValue(), "private first-account draft");
    const retained=await (await fresh.request.get(`${origin}/api/v1/practice/attempts/${firstAttemptId}`)).json();
    assert.equal(retained.text,"private first-account draft retained after conflict");
    console.log("PASS same-browser account switch retains owner draft without cross-account display");
  }
  console.log("PASS hosted registration → email verification → LEARNER-only provisioning → password reset");
  phase = "M2 Admin grants";
  // Regression: fixture administration must work after the original token expires.
  await new Promise(resolve => setTimeout(resolve, Math.max(0, adminExpiresAt - Date.now() + 1000)));
  assert.equal((await resetDevice.request.get(`${origin}/api/v1/admin/me/permissions`)).status(), 403, "Authenticated learner must not receive Admin grants");
  if (ui) {
    await page.goto(`${origin}/#admin`);
    await page.getByText("Admin access is not permitted for this account.", {exact:true}).waitFor();
    assert.equal(await page.locator("#simulate-role").count(), 0);
    await page.goto(`${origin}/#today`);
    assert.equal(await page.getByRole("button", {name:"Admin Console",exact:true}).count(), 0);
  }
  const operatorEmail = `operator-${Date.now()}@example.invalid`;
  await admin("/users", "POST", {username:operatorEmail,email:operatorEmail,enabled:true,emailVerified:true,
    firstName:"Test",lastName:"Operator",credentials:[{type:"password",temporary:false,value:password}]});
  const operatorUser = (await admin(`/users?username=${encodeURIComponent(operatorEmail)}`))[0];
  const defaults = await admin(`/users/${operatorUser.id}/role-mappings/realm`);
  if (defaults.length) await admin(`/users/${operatorUser.id}/role-mappings/realm`, "DELETE", defaults);
  const adminClient = (await admin("/clients?clientId=bandup-admin"))[0];
  const viewer = await admin(`/clients/${adminClient.id}/roles/AI_VIEWER`);
  await admin(`/users/${operatorUser.id}/role-mappings/clients/${adminClient.id}`, "POST", [viewer]);
  const operator = await browser.newContext();
  let operatorPage;
  if (ui) {
    operatorPage = await operator.newPage();
    await operatorPage.goto(`${origin}/#admin`);
    await operatorPage.getByRole("button", {name:"Sign in",exact:true}).click();
    await operatorPage.locator("#username").fill(operatorEmail);
    await operatorPage.locator("#password").fill(password);
    await operatorPage.locator("#kc-login").click();
    await operatorPage.waitForURL(`${origin}/#admin`);
  } else operatorPage = await login(operator, operatorEmail, password);
  let permissionResponse = await operator.request.get(`${origin}/api/v1/admin/me/permissions`);
  assert.equal(permissionResponse.status(), 200);
  const grants = await permissionResponse.json();
  assert.deepEqual(grants.roles, ["AI_VIEWER"]);
  assert.ok(grants.permissions.includes("admin:access"));
  assert.ok(!grants.permissions.includes("ai:jobs:operate"));
  assert.equal((await operator.request.get(`${origin}/api/v1/profile/me`)).status(), 403);
  if (ui) {
    await operatorPage.goto(`${origin}/#admin`);
    await operatorPage.getByRole("heading", {name:"Verified access",exact:true}).waitFor();
    assert.equal(await operatorPage.locator("#simulate-role").count(), 0);
    assert.equal(await operatorPage.getByText("Demo workspace.", {exact:true}).count(), 0);
    await operatorPage.setViewportSize({width:390,height:844});
    assert.equal(await operatorPage.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth), true);
  }
  await admin(`/users/${operatorUser.id}/role-mappings/clients/${adminClient.id}`, "DELETE", [viewer]);
  // Role changes propagate on token renewal; IdP activity is checked on every request.
  await new Promise(resolve => setTimeout(resolve, 17000));
  permissionResponse = await operator.request.get(`${origin}/api/v1/admin/me/permissions`);
  assert.equal(permissionResponse.status(), 403);
  if (ui) {
    await operatorPage.getByRole("button", {name:"Refresh access",exact:true}).click();
    await operatorPage.getByText("Admin access is not permitted for this account.", {exact:true}).waitFor();
    assert.equal(await operatorPage.getByRole("list", {name:"Verified server permissions"}).count(), 0);
  }
  if (ui) {
    phase = "Content Admin author workflow";
    const contentClient=(await admin("/clients?clientId=bandup-content"))[0];
    const contentAuthor=await admin(`/roles/CONTENT_AUTHOR`);
    await admin(`/users/${operatorUser.id}/role-mappings/realm`, "POST", [contentAuthor]);
    const contentGrant=await admin(`/clients/${contentClient.id}/roles/KNOWLEDGE_AUTHOR`);
    await admin(`/users/${operatorUser.id}/role-mappings/clients/${contentClient.id}`, "POST", [contentGrant]);
    await new Promise(resolve=>setTimeout(resolve,17000));
    await operatorPage.getByRole("button", {name:"Refresh access",exact:true}).click();
    await operatorPage.getByRole("heading", {name:"Verified access",exact:true}).waitFor();
    await operatorPage.getByRole("button", {name:"Content",exact:true}).click();
    await operatorPage.getByRole("heading", {name:"Knowledge base",exact:true}).waitFor();
    await operatorPage.getByText("Advanced content workflows",{exact:true}).click();
    const form=operatorPage.locator("form").filter({has:operatorPage.getByRole("heading",{name:"New Writing Task 2 revision"})});
    await m7Import({page:operatorPage,content});
    const sourceResponse=await operator.request.get(`${origin}/api/v1/admin/content/knowledge/sources`);
    assert.equal(sourceResponse.status(),200,"Content source list must be authorized");
    assert.ok((await sourceResponse.json()).some(source=>source.id===content.sourceId),"Published fixture source must be listed");
    await form.getByLabel("Source",{exact:true}).selectOption(content.sourceId);
    await form.getByLabel("Title",{exact:true}).fill("UI-authored synthetic draft");
    await form.getByLabel("Prompt",{exact:true}).fill("A town can open a park or extend a library. Discuss the options and explain your view.");
    await form.getByLabel("Assigned reviewer identity",{exact:true}).last().fill(content.reviewerId);
    await operatorPage.getByRole("button", {name:"Create draft revision",exact:true}).click();
    const card=operatorPage.getByRole("article").filter({hasText:"UI-authored synthetic draft"});
    await card.getByRole("heading").waitFor();
    const readiness=operatorPage.locator("details").filter({hasText:"Content readiness"}).first();
    await readiness.getByText(/Content readiness/).click();
    await readiness.getByText("Writing task 2",{exact:true}).click();
    await readiness.getByText(/UI-authored synthetic draft.*Finish draft/).waitFor();
    assert.equal(await card.getByRole("button",{name:"Submit for review",exact:true}).isDisabled(),true);
    await operatorPage.getByLabel("Decision evidence or operation reason",{exact:true}).fill("Synthetic UI test submission; requires independent review.");
    await card.getByRole("button",{name:"Submit for review",exact:true}).click();
    await card.getByText(/^In review$/i).waitFor();
    assert.equal(await operatorPage.evaluate(()=>document.documentElement.scrollWidth<=window.innerWidth),true);
    console.log("PASS Content Admin native grants, source selection, draft creation, required reason and review submission on mobile");
  }
  await admin(`/users/${operatorUser.id}`, "PUT", {enabled:false});
  assert.equal((await operator.request.get(`${origin}/api/v1/admin/me/permissions`)).status(), 401);
  console.log("PASS Admin fixture renewal after original control token expiry");
  console.log("PASS Admin client grant, no implicit learner access, role revocation, denied navigation and production preview isolation");
  phase = "M9 privacy and incident UI";
  await m9({browser,origin,admin,login,password,ui,deleteTarget:{context:fresh,page:fresh.pages()[0],username,secret:password+"changed"},signalReady:async()=>{console.log("READY M9 incident");assert.equal((await lines.next()).value,"continue");}});
  phase = "disabled account";
  if (ui) { await resetPage.goto(`${origin}/#settings`); await resetPage.locator("#set-name").waitFor(); }
  await admin(`/users/${users[0].id}`, "PUT", { enabled: false });
  assert.equal((await resetDevice.request.get(`${origin}/api/v1/profile/me`)).status(), 401);
  if (ui) {
    // An in-flight settings read can clear the UI before the next click.
    // Dispatch a real form submit only if the protected view is still mounted.
    await resetPage.evaluate(()=>document.querySelector("#set-name")?.form?.requestSubmit());
    await resetPage.getByRole("button", { name: "Sign in", exact: true }).waitFor();
    assert.equal(await resetPage.locator("#set-name").count(), 0);
  }
  console.log("PASS disabled account denied immediately at BFF and protected UI cleared");
  if(ui){
    phase="Lazy route failure recovery";
    const recovery=await browser.newContext();
    await recovery.route("**/assets/ExamCenterView-*.js",route=>route.abort());
    const recoveryPage=await login(recovery,username,password+"changed");
    await recoveryPage.goto(`${origin}/#exam-center`);
    await recoveryPage.getByRole("heading",{name:"Page unavailable",exact:true}).waitFor();
    await recovery.unroute("**/assets/ExamCenterView-*.js");
    await recoveryPage.getByRole("button",{name:"Reload page",exact:true}).click();
    await recoveryPage.getByRole("heading",{name:/Exam Center/}).waitFor();
    console.log("PASS lazy route chunk failure offers reload recovery behind authentication");
    await recovery.close();
  }
  const deletionOwner=(await admin('/users?username='+encodeURIComponent(username)))[0];
  await admin('/users/'+deletionOwner.id,'PUT',{enabled:false});
  await admin('/users/'+deletionOwner.id+'/logout','POST');
  console.log('PASS approved synthetic deletion identity disabled and sessions revoked after regression checks');
} catch (error) {
  const failedPage = browser.contexts().at(-1)?.pages().at(-1);
  const fields = await failedPage?.locator("input,select").evaluateAll(inputs => inputs.map(input => `${input.id}:${input.getAttribute("type") ?? input.tagName}`).join(",")).catch(() => "unavailable");
  console.log(`FAIL route chunk boundary visible: ${!!(await failedPage?.getByRole("heading", {name:"Page unavailable",exact:true}).count().catch(()=>0))}`);
  console.log(`FAIL form field IDs: ${fields}`);
  const location=String(error.stack).match(/(?:m6|m7|m8|m9|m10a|voice-ui|coach|exam|adaptive|skills|first-writing|onboarding|login)\.mjs:\d+:\d+/)?.[0];if(location)console.log(`FAIL adaptive check location: ${location}`);
  console.log(`FAIL browser phase: ${phase}; ${error.name}; ${String(error.message).split("\n")[0].replace(/https?:\/\/\S+/g, "[url]").replaceAll(password,"[test-secret]").replaceAll(adminToken,"[test-secret]")}`);
  process.exitCode = 1;
} finally {
  await browser.close();
  process.stdin.destroy();
}

}
await run();
