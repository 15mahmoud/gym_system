/* Runs the packaged UI in Chromium: NODE_PATH to Playwright or install playwright in a separate dev folder. */
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const base = process.env.GYM_URL || 'http://127.0.0.1:8080';
const out = process.env.GYM_SCREENSHOTS;
const token = String(Date.now()).slice(-9);

(async () => {
  const browser = await chromium.launch({headless:true, executablePath:process.env.CHROMIUM_PATH || undefined, args:['--no-sandbox']});
  try {
    const context = await browser.newContext({viewport:{width:1440,height:1000}});
    const page = await context.newPage();
    page.setDefaultTimeout(12000);
    if (process.env.GYM_BROWSER_DEBUG) {
      page.on('response',r=>{if(r.url().includes('/api/')) console.error('HTTP',r.request().method(),r.status(),new URL(r.url()).pathname);});
      page.on('console',m=>{if(m.type()==='error'||m.type()==='warning') console.error('Browser',m.text());});
      page.on('pageerror',e=>console.error('Runtime',e));
    }
    const errors = [];
    page.on('pageerror', e => errors.push(String(e)));
    await page.goto(base+'/#login', {waitUntil:'networkidle'});
    await page.getByRole('heading', {name:'افتح لوحة الجيم'}).waitFor();
    assert.equal(await page.locator('html').getAttribute('dir'),'rtl');
    if (out) {fs.mkdirSync(out,{recursive:true}); await page.evaluate(()=>document.fonts.ready); await page.screenshot({path:path.join(out,'GymDesk-Login.png')});}
    await page.getByRole('button',{name:'English',exact:true}).click();
    await page.getByRole('heading',{name:'Sign in to your gym'}).waitFor();
    assert.equal(await page.locator('html').getAttribute('dir'),'ltr');
    await page.getByLabel('Gym ID').fill('iron-house');
    await page.getByLabel('Username').fill('owner');
    await page.getByLabel('Password',{exact:true}).fill('GymDeskOwner!2026');
    await page.getByRole('button',{name:'Sign in',exact:true}).click();
    await page.getByText('Your gym, in one place').waitFor().catch(async e=>{
      if(process.env.GYM_BROWSER_DEBUG) console.error((await page.locator('body').innerText()).slice(0,800));
      throw e;
    });
    await page.getByRole('button',{name:'العربية',exact:true}).click();
    await page.getByText('كل شغل الجيم، من مكان واحد').waitFor();
    if(out) await page.screenshot({path:path.join(out,'GymDesk-Dashboard.png'),fullPage:true});
    await page.getByRole('button',{name:'English',exact:true}).click();
    await page.getByRole('button',{name:'New member',exact:true}).first().click();
    await page.getByRole('dialog').waitFor();
    await page.keyboard.press('Escape');
    await page.getByRole('dialog').waitFor({state:'hidden'});
    await page.getByRole('button',{name:'New member',exact:true}).first().click();
    await page.getByLabel('Name',{exact:true}).fill('Browser QA '+token);
    await page.getByLabel('Phone',{exact:true}).fill('01'+token);
    await page.getByRole('button',{name:'Save',exact:true}).click();
    await page.getByRole('link',{name:'Members',exact:true}).click();
    await page.getByText('Browser QA '+token,{exact:true}).waitFor();
    await page.reload({waitUntil:'networkidle'});
    assert.equal(await page.locator('html').getAttribute('dir'),'ltr');
    await page.getByRole('button',{name:'Sign out',exact:true}).click();
    await page.getByLabel('Gym ID').fill('pulse-studio');
    await page.getByLabel('Username').fill('owner');
    await page.getByLabel('Password',{exact:true}).fill('GymDeskOwner!2026');
    await page.getByRole('button',{name:'Sign in',exact:true}).click();
    await page.getByRole('link',{name:'Members',exact:true}).click();
    await page.waitForLoadState('networkidle');
    assert.equal(await page.getByText('Browser QA '+token,{exact:true}).count(),0);
    await page.setViewportSize({width:390,height:844});
    assert(await page.evaluate(()=>document.documentElement.scrollWidth <= window.innerWidth+1), 'Document overflows mobile viewport');
    await page.getByRole('button',{name:'Menu',exact:true}).click();
    await page.getByRole('link',{name:'Overview',exact:true}).click();
    await page.getByText('Your gym, in one place').waitFor();
    if(out) await page.screenshot({path:path.join(out,'GymDesk-Mobile.png'),fullPage:true});
    const signup=await browser.newPage({viewport:{width:1280,height:800}});
    await signup.goto(base+'/#login',{waitUntil:'networkidle'});
    await signup.getByRole('button',{name:'English',exact:true}).click();
    await signup.getByRole('button',{name:'Create gym workspace',exact:true}).click();
    await signup.getByLabel('Gym name',{exact:true}).fill('Browser QA Gym');
    await signup.getByLabel('Gym ID',{exact:true}).fill('qa-web-'+token);
    await signup.getByLabel('Display name',{exact:true}).fill('Browser QA Owner');
    await signup.getByLabel('Username',{exact:true}).fill('owner');
    await signup.getByLabel('Password',{exact:true}).fill('WebGymTest!2026');
    await signup.getByRole('button',{name:'Create gym workspace',exact:true}).click();
    await signup.getByText('Your gym, in one place').waitFor();
    assert.deepEqual(errors,[]);
    console.log('PASS: Chromium, auth, Arabic RTL and English LTR, new member, tenant separation visible in UI, mobile menu, no browser errors.');
  } finally {
    await browser.close();
  }
})().catch(e=>{console.error(e);process.exit(1);});
