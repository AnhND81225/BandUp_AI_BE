import { voiceJourney, removeRecording, leaveRecording } from "./voice-ui.mjs";
import assert from 'node:assert/strict';
import {createHash,randomUUID} from 'node:crypto';

export async function m10a({browser,page,context,origin,ui,fresh=false,admin,login,password,step}) {
  // Preserve unchanged abuse budgets shared with the earlier milestone checks.
  for(let i=0;!fresh && i<2;i++)await new Promise(resolve=>setTimeout(resolve,30500));
  const request=context.request;
  const command=async(path,data,method='POST',key=randomUUID(),binary=false)=>{
    const csrf=await(await request.get(origin+'/api/v1/auth/csrf')).json();
    const response=await request.fetch(origin+(path.startsWith('/api/v1/')?path:'/api/v1'+path),{method,data,headers:{[csrf.headerName]:csrf.token,'Idempotency-Key':key,'Content-Type':binary?'audio/wav':'application/json'}});
    assert.ok(response.ok(),`Speaking mutation HTTP ${response.status()} at ${path.split('?')[0]}`);return response.status()===204?null:response.json();
  };
  page.on('response',async response=>{if((response.url().includes('/api/v1/practice/media') || response.url().includes('/api/v1/ai/speech')) && response.status()>=400){const problem=await response.json().catch(()=>({}));console.log('FAIL M10a media HTTP '+response.status()+' code '+(/^[A-Z_]+$/.test(problem.code)?problem.code:'UNKNOWN'));}});
  let sid,mid,snapshot;
  try {
  if(ui){
    ({sid, mid} = await voiceJourney({page,context,origin,step}));
  }else{
    const session=await command('/practice/speaking/voice-sessions',{topic:'Synthetic personal topic',skillId:'grammar.agreement'});sid=session.id;mid=randomUUID();
    const audio=Buffer.alloc(64044);audio.write('RIFF');audio.writeUInt32LE(audio.length-8,4);audio.write('WAVEfmt ',8);audio.writeUInt32LE(16,16);audio.writeUInt16LE(1,20);audio.writeUInt16LE(1,22);audio.writeUInt32LE(16000,24);audio.writeUInt32LE(32000,28);audio.writeUInt16LE(2,32);audio.writeUInt16LE(16,34);audio.write('data',36);audio.writeUInt32LE(audio.length-44,40);
    const upload=await command('/practice/media',{sessionId:sid,bytes:audio.length,sha256:createHash('sha256').update(audio).digest('hex'),consentVersion:'voice-consent-v1'},'POST',mid);
    await command(upload.uploadUrl,audio,'PUT',randomUUID(),true);await command('/practice/media/'+mid+'/complete');await command('/ai/speech/jobs',{mediaId:mid});
    let job;for(let i=0;i<40;i++){job=await(await request.get(origin+'/api/v1/ai/speech/jobs/'+mid)).json();if(!['QUEUED','RUNNING'].includes(job.state))break;await new Promise(resolve=>setTimeout(resolve,1800));}assert.equal(job.state,'COMPLETED');assert.equal(job.result.providerMode,'SIMULATED');assert.equal(job.result.uncertain,true);
    await command('/practice/speaking/voice-sessions/'+sid+'/turns',{mediaId:mid,expectedVersion:0,transcript:'Many students go to school. Learning helps our community.'});const frozen=await command('/practice/speaking/voice-sessions/'+sid+'/snapshots',{expectedVersion:1,phase:'FINAL'});snapshot=frozen.id;await command('/ai/speaking/evaluations',{voiceSnapshotId:snapshot});
  }
  const saved=await(await request.get(origin+'/api/v1/practice/speaking/voice-sessions/'+sid)).json();assert.equal(saved.state,'COMPLETED');assert.equal(saved.turns[0].edited,true);assert.match(saved.turns[0].rawTranscript,/students goes/);snapshot=saved.snapshots.find(s=>s.phase==='FINAL').id;
  let evaluation;for(let i=0;i<40;i++){evaluation=await(await request.get(origin+'/api/v1/ai/speaking/evaluations/'+snapshot)).json();if(!['QUEUED','RUNNING'].includes(evaluation.state))break;await new Promise(resolve=>setTimeout(resolve,1800));}assert.equal(evaluation.state,'COMPLETED');assert.equal(evaluation.result.criteria.length,3);assert.equal(evaluation.result.scoreEstimate,null);assert.ok(evaluation.result.citations.length);assert.equal(evaluation.result.pronunciationScore,undefined);
  const media=await(await request.get(origin+'/api/v1/practice/media/'+mid)).json();const audio=await request.get(origin+media.playbackUrl);assert.equal(audio.status(),200);assert.match(audio.headers()['cache-control'],/no-store/);assert.equal((await audio.body()).length,media.bytes);
  const stranger=await browser.newContext();
  try {
    assert.equal((await stranger.request.get(origin+media.playbackUrl)).status(),401);
    const username='voice-other@example.invalid';
    await admin('/users','POST',{username,email:username,enabled:true,emailVerified:true,firstName:'Synthetic',lastName:'Other',credentials:[{type:'password',temporary:false,value:password+'voice'}]});
    await login(stranger,username,password+'voice');
    assert.equal((await stranger.request.get(origin+'/api/v1/practice/media/'+mid)).status(),404);
    assert.equal((await stranger.request.get(origin+media.playbackUrl)).status(),404);
    const csrf=await(await stranger.request.get(origin+'/api/v1/auth/csrf')).json();
    assert.equal((await stranger.request.delete(origin+'/api/v1/practice/media/'+mid,{headers:{[csrf.headerName]:csrf.token}})).status(),404);
  }finally{await stranger.close();}
  console.log("PASS private recording denied to anonymous and other learner including deletion");
  const invalid=await request.get(origin+media.playbackUrl.replace(/expires=\d+/,'expires=1'));assert.equal(invalid.status(),403);
  if(ui) await removeRecording(page,step);
  else await command('/practice/media/'+mid,null,'DELETE');
  const deleted=await(await request.get(origin+'/api/v1/practice/media/'+mid)).json();assert.equal(deleted.state,'DELETED');const session=await(await request.get(origin+'/api/v1/practice/speaking/voice-sessions/'+sid)).json();assert.equal(session.turns.length,0);assert.equal(session.snapshots.length,0);assert.equal((await request.get(origin+'/api/v1/ai/speech/jobs/'+mid)).status(),404);
  if(ui) await leaveRecording(page,step);
  console.log('PASS M10a real private S3 upload/playback, expiry, exact/edited transcript, three unscored language criteria and cross-service derived-data deletion (synthetic providers only)');
  }catch(error){
    // Do not include audio URLs, transcripts or form values in failure diagnostics.
    console.log("FAIL M10a recorded Speaking check");
    throw error;
  }
}
