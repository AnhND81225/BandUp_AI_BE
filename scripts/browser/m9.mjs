import assert from "node:assert/strict";
import {validateHttp} from "./validate-http.mjs";
export async function m9({browser,origin,admin,login,password,ui,signalReady,deleteTarget}) {
  const username="m9-privacy@example.invalid", secret=password+"m9";
  await admin('/users','POST',{username,email:username,firstName:'Operations',lastName:'Privacy',enabled:true,emailVerified:true,credentials:[{type:'password',temporary:false,value:secret}]});
  const user=(await admin('/users?username='+encodeURIComponent(username)))[0];
  const context=await browser.newContext(), page=await login(context,username,secret);
  if(ui){await page.getByRole('button',{name:'Skip setup',exact:true}).click();await page.waitForURL('**/#today');}
  const csrf=async()=> (await (await context.request.get(origin+'/api/v1/auth/csrf')).json());
  async function post(path,body){ const token=await csrf(); return context.request.post(origin+'/api/v1'+path,{data:body,headers:{[token.headerName]:token.token,'Idempotency-Key':crypto.randomUUID()}}); }
  const exportResponse=await post('/profile/privacy/requests',{kind:'EXPORT',confirmation:'EXPORT MY DATA'});
  assert.equal(exportResponse.status(),200,'Fresh Keycloak auth_time must authorize explicit export');
  const saved=await exportResponse.json();
  if(ui){
    await page.goto(origin+'/#settings');
    await page.getByRole('heading',{name:'Your account data',exact:true}).waitFor();
    await page.getByRole('button',{name:'Download complete export',exact:true}).click();
    await page.getByRole('status').filter({hasText:'Complete export verified and handed to your browser.'}).waitFor({timeout:120000});
    await page.setViewportSize({width:390,height:844});
    assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth<=window.innerWidth),true);
  } else {
    const response=await context.request.get(origin+'/api/v1/profile/privacy/requests/'+saved.id+'/export',{timeout:125000});
    assert.equal(response.status(),200);const receipt=JSON.parse((await response.text()).trimEnd().split('\n').at(-1));
    assert.equal(receipt.exportComplete,true);assert.equal(receipt.requestId,saved.id);
  }
  let deletion;
  if(deleteTarget){
    const target=deleteTarget.page, targetContext=deleteTarget.context;
    await target.goto(origin+'/oauth2/authorization/bandup?action=privacy');
    await target.locator('#password').fill(deleteTarget.secret);
    if(await target.locator('#username').count())await target.locator('#username').fill(deleteTarget.username);
    await target.locator('#kc-login').click();await target.waitForURL(url=>url.origin===origin,{timeout:30000});
    const token=await (await targetContext.request.get(origin+'/api/v1/auth/csrf')).json();
    deletion=await targetContext.request.post(origin+'/api/v1/profile/privacy/requests',{data:{kind:'DELETE',confirmation:'DELETE MY ACCOUNT'},headers:{[token.headerName]:token.token,'Idempotency-Key':crypto.randomUUID()}});
  }else deletion=await post('/profile/privacy/requests',{kind:'DELETE',confirmation:'DELETE MY ACCOUNT'});
  const row=await deletion.json();
  const deletionCode=/^[A-Z_]+$/.test(row.code)?row.code:'UNKNOWN';
  assert.equal(deletion.status(),200,`Privacy deletion HTTP ${deletion.status()}; code ${deletionCode}`);
  assert.equal((await post('/admin/privacy/requests/'+row.id+'/approve',{expectedVersion:row.version,reason:'Unauthorized synthetic approval'})).status(),403);
  const client=(await admin('/clients?clientId=bandup-admin'))[0];
  const role=await admin('/clients/'+client.id+'/roles/SECURITY_ADMIN');
  await admin('/users/'+user.id+'/role-mappings/clients/'+client.id,'POST',[role]);
  await page.goto(origin+'/oauth2/authorization/bandup?action=privacy');
  await page.locator('#password').fill(secret);
  if(await page.locator('#username').count())await page.locator('#username').fill(username);
  await page.locator('#kc-login').click();
  await page.waitForURL(url=>url.origin===origin,{timeout:30000});
  if(ui){
    await page.goto(origin+'/#admin');
    await page.getByRole('heading',{name:'Verified access',exact:true}).waitFor();
    await page.getByRole('button',{name:'Errors & Incidents',exact:true}).click();
    await page.getByText('This account has no permission for this operation.',{exact:true}).waitFor();
    await page.getByRole('button',{name:'Privacy Requests',exact:true}).click();
    await page.getByLabel('Review reason (exclude private data)',{exact:true}).fill('Controlled synthetic request review');
    const card=page.getByRole('article').filter({hasText:row.id});
    await card.getByRole('button',{name:'Approve controlled deletion',exact:true}).click();
    await card.getByText(/^Approved$/i).waitFor();
  }else assert.equal((await post('/admin/privacy/requests/'+row.id+'/approve',{expectedVersion:row.version,reason:'Controlled synthetic request review'})).status(),200);
  const operator=await admin('/clients/'+client.id+'/roles/AI_OPERATOR');
  await admin('/users/'+user.id+'/role-mappings/clients/'+client.id,'POST',[operator]);
  await signalReady();
  await page.goto(origin+'/oauth2/authorization/bandup?action=privacy');
  await page.locator('#password').fill(secret);
  if(await page.locator('#username').count())await page.locator('#username').fill(username);
  await page.locator('#kc-login').click();await page.waitForURL(url=>url.origin===origin,{timeout:30000});
  const listing=await context.request.get(origin+'/api/v1/admin/incidents');assert.equal(listing.status(),200);
  const incidentPage=await listing.json();
  const incident=incidentPage.items.find(row=>row.serviceVersion==='local'&&row.errorCode==='BACKUP_FAILED');
  assert.ok(incident);assert.equal(incident.occurrences,1);
  if(ui){
    await page.goto(origin+'/#admin');await page.getByRole('heading',{name:'Verified access',exact:true}).waitFor();
    await page.getByRole('button',{name:'Errors & Incidents',exact:true}).click();
    await page.getByLabel('Review reason (exclude private data)',{exact:true}).fill('Synthetic delivery and operator recovery verified');
    const card=page.getByRole('article').filter({hasText:incident.id});
    await card.getByRole('button',{name:'Acknowledge incident',exact:true}).click();await card.getByText(/^Acknowledged$/i).waitFor();
    await card.getByRole('button',{name:'Resolve incident',exact:true}).click();await card.getByText(/^Resolved$/i).waitFor();
  }else{
    assert.equal((await post('/admin/incidents/'+incident.id+'/acknowledge',{expectedVersion:incident.version,reason:'Synthetic operator acknowledgement'})).status(),200);
    assert.equal((await post('/admin/incidents/'+incident.id+'/resolve',{expectedVersion:incident.version+1,reason:'Synthetic recovery verified'})).status(),200);
  }
  const fixtures=[{spec:'operations-v1.json',path:'/profile/privacy/requests',method:'post',body:saved},{spec:'operations-v1.json',path:'/profile/privacy/requests',method:'post',body:row},{spec:'operations-v1.json',path:'/admin/incidents',body:incidentPage}];
  validateHttp(fixtures);
  validateHttp([{...fixtures[0],body:{...saved,version:'wrong-type'}}],{negative:true});
  console.log('PASS M9 captured native privacy/incident DTO contracts and malformed-response negative control');
  await admin('/users/'+user.id,'PUT',{enabled:false});
  await admin('/users/'+user.id+'/logout','POST');
  await context.close();
  console.log('PASS M9 native fresh authentication, complete five-service export, privacy RBAC, controlled approval and responsive UI');
}
