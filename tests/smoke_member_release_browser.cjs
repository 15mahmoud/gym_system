#!/usr/bin/env node
// Run inside the same disposable PostgreSQL/Caddy environment as tests/release_stage.sh.
 // Requires PLAYWRIGHT_MODULE or an installed playwright-core; CHROMIUM_BIN may override Chromium.
 // Accepts only the synthetic browser fixture created by the staging runner; never runs against production.
const {chromium}=require(process.env.PLAYWRIGHT_MODULE||'playwright-core');
const assert=require('node:assert/strict');
const fs=require('node:fs/promises');
(async()=>{
 const file=process.argv[2];
 assert.match(file,/^\/tmp\/nadi-release-qa\.[A-Za-z0-9]+\/browser-fixture\.json$/);
 const f=JSON.parse(await fs.readFile(file,'utf8'));
 const url=new URL(f.url);
 assert(['public.orbit.example.test','localhost','127.0.0.1'].includes(url.hostname));
 assert.equal(url.protocol,'https:');
 const browser=await chromium.launch({headless:true,...(process.env.CHROMIUM_BIN?{executablePath:process.env.CHROMIUM_BIN}:{}),args:['--no-sandbox','--disable-dev-shm-usage','--no-proxy-server','--host-resolver-rules=MAP public.orbit.example.test 127.0.0.1']});
 try{
 const [memberContext,staffContext]=await Promise.all([browser.newContext({ignoreHTTPSErrors:true,viewport:{width:400,height:850}}),browser.newContext({ignoreHTTPSErrors:true,viewport:{width:1200,height:820}})]);
 for(const c of [memberContext,staffContext])await c.addInitScript(()=>localStorage.setItem('nadiorbit-language','en'));
 const [member,staff]=await Promise.all([memberContext.newPage(),staffContext.newPage()]);
 for(const p of [member,staff])p.setDefaultTimeout(12000);
 const pageErrors=[];for(const p of [member,staff])p.on('pageerror',e=>pageErrors.push(String(e)));
 const base=f.url+'/';
 const memberUrl=base+'#join/'+f.gymSlug;
 const phone='010'+Array.from({length:8},()=>require('node:crypto').randomInt(10)).join('');
 const password='Synthetic-UiRun#'+require('node:crypto').randomBytes(9).toString('hex');
 const memberName='QA Chromium Member';
 const memberLanding=await member.goto(memberUrl);
 assert.match((await memberLanding.allHeaders())['permissions-policy'],/camera=\(self\)/);
 await member.getByRole('button',{name:'Create a member account'}).click();
 assert.equal(await member.getByText('Send verification code',{exact:true}).count(),0);
 await member.getByLabel('Your full name').fill(memberName);
 await member.getByLabel('Mobile number').fill(phone);
 await member.getByLabel('Password',{exact:true}).fill(password);
 await member.getByLabel('Confirm password').fill(password);
 await member.getByRole('button',{name:'Submit request'}).click();
 const receipt=member.locator('.member-review-code output');
 await receipt.waitFor();
 const code=(await receipt.textContent()).trim();assert.match(code,/^[A-Z0-9]{12}$/);
 await member.getByLabel('Password',{exact:true}).fill(password);
 await member.getByRole('button',{name:'Sign in',exact:true}).click();
 await member.getByRole('heading',{name:'Account linkage is under review'}).waitFor();
 assert.equal(await member.getByRole('button',{name:'Available plans'}).count(),0);
 await staff.goto(base+'#login');
 await staff.getByLabel('Gym ID',{exact:true}).fill(f.gymSlug);
 await staff.getByLabel('Username',{exact:true}).fill(f.username);
 await staff.getByLabel('Password',{exact:true}).fill(f.password);
 await staff.getByRole('button',{name:'Sign in',exact:true}).click();
 await staff.getByRole('link',{name:'Members',exact:true}).waitFor();
 await staff.goto(base+'#memberRequests');
 await staff.getByRole('button',{name:/Account-link requests/}).click();
 await staff.getByRole('row').filter({hasText:memberName}).getByRole('button',{name:'Approve',exact:true}).click();
 await staff.getByRole('checkbox',{name:'I independently verified the member’s identity.'}).check();
 assert.equal(await staff.getByRole('dialog').getByRole('button',{name:'Confirm'}).isEnabled(),false);
 await staff.getByLabel('Enrolment review code').fill(code);
 await staff.getByRole('dialog').getByRole('button',{name:'Confirm'}).click();
 await staff.getByText('Review decision saved.',{exact:true}).waitFor();
 await member.getByRole('button',{name:'Check status'}).click();
 await member.getByRole('button',{name:'Check-in card'}).waitFor();
 const get=async resource=>{const r=await staff.request.get(new URL(resource,base).href);assert.equal(r.status(),200,resource);return r.json();};
 const post=async (resource,data)=>{
   await get('/api/auth/csrf');
   const csrf=(await staffContext.cookies()).find(c=>c.name==='XSRF-TOKEN');
   assert(csrf?.value);
   const r=await staff.request.post(new URL(resource,base).href,{data,headers:{'X-XSRF-TOKEN':decodeURIComponent(csrf.value)}});
   assert.equal(r.status(),201,resource+' '+(r.ok()?'':await r.text()));return r.json();
 };
 const members=await get('/api/members'), selected=members.find(m=>m.name===memberName);assert(selected);
 const plan=await post('/api/plans',{name:'Browser QA Access',durationDays:30,price:100,active:true});
 const current=new Intl.DateTimeFormat('en-CA',{timeZone:'Africa/Cairo',year:'numeric',month:'2-digit',day:'2-digit'}).format(new Date());
 const membership=await post('/api/memberships',{memberId:selected.id,planId:plan.id,startDate:current});
 await post('/api/payments',{membershipId:membership.id,amount:100,method:'CASH'});
 await member.getByRole('button',{name:'Check-in card'}).click();
 const qrImage=member.getByAltText('Your personal check-in QR code');
 await qrImage.waitFor();
 const dataURL=await qrImage.getAttribute('src');
 await staffContext.addInitScript(image=>{
  const capture=async ()=>{
   const canvas=document.createElement('canvas');canvas.width=384;canvas.height=384;
   const c=canvas.getContext('2d');const img=new Image();img.src=image;await img.decode();
   c.drawImage(img,0,0,384,384);const s=canvas.captureStream(15);const timer=setInterval(()=>c.drawImage(img,0,0,384,384),50);
   const track=s.getVideoTracks()[0],stop=track.stop.bind(track);track.stop=()=>{window.fixtureCameraStopped=true;clearInterval(timer);stop();};return s;
  };
  if(navigator.mediaDevices)navigator.mediaDevices.getUserMedia=capture;
 },dataURL);
 await staff.goto(base+'#checkins');await staff.reload();
 await staff.getByRole('button',{name:'Open camera'}).click();
 await staff.getByText('Visit recorded.',{exact:true}).waitFor();
 await staff.getByText('QR check-in',{exact:true}).waitFor();
 assert.equal(await staff.evaluate(()=>window.fixtureCameraStopped),true);
 const visits=await get('/api/check-ins');
 assert.equal(visits.find(v=>v.memberId===selected.id)?.method,'QR');
 assert.deepEqual(pageErrors,[]);
 console.log('PASS actual Chromium on disposable Caddy HTTPS/PostgreSQL: enrolment, pending isolation, owner proof approval, active subscription, member QR, real JS decoding and protected API check-in persistence.');
 }finally{await browser.close();}
})().catch(e=>{console.error(e);process.exitCode=1;});
