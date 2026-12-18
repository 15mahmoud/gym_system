// Local production-bundle UI smoke. All HTTP requests are intercepted and fulfilled with synthetic fixtures.
 // Prereqs: build frontend, then make playwright-core and a Chromium binary available.
 // Usage: PLAYWRIGHT_MODULE=/path/to/playwright-core CHROMIUM_BIN=/path/to/chromium node tests/smoke_frontend_release.cjs
const {chromium}=require(process.env.PLAYWRIGHT_MODULE||'playwright-core');
const assert=require('node:assert/strict');
const path=require('node:path');
const base='http://127.0.0.1:18940/';
const project=path.resolve(__dirname,'..');
const qrEncoder=require(path.join(project,'frontend/node_modules/qrcode'));
const testToken='ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789abcdefg';
(async()=>{
 const browser=await chromium.launch({headless:true,...(process.env.CHROMIUM_BIN?{executablePath:process.env.CHROMIUM_BIN}:{}),args:['--no-sandbox','--disable-dev-shm-usage']});
 try{
 const errors=[];
 const context=await browser.newContext({viewport:{width:390,height:840}});
 const testQr=await qrEncoder.toDataURL(testToken,{errorCorrectionLevel:'M',width:384,margin:4});
 await context.addInitScript((image)=>{
  localStorage.setItem('nadiorbit-language','en');
  const capture=async ()=>{
   const canvas=document.createElement('canvas');canvas.width=384;canvas.height=384;
   const c=canvas.getContext('2d');const img=new Image();img.src=image;
   await img.decode();c.drawImage(img,0,0);
   const stream=canvas.captureStream(15);
   const timer=setInterval(()=>c.drawImage(img,0,0),50);
   const track=stream.getVideoTracks()[0],stop=track.stop.bind(track);
   track.stop=()=>{window.fixtureCameraStopped=true;clearInterval(timer);stop();};
   return stream;
  };
  if(navigator.mediaDevices)navigator.mediaDevices.getUserMedia=capture;
 },testQr);
 let authed=false, pending=true, tokenSent, qrCalls=0, registerCalls=0;
 const gym={gymSlug:'smoke-gym',gymName:'Synthetic Gym',plans:[{id:1,name:'Basic',durationDays:30,price:100}],passwordEnrollment:true,bookingsEnabled:false};
 let visits=[]; let staffNavEnabled=true; let gymName='Synthetic Gym', archived=false;
 let scanCalls=0;
 const operatorGym=()=>({gymSlug:'smoke-gym',gymName,status:'ACTIVE',canOperate:!archived,archived});

 const appMember={gymSlug:gym.gymSlug,gymName:gym.gymName,memberId:pending?null:1,name:'UI Smoke Member',linkStatus:'PENDING_REVIEW'};
 const fs=require('node:fs/promises');
 const ui=path.join(project,'frontend/dist/gymdesk/browser');
 await context.route('**/*',async route=>{
   const p=new URL(route.request().url()), file=path.resolve(ui,'.'+(p.pathname==='/'?'/index.html':p.pathname));
   if(p.origin!==new URL(base).origin||!file.startsWith(ui+'/'))return route.abort();
   const mime={'.js':'text/javascript','.css':'text/css','.html':'text/html','.svg':'image/svg+xml','.webp':'image/webp','.woff2':'font/woff2'}[path.extname(file)]||'application/octet-stream';
   try{return route.fulfill({status:200,body:await fs.readFile(file),contentType:mime});}catch{return route.fulfill({status:404,body:''});}
 });
 await context.route('**/api/**',async route=>{
  const p=new URL(route.request().url()).pathname.replace('/api','');
  const method=route.request().method();
  const form=()=>route.request().postDataJSON();
  const j=(json,status=200)=>route.fulfill({status,json});
  if(p==='/auth/csrf')return j({});
  if(p==='/member/gyms/smoke-gym')return j(gym);
  if(p==='/member/gyms/smoke-gym/auth/register'){
   assert.equal(form().name,'UI Smoke Member');assert.equal(form().phone,'01000000000');assert.equal(form().password,'Fixture!pass123');registerCalls++;
   return j({status:'SUBMITTED',reviewCode:'7AG39KLM32ST'},202);
  }
  if(p==='/member/gyms/smoke-gym/auth/login'){authed=true;return j(appMember);}
  if(p==='/member/auth/me')return authed?j({...appMember,memberId:pending?null:1,linkStatus:pending?'PENDING_REVIEW':'ACTIVE'}):j({code:'UNAUTHENTICATED'},401);
  if(p==='/member/memberships')return j([{id:1,planId:1,planName:'Basic',startDate:'2026-01-01',endDate:'2026-02-01',status:'EXPIRED',price:100,paid:100,balance:0}]);
  if(p==='/member/check-in-code'){assert.equal(method,'POST');qrCalls++;return j({token:testToken,expiresAt:new Date(Date.now()+60000).toISOString()});}
  if(p==='/member/gyms/smoke-gym/auth/recover'){tokenSent=form().token;authed=false;return route.fulfill({status:204});}
  if(p==='/auth/me')return j({gymSlug:gym.gymSlug,gymName:gym.gymName,role:'OWNER',displayName:'Synthetic Owner',username:'owner'});
  if(p==='/dashboard')return j({members:1,activeMemberships:1,checkInsToday:visits.length,revenueThisMonth:100,expensesThisMonth:0,expiringSoon:[],paymentsByDay:[]});
  if(p==='/members')return j([{id:1,name:'UI Smoke Member',phone:'01000000000',archived:false}]);
  if(p==='/platform/billing')return j({status:'ACTIVE',canOperate:true});
  if(p==='/gym-settings'){if(method==='PUT')staffNavEnabled=form().bookingsEnabled;return j({bookingsEnabled:staffNavEnabled});}
  if(p==='/check-ins'&&method==='POST'){assert.equal(form().memberId,1);visits=[{id:1,memberId:1,checkedInAt:new Date().toISOString(),method:'MANUAL'}];return j(visits[0],201);}
  if(p==='/check-ins/scan'){assert.equal(form().token,testToken);scanCalls++;visits.push({id:2,memberId:1,checkedInAt:new Date().toISOString(),method:'QR'});return j(visits.at(-1),201);}
  if(p==='/check-ins')return j(visits);
  if(p==='/platform/operator-entry')return j({enabled:true,mfaRequired:true});
  if(p==='/platform/auth/me')return j({username:'test',displayName:'QA operator',role:'PLATFORM_ADMIN'});
  if(p==='/platform/admin/dashboard')return j({gyms:1,trials:0,active:1,expired:0,suspended:0,pendingTransfers:0,revenueThisMonth:0});
  if(p==='/platform/admin/gyms')return j([operatorGym()]);
  if(p==='/platform/admin/gyms/smoke-gym'&&method==='PUT'){gymName=form().name;return j(operatorGym());}
  if(p==='/platform/admin/gyms/smoke-gym/archive'){assert.equal(form().reason,'Synthetic lifecycle verification');archived=true;return j(operatorGym());}

  if(p==='/member-staff/links'&&method==='GET')return j([{id:11,name:'UI Smoke Member',phone:'01000000000',memberId:1,status:'PENDING',createdAt:new Date().toISOString(),reviewProofRequired:true}]);
  if(p==='/member-staff/links/11/approve'){assert.equal(form().reviewCode,'7AG39KLM32ST');return j({status:'APPROVED'});}
  if(p==='/member-staff/accounts/1/recovery'){assert.equal(method,'POST');return j({token:'Z'.repeat(43),expiresInSeconds:900});}
  if(method==='GET')return j([]);
  return j({code:'NOT_FOUND'},404);
 });
 const p=await context.newPage();p.setDefaultTimeout(5500);
 p.on('pageerror',err=>errors.push(String(err)));
 await p.goto(base+'#join/smoke-gym');
 const assertVisible=async l=>l.waitFor({state:'visible'});
 await assertVisible(p.getByRole('heading',{name:'Sign in',exact:true}));
 assert.equal(await p.getByText('Send verification code',{exact:true}).count(),0);
 await p.getByRole('button',{name:'Create a member account'}).click();
 await p.getByLabel('Your full name').fill('UI Smoke Member');
 await p.getByLabel('Mobile number').fill('٠١٠٠٠٠٠٠٠٠٠');
 await p.getByLabel('Password',{exact:true}).fill('Fixture!pass123');
 await p.getByLabel('Confirm password').fill('Fixture!pass123');
 await p.getByRole('button',{name:'Submit request'}).click();
 await assertVisible(p.getByText('7AG39KLM32ST',{exact:true}));
 assert.equal(registerCalls,1);
 await p.getByLabel('Password',{exact:true}).fill('Fixture!pass123');
 await p.getByRole('button',{name:'Sign in',exact:true}).click();
 await assertVisible(p.getByRole('heading',{name:'Account linkage is under review'}));
 assert.equal(await p.getByRole('button',{name:'Available plans'}).count(),0);
 pending=false;
 await p.getByRole('button',{name:'Check status'}).click();
 await assertVisible(p.getByRole('button',{name:'Check-in card'}));
 assert.equal(await p.getByRole('button',{name:'Classes'}).count(),0);
 await p.getByRole('button',{name:'Check-in card'}).click();
 await assertVisible(p.getByAltText('Your personal check-in QR code'));
 assert.equal(qrCalls,1);
 const longSecret='Z'.repeat(43);
 await p.goto(base+'#join/smoke-gym/recover/'+longSecret);
 await assertVisible(p.getByRole('heading',{name:'Reset password'})).catch(async e=>{console.error('recovery',p.url(),(await p.locator('body').innerText()).slice(0,1000),errors);throw e;});
 assert.equal(new URL(p.url()).hash,'#join/smoke-gym');
 await p.getByLabel('New password',{exact:true}).fill('Fixture!newpassword456');
 await p.getByLabel('Confirm password').fill('Fixture!newpassword456');
 await p.getByRole('button',{name:'Reset password'}).click();
 await assertVisible(p.getByText('Password changed. Please sign in again.'));
 assert.equal(tokenSent,longSecret);
 // UI operating routes for reception, using only synthetic fixture data.
 await p.goto(base+'#checkins');
 await assertVisible(p.getByRole('heading',{name:'Scan a check-in card'}));
 await p.getByRole('button',{name:'Check in',exact:true}).first().click();
 await p.getByRole('searchbox',{name:'Search by name, phone or member number'}).fill('Smoke');
 await p.getByRole('dialog').getByRole('combobox',{name:'Member'}).selectOption({label:'UI Smoke Member · 01000000000 · #1'});
 await p.getByRole('dialog').getByRole('button',{name:'Save'}).click();
 await assertVisible(p.getByText('Manual check-in',{exact:true}));
 await p.getByRole('button',{name:'Open camera'}).click();
 await assertVisible(p.getByText('Visit recorded.',{exact:true}));
 assert.equal(scanCalls,1);
 assert.equal(await p.evaluate(()=>window.fixtureCameraStopped),true);
 await assertVisible(p.getByText('QR check-in',{exact:true}));
 await p.goto(base+'#memberRequests');
 await p.getByRole('button',{name:/Account-link requests/}).click();
 await p.getByRole('button',{name:'Approve',exact:true}).click();
 await p.getByRole('checkbox',{name:'I independently verified the member’s identity.'}).check();
 assert.equal(await p.getByRole('dialog').getByRole('button',{name:'Confirm'}).isEnabled(),false);
 await p.getByLabel('Enrolment review code').fill('7AG39KLM32ST');
 await p.getByRole('dialog').getByRole('button',{name:'Confirm'}).click();
 await assertVisible(p.getByText('Review decision saved.'));
 await p.goto(base+'#members');
 await p.getByRole('button',{name:'Recover member access'}).click();
 await p.getByRole('checkbox',{name:'I independently verified the member’s identity.'}).check();
 await p.getByRole('button',{name:'Create recovery link'}).click();
 const link=await p.getByLabel('Recovery link',{exact:true}).inputValue();
 assert(link.endsWith('#join/smoke-gym/recover/'+longSecret));
 await p.getByRole('dialog').getByRole('button',{name:'Close',exact:true}).last().click();
 await p.goto(base+'#staff');
 await p.getByRole('switch',{name:'Bookings on'}).click();
 await assertVisible(p.getByRole('switch',{name:'Bookings off'}));
 assert.equal(await p.getByRole('navigation').getByRole('link',{name:'Classes',exact:true}).count(),0);
 await p.goto(base+'#operator');
 await p.getByRole("button",{name:"Menu",exact:true}).click();
 await p.getByRole('button',{name:'Gyms',exact:true}).or(p.getByRole('link',{name:'Gyms',exact:true})).click();
 await p.getByRole('button',{name:'Edit',exact:true}).click();
 await p.getByRole('dialog').getByLabel('Gym name').fill('Synthetic Gym Renamed');
 await p.getByRole('dialog').getByRole('button',{name:'Save'}).click();
 await assertVisible(p.getByText('Synthetic Gym Renamed',{exact:true}));
 await p.getByRole('button',{name:'Archive gym',exact:true}).click();
 await p.getByRole('dialog').getByLabel('Reason').fill('Synthetic lifecycle verification');
 await p.getByRole('dialog').getByRole('button',{name:'Confirm'}).click();
 await p.getByLabel('Status',{exact:true}).selectOption('archived');
 await assertVisible(p.getByRole('button',{name:'Restore archived gym'}));
 assert.equal(await p.getByRole('row').filter({hasText:'Synthetic Gym Renamed'}).getByRole('button',{name:'Record offline payment',exact:true}).count(),0);
 assert.deepEqual(errors,[]);
 console.log('PASS: mobile QR enrolment, Arabic digits, approval isolation UI, expiry status, personal QR, fragment recovery, owner manual check-in/recovery, real QR decode, staff proof action, booking controls, and operator gym lifecycle.');
 }finally{await browser.close();}
})().catch(e=>{console.error(e);process.exitCode=1;});
