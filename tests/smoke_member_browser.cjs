const {chromium}=require('playwright'); const assert=require('node:assert/strict');
const base=(process.env.GYM_URL||'http://127.0.0.1:8082').replace(/\/$/,'');
assert.match(base,/^http:\/\/127\.0\.0\.1:\d+$/,'Use a disposable local demo only');
const arDigits=s=>s.replace(/[0-9]/g,c=>String.fromCharCode(0x660+Number(c)));
async function status(r,w=200){ assert.equal(r.status(),w,await r.text());return r.json() }
async function req(ctx,p,body,expect=200){
 if(body===undefined)return status(await ctx.request.get(base+'/api'+p),expect);
 await ctx.request.get(base+'/api/auth/csrf');
 const csrf=(await ctx.cookies()).find(c=>c.name==='XSRF-TOKEN').value;
 return status(await ctx.request.post(base+'/api'+p,{data:body,headers:{'X-XSRF-TOKEN':csrf}}),expect);
}
async function headed(page,name){await page.getByRole('heading',{name,exact:true}).waitFor()}
function exact(page,name){return page.getByRole('button',{name,exact:true})}
function nav(page,name){return page.getByRole('navigation',{name:'Member portal',exact:true}).getByRole('button',{name,exact:true})}
async function fillMember(p,phone,name,asArabic=false){
 await p.goto(base+'/#join/iron-house');
 if(asArabic){
  await headed(p,'رقم الموبايل');
  assert.equal(await p.locator('html').getAttribute('dir'),'rtl');
  assert.equal(await p.evaluate(()=>document.documentElement.scrollWidth),390);
  await p.getByLabel('رقم الموبايل',{exact:true}).fill(arDigits(phone));
  const [start]=await Promise.all([p.waitForResponse(r=>r.url().includes('/auth/start')&&r.request().method()==='POST'),exact(p,'إرسال رمز التحقق').click()]);
  const {demoCode}=await start.json();assert(demoCode);
  assert.equal(await p.locator('.member-demo-code').count(),0);
  await p.getByLabel('رمز التحقق',{exact:true}).fill(arDigits(demoCode));
  await p.getByLabel('اسمك الكامل',{exact:true}).fill(name);
  await exact(p,'تحقق وكمّل').click();
  await headed(p,'أهلًا، '+name);
  if(await p.locator('html').getAttribute('dir')==='rtl')await exact(p,'English').click();
 }else{
  if(await p.locator('html').getAttribute('dir')==='rtl')await exact(p,'English').click();
  await headed(p,'Mobile number');
  await p.getByLabel('Mobile number',{exact:true}).fill(phone);
  const [start]=await Promise.all([p.waitForResponse(r=>r.url().includes('/auth/start')&&r.request().method()==='POST'),exact(p,'Send verification code').click()]);
  const {demoCode}=await start.json();assert(demoCode);
  assert.equal(await p.locator('.member-demo-code').count(),0);
  await p.getByLabel('Verification code',{exact:true}).fill(demoCode);
  await p.getByLabel('Your full name',{exact:true}).fill(name);
  await exact(p,'Verify and continue').click();
 }
 await headed(p,'Welcome, '+name);
}
(async()=>{
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH||undefined, headless:true, args:['--no-sandbox','--disable-dev-shm-usage']});
 try{
 const contexts=[];const make=async options=>{const c=await browser.newContext(options);contexts.push(c);return c};
 const owner=await make();const desk=await make();const a=await make({viewport:{width:390,height:844},reducedMotion:'reduce'});const b=await make();
 const errors=[]; for(const c of contexts)c.on('page',p=>p.on('pageerror',e=>errors.push(String(e))));
 const lobby=await a.newPage(); let landingNetwork=[];lobby.on('request',r=>landingNetwork.push(r.url()));
 const res=await lobby.goto(base); assert.match(res.headers()['content-security-policy'],/script-src 'self'/);
 assert.equal(await lobby.locator('a[href="#operator"]').count(),0);
 assert.equal(landingNetwork.filter(u=>/platform\/(operator-entry|auth)/.test(u)).length,0);
 await lobby.close();
 const auth=await req(owner,'/auth/login',{gymSlug:'iron-house',username:'owner',password:'GymDeskOwner!2026'});assert.equal(auth.role,'OWNER');
 const nextDay=new Date(Date.now()+86400000).toISOString().slice(0,10);
 const cls=await req(owner,'/classes',{name:'QA One Seat Session',trainer:'QA Instructor',startsAt:nextDay+'T19:00',capacity:1},201);
 const p=await desk.newPage();await p.goto(base+'/#login');await exact(p,'English').click();
 await p.getByLabel('Gym ID',{exact:true}).fill('iron-house');await p.getByLabel('Username',{exact:true}).fill('reception');await p.getByLabel('Password',{exact:true}).fill('GymDeskDesk!2026');
 await exact(p,'Sign in').click();await p.getByRole('link',{name:'Member requests',exact:true}).click();
 let token=(await desk.cookies()).find(c=>c.name==='XSRF-TOKEN');
 let walletResult=await desk.request.get(base+'/api/platform/billing');assert.equal(walletResult.status(),403);
 assert.equal(await p.getByRole('link',{name:'Billing',exact:true}).count(),0);
 const m=await a.newPage();await fillMember(m,'01088128371','QA Arabic Member',true);
 await nav(m,'Available plans').click();await exact(m,'Send request to gym').click();
 await m.getByText('Request sent. The gym still needs to confirm receipt.',{exact:true}).waitFor();
 await exact(p,'Refresh requests').click();
 let row=p.getByRole('row').filter({hasText:'QA Arabic Member'});await row.getByRole('button',{name:'Reject',exact:true}).click();
 await p.locator('dialog[open]').getByRole('button',{name:'Confirm',exact:true}).click();await row.waitFor({state:'hidden'});
 await nav(m,'My membership').click();await exact(m,'Check status').click();
 await m.getByRole('row').filter({hasText:'Rejected'}).waitFor();
 await nav(m,'Available plans').click();await exact(m,'Send request to gym').click();
 await m.getByText('Request sent. The gym still needs to confirm receipt.',{exact:true}).waitFor();
 async function approve(name){ await exact(p,'Refresh requests').click(); const row=p.getByRole('row').filter({hasText:name});await row.getByRole('button',{name:'Approve',exact:true}).click();const d=p.locator('dialog[open]'); const confirm=d.getByRole('button',{name:'Confirm',exact:true});assert(await confirm.isDisabled());await d.getByRole('checkbox').check();await confirm.click();await row.waitFor({state:'hidden'});}
 await approve('QA Arabic Member');
 const m2=await b.newPage();await fillMember(m2,'01088128372','QA Second Member');
 await nav(m2,'Classes').click();const ca2=m2.locator('article').filter({hasText:'QA One Seat Session'});await ca2.getByRole('button',{name:'Book class',exact:true}).click();
 await m2.locator('[role=alert]').filter({hasText:/membership/i}).waitFor();
 await nav(m2,'Available plans').click();
 await exact(m2,'Vodafone Cash').click();await m2.locator('input[name=memberPaymentReference]').fill('QA-REF-017');
 await exact(m2,'Send request to gym').click();
 await m2.getByText('Request sent. The gym still needs to confirm receipt.',{exact:true}).waitFor();
 await approve('QA Second Member');
 for(const page of [m,m2]){await nav(page,'My membership').click();await exact(page,'Check status').click();await page.locator('.member-sub-card .status').filter({hasText:'Active'}).first().waitFor();await nav(page,'Classes').click();}
 const ca=m.locator('article').filter({hasText:'QA One Seat Session'});await ca.getByRole('button',{name:'Book class',exact:true}).click();await ca.getByRole('button',{name:'Cancel my booking',exact:true}).waitFor();
 await ca2.getByRole('button',{name:'Book class',exact:true}).click();
 await m2.locator('[role=alert]').filter({hasText:/full/i}).waitFor();
 await ca2.getByRole('button',{name:'Book class',exact:true,disabled:true}).waitFor();
 await ca2.getByText('Class full',{exact:true}).waitFor();
 await ca.getByRole('button',{name:'Cancel my booking',exact:true}).click();
 await ca.getByRole('button',{name:'Book class',exact:true}).waitFor();
 await exact(m2,'Refresh classes').click();
 await ca2.getByRole('button',{name:'Book class',exact:true,disabled:false}).click();
 await ca2.getByRole('button',{name:'Cancel my booking',exact:true}).waitFor();
 await exact(m,'Sign out').click();
 await headed(m,'Mobile number');assert.equal(await m.locator('.member-sub-card').count(),0);

 await req(owner,'/members',{name:'Historical QA Identity',phone:'01088128373',email:'',notes:''},201);
 await fillMember(m,'01088128373','QA Link Claim');
 await headed(m,'Account linkage is under review');
 assert.equal(await m.getByText('Historical QA Identity',{exact:true}).count(),0);
 await exact(p,'Refresh requests').click();
 await p.getByRole('button',{name:/Account-link requests/}).click();
 const linkRow=p.getByRole('row').filter({hasText:'QA Link Claim'});
 await linkRow.getByRole('button',{name:'Reject',exact:true}).click();
 await p.locator('dialog[open]').getByRole('button',{name:'Confirm',exact:true}).click();
 await linkRow.waitFor({state:'hidden'});
 await exact(m,'Check status').click();
 await m.waitForLoadState('networkidle');
 const myStatus=await req(a,'/member/auth/me');
 const rejectedHead=m.getByRole('heading',{name:'Account linkage was not approved',exact:true});
 console.log('Link rejection result:',myStatus.linkStatus,'memberId:',myStatus.memberId,'member denied-page rendered:',await rejectedHead.count());
 assert.equal(myStatus.memberId,null);
 assert.equal(myStatus.linkStatus,'REJECTED');
 await rejectedHead.waitFor();
 const history=await a.request.get(base+'/api/member/memberships');assert.equal(history.status(),403);
 assert.equal(await m.getByText('Historical QA Identity',{exact:true}).count(),0);
 const separate=await p.context().request.get(base+'/api/platform/auth/me');assert.equal(separate.status(),401);
 assert.deepEqual(errors,[]);
 console.log('PASS: no public operator link/API probe; CSP; Arabic numeral OTP/mobile width; distinct member/reception; reception SaaS billing forbidden; cash reject/re-request/approve attestation; Vodafone review; no membership no booking; last-seat capacity; cancel releases seat; stale seat refreshes and reopens via Refresh classes; legacy link rejection shown with history forbidden; sign out clears member view; no JS exceptions.');
 }catch(e){console.error(e);for(const c of browser.contexts())for(const p of c.pages())console.error(p.url(),(await p.locator('body').innerText().catch(()=> '')).slice(-820));process.exitCode=1}finally{await browser.close()}
})();
