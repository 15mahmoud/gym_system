"""Release smoke test against a clean, loopback-only demo. No SMS sends or real payments."""
from http.cookiejar import CookieJar
import json, os, secrets
from urllib.error import HTTPError
from urllib.parse import unquote
from urllib.request import build_opener, HTTPCookieProcessor, Request
host=os.environ.get("GYM_URL","http://127.0.0.1:8082").rstrip("/")
suffix=secrets.token_hex(5)
class Client:
    def __init__(self):
        self.jar=CookieJar()
        self.browser=build_opener(HTTPCookieProcessor(self.jar))
    def call(self,p,body=None,verb=None,expect=200):
        method=verb or ('POST' if body is not None else 'GET')
        hs={'Accept':'application/json'}
        if method not in ('GET','HEAD'):
            self.call('/auth/csrf')
            hs['Content-Type']='application/json'
            hs['X-XSRF-TOKEN']=next(unquote(x.value) for x in self.jar if x.name=='XSRF-TOKEN')
        req=Request(host+'/api'+p,data=json.dumps(body).encode() if body is not None else None,headers=hs,method=method)
        try:
            with self.browser.open(req,timeout=12) as res: code,raw=res.status,res.read()
        except HTTPError as res: code,raw=res.code,res.read()
        expected=expect if isinstance(expect,tuple) else (expect,)
        assert code in expected, f'{method} {p}: expected {expected}, got {code}: {raw[:400]!r}'
        return json.loads(raw) if raw else None
def post(c,p,b):
    return c.call(p,b,expect=(200,201,202))
def staff(slug):
    a=Client()
    post(a,'/auth/register',dict(gymSlug=slug,gymName='QA Portal Gym',username='owner',displayName='QA Owner',password='OrbitQA-Temporary!2026'))
    return a
def signup(c,slug,number,name):
    origin=f'/member/gyms/{slug}/auth/'
    proof=post(c,origin+'start',dict(phone=number))
    assert proof.get('demoCode') and proof.get('challengeId')
    other_browser=Client()
    other_browser.call(origin+'verify',dict(challengeId=proof['challengeId'],code=str(proof['demoCode']),name=name),expect=(400,401,403,404))
    return post(c,origin+'verify',dict(challengeId=proof['challengeId'],code=str(proof['demoCode']),name=name))
def phone():
    return '010'+''.join(str(secrets.randbelow(10)) for _ in range(8))
slug='portal-'+suffix
other_slug=slug+'-other'
a=staff(slug); b=staff(other_slug); c=Client()
plan=post(a,'/plans',dict(name='Portal QA Thirty',durationDays=30,price=650,active=True))
other_plan=post(b,'/plans',dict(name='Other Gym Plan',durationDays=30,price=999,active=True))
view=Client().call('/member/gyms/'+slug)
assert view['plans'][0]['id']==plan['id'] and not any(p['id']==other_plan['id'] for p in view['plans'])
session=signup(c,slug,phone(),'Member QA')
assert session['linkStatus']=='ACTIVE' and session['memberId'] is not None
c.call('/member-staff/requests',expect=(401,403))
b.call('/member/memberships',expect=(401,403))
c.call('/member/requests',dict(planId=other_plan['id'],method='CASH'),expect=404)
req=post(c,'/member/requests',dict(planId=plan['id'],method='VODAFONE_CASH',reference='QA-DEMO'))
assert req['status']=='PENDING' and req['amount']==650
assert c.call('/member/memberships')==[]
b.call(f"/member-staff/requests/{req['id']}/approve",{},expect=404)
paid=post(a,f"/member-staff/requests/{req['id']}/approve",{})
assert paid['status']=='APPROVED'
assert c.call('/member/memberships')[0]['status']=='ACTIVE'
assert c.call('/member/memberships')[0]['balance']==0
assert len(a.call('/payments'))==1 and b.call('/payments')==[]
old=phone()
old_member=post(a,'/members',dict(name='Historical QA',phone=old,email='',notes='Private QA note'))
pending=Client()
held=signup(pending,slug,old,'Claim QA')
assert held['linkStatus']=='PENDING_REVIEW' and held['memberId'] is None
pending.call('/member/memberships',expect=(401,403,409))
link=next(x for x in a.call('/member-staff/links') if x['memberId']==old_member['id'])
b.call(f"/member-staff/links/{link['id']}/approve",{},expect=404)
post(a,f"/member-staff/links/{link['id']}/reject",{})
assert pending.call('/member/auth/me')['linkStatus']=='REJECTED'
pending.call('/member/memberships',expect=403)
post(a,f"/member-staff/links/{link['id']}/approve",{})
assert pending.call('/member/auth/me')['memberId']==old_member['id']
assert c.call('/member/auth/me')['memberId']!=old_member['id']
print('PASS: catalog isolation, browser-bound phone proof, separated staff/member, no history disclosure, atomic offline activation, scoped approvals and legacy review.')
