import assert from 'node:assert/strict';

export async function m7({page,context,origin,content}) {
  await page.goto(`${origin}/#knowledge-hub`);
  await page.getByRole('heading',{name:'Knowledge Hub',exact:true}).waitFor();
  await page.getByLabel('Find a concept',{exact:true}).fill('plural');
  await page.getByRole('button',{name:'Search',exact:true}).click();
  await page.getByRole('button',{name:content.m7Knowledge.title,exact:true}).click();
  await page.getByRole('heading',{name:content.m7Knowledge.title,exact:true}).waitFor();
  const reference=page.getByRole('region',{name:'Knowledge reference'});
  await reference.getByText('Synthetic acceptance content',{exact:false}).waitFor();
  assert.ok((await reference.textContent()).includes('Plural subjects take plural verbs.'));
  assert.equal(await reference.locator('script').count(),0);
  await page.getByRole('button',{name:'Close reference',exact:true}).click();
  await page.getByLabel('Find a concept',{exact:true}).fill('no-such-knowledge-zzzz');
  await page.getByRole('button',{name:'Search',exact:true}).click();
  await page.getByRole('status').filter({hasText:'No reviewed knowledge matches these filters.'}).waitFor();
  assert.equal((await context.request.get(`${origin}/api/v1/admin/content/rag`)).status(),403);
  assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth<=window.innerWidth),true);
  console.log('PASS M7 live Knowledge Hub search, cited detail, empty state and denied learner RAG operations on mobile');
}

export async function m7Import({page,content}) {
  const form=page.locator('form').filter({has:page.getByRole('heading',{name:'Create knowledge draft',exact:true})});
  await form.getByLabel('Verified source',{exact:true}).selectOption(content.sourceId);
  await form.getByLabel('Knowledge title',{exact:true}).fill('UI-imported M7 draft');
  await form.getByLabel('Learning objective',{exact:true}).fill('Explain the synthetic concept');
  await form.getByLabel('Registered skill ID',{exact:true}).fill('writing.task2');
  await form.getByLabel('Independent reviewer identity',{exact:true}).fill(content.reviewerId);
  await form.locator('input[type=file]').setInputFiles({name:'synthetic-rule.md',mimeType:'text/markdown',buffer:Buffer.from('# Rule\n\nPlural subjects take plural verbs. UI import synthetic fixture.')});
  await form.getByRole('button',{name:'Create draft',exact:true}).click();
  await form.getByRole('status').filter({hasText:'Independent review is required before publication.'}).waitFor();
  const card=page.getByRole('article').filter({hasText:'UI-imported M7 draft'});
  await card.getByRole('heading').waitFor();
  assert.ok((await card.textContent()).includes('Draft'));
  assert.equal(await card.getByRole('button',{name:/Publish/}).count(),0);
  console.log('PASS M7 Admin file import creates visible immutable draft, without publisher controls');
}
