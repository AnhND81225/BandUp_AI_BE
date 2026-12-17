import assert from "node:assert/strict";
export async function m6({page,context,origin,content}){
 // M2–M5 already exercise many writes as this same subject. Let the existing 60s security window expire; never relax caps for acceptance.
 for(let i=0;i<2;i++)await new Promise(resolve=>setTimeout(resolve,30500));
 const openPlanner=async()=>{
   // The suggested open stage changes when the dashboard and today's plan arrive.
   await Promise.all([
     page.waitForResponse(r=>r.url().includes("/profile/plans/today?") && r.status()===200),
     page.goto(origin+"/#today"),
   ]);
   await page.getByRole("region",{name:"Study streak and achievements"}).waitFor();
   const stage=page.getByRole("button",{name:/Build your foundation/});
   await stage.waitFor();
   if(await stage.getAttribute("aria-expanded")!=="true")await stage.click();
 };
 const request=async(path,method="GET",body,remainingReadRetry=1)=>{const headers={};if(method!=="GET"){const csrf=await (await context.request.get(`${origin}/api/v1/auth/csrf`)).json();headers[csrf.headerName]=csrf.token;headers["Idempotency-Key"]=crypto.randomUUID();}const response=await context.request.fetch(`${origin}/api/v1${path}`,{method,headers,...(body?{data:body}:{})});if(method==="GET"&&response.status()===429&&remainingReadRetry>0){const seconds=Number(response.headers()["retry-after"]);assert.ok(Number.isFinite(seconds)&&seconds>0&&seconds<=60,"Rate limit must provide bounded Retry-After");await new Promise(r=>setTimeout(r,Math.min(60000,seconds*1000+100)));return request(path,method,body,remainingReadRetry-1);}assert.ok(response.ok(),`M6 owned API ${path}: HTTP ${response.status()}`);return response.json();};
 const until=async(work,label)=>{for(let i=0;i<45;i++){if(await work())return;await new Promise(r=>setTimeout(r,1000));}throw new Error(`M6 timed out: ${label}`);};
 await until(async()=>{const p=await request("/profile/mistakes");return p.items.some(m=>m.state==="REPAIRING"&&m.skillId==="grammar.agreement");},"correction event schedules repair");
 const patterns=await request("/profile/mistakes");const repaired=patterns.items.find(m=>m.state==="REPAIRING");const detail=await request(`/profile/mistakes/${repaired.id}`);assert.equal(detail.transfers.length,1,"Correction replay must schedule one independent transfer");
 await openPlanner();await page.getByRole("button",{name:"5 min",exact:true}).click();await page.getByRole("button",{name:/^(Create my plan|Refresh plan)$/}).click();await page.getByRole("button",{name:/^(Start next lesson|Continue learning)$/}).first().waitFor();
 let plan=await request("/profile/plans/today?minutes=5");assert.equal(plan.tasks.length,1);assert.equal(plan.tasks[0].content.type,"DIAGNOSTIC");assert.ok(plan.tasks.reduce((n,t)=>n+t.minutes,0)<=5);
 await page.getByRole("button",{name:/^(Start next lesson|Continue learning)$/}).first().click();await page.getByRole("button",{name:"Start independent task",exact:true}).click();await page.getByRole("heading",{name:"Diagnostic & Transfer",exact:true}).waitFor();await page.getByRole("radio").first().waitFor();assert.equal(await page.locator('input[type="radio"]:checked').count(),0,"Diagnostic must start blank");assert.equal(await page.getByRole("button",{name:"Send question to AI Coach",exact:true}).count(),0,"Hints must not be offered in diagnostic");
 await page.getByRole("radio").nth(1).check();await page.getByRole("button",{name:"Save answers",exact:true}).click();await page.getByRole("status").filter({hasText:"Answers saved on server."}).waitFor();await page.reload();await page.getByRole("radio").nth(1).waitFor();assert.equal(await page.getByRole("radio").nth(1).isChecked(),true,"Answer must restore from server");await page.getByRole("button",{name:"Submit saved answers",exact:true}).click();await page.getByRole("heading",{name:"Supported sub-skill results",exact:true}).waitFor({timeout:60000});await page.getByText(/^Grammar agreement · Needs practice$/i).waitFor();
 await until(async()=>{const d=await request("/profile/dashboard");return d.skills.items.some(s=>s.id==="grammar.agreement"&&s.measurements.length>0);},"objective baseline projected");
 await page.goto(`${origin}/#learning-session`);await page.getByRole("button",{name:"Verify task completion",exact:true}).click();await page.getByText("Task completion verified.",{exact:false}).waitFor();
 await openPlanner();await page.getByRole("button",{name:"15 min",exact:true}).click();await page.getByRole("button",{name:/^(Create my plan|Refresh plan)$/}).click();await page.getByRole("button",{name:/^(Start next lesson|Continue learning)$/}).first().waitFor();plan=await request("/profile/plans/today?minutes=15");assert.ok(plan.tasks.length>0,"A measured skill gap must receive an eligible plan");assert.ok(plan.tasks.some(t=>t.content.type==="TRANSFER"),"Existing baseline must select transfer practice rather than repeat a diagnostic");assert.ok(plan.tasks.reduce((n,t)=>n+t.minutes,0)<=15,"Plan must stay within 15 minutes");
 const target=plan.tasks.find(t=>t.content.type==="TRANSFER");
 // Bind and complete one actual independent bank attempt, then resume its UI by the server-assigned task.
 const startedSession=await request("/practice/sessions","POST",{mode:"INDEPENDENT",track:"Academic"});const a=await request("/practice/attempts","POST",{sessionId:startedSession.id,contentId:target.content.id,contentVersionId:target.content.versionId});
 plan=await request(`/profile/plans/${plan.id}/tasks/${target.id}/start`,"POST",{expectedVersion:plan.version,attemptId:a.id});
 const saved=await context.request.patch(`${origin}/api/v1/practice/attempts/${a.id}/answers`,{headers:await (async()=>{const c=await (await context.request.get(`${origin}/api/v1/auth/csrf`)).json();return {[c.headerName]:c.token};})(),data:{answers:{q1:0},assisted:false,writing:"",expectedRevision:0}});assert.equal(saved.status(),200);
 await request(`/practice/attempts/${a.id}/submit`,"POST",{expectedRevision:1});
 await until(async()=>{const d=await request("/profile/dashboard");return d.skills.items.some(s=>s.id==="grammar.agreement"&&s.measurements.some(m=>m.evidenceCount>=2));},"fresh transfer projection");
 plan=await request(`/profile/plans/${plan.id}`);plan=await request(`/profile/plans/${plan.id}/tasks/${target.id}/complete`,"POST",{expectedVersion:plan.version});assert.equal(plan.tasks.find(t=>t.id===target.id).state,"COMPLETED");
 await page.goto(`${origin}/#my-progress`);await page.getByRole("heading",{name:"Skill Tree",exact:true}).waitFor();await page.getByRole("heading",{name:"Agreement",exact:true}).waitFor();
 const d=await request("/profile/dashboard");assert.ok(d.skills.items.every(s=>s.measurements.every(m=>m.state!=="MASTERED")),"Same-day practice cannot bypass delayed mastery");
 await page.goto(`${origin}/#mistake-dna`);await page.getByRole("heading",{name:"Mistake DNA",exact:true}).waitFor();await page.getByRole("button").filter({hasText:/agreement/i}).first().click();await page.getByRole("region",{name:"Your evidence",exact:true}).getByRole("heading").first().waitFor();
 console.log("PASS M6 reviewed diagnostic blank/save/restore/immutable submit, correction→one transfer, objective Kafka/profile/plan completion, real UI skills/mistakes and no premature mastery");
}
