"""Local multi-tenant SaaS billing smoke. Uses only disposable data and demo funds."""
import datetime
from http.cookiejar import CookieJar
import json
import os
import secrets
from urllib.error import HTTPError
from urllib.parse import unquote
from urllib.request import build_opener, HTTPCookieProcessor, Request

HOST = os.getenv('GYM_URL', 'http://127.0.0.1:8081').rstrip('/')
sfx = secrets.token_hex(4)

class Browser:
    def __init__(self):
        self.cookies = CookieJar()
        self.client = build_opener(HTTPCookieProcessor(self.cookies))
    def call(self, route, body=None, method=None, status=200, csrf=True):
        verb = method or ('POST' if body is not None else 'GET')
        h = {'Accept': 'application/json'}
        wire = None
        if body is not None:
            wire = json.dumps(body).encode()
            h['Content-Type'] = 'application/json'
        if verb in ('POST','PUT','PATCH','DELETE') and csrf:
            self.call('/auth/csrf')
            h['X-XSRF-TOKEN'] = next(unquote(c.value) for c in self.cookies if c.name == 'XSRF-TOKEN')
        req = Request(HOST + '/api' + route, headers=h, data=wire, method=verb)
        try:
            with self.client.open(req, timeout=12) as res:
                code, raw = res.status, res.read()
        except HTTPError as res:
            code, raw = res.code, res.read()
        codes = (status,) if isinstance(status, int) else status
        assert code in codes, f'{verb} {route}: expected {codes}, got {code}: {raw[:500]!r}'
        return json.loads(raw) if raw else None

def make_gym(suffix):
    client=Browser()
    gymSlug=f'orbit-{sfx}-{suffix}'
    who=client.call('/auth/register',dict(gymSlug=gymSlug,gymName=f'Orbit QA {suffix}',
        username='owner',displayName='Orbit QA Owner',password='NadiOrbit-Test!2026'),status=(200,201))
    assert who['gymSlug']==gymSlug
    summary=client.call('/platform/billing')
    assert summary['status']=='TRIAL' and summary['canOperate'] and summary['payments']==[]
    assert summary['trialEndsOn'] is not None
    return client,gymSlug

a, gym=make_gym('a')
b, other=make_gym('b')
operator=Browser()
a.call('/platform/admin/gyms', status=(401,403))
a.call('/platform/admin/payments', status=(401,403))
operator.call('/platform/auth/login',dict(username='platform',password='OrbitAdmin!2026'),status=(200,204))
assert operator.call('/platform/auth/me')['role']=='PLATFORM_ADMIN'
manual_slug=f'orbit-{sfx}-manual'
manual_pw='Operator-Created!2026'
manual=operator.call('/platform/admin/gyms',dict(gymSlug=manual_slug,gymName='Operator QA Gym',username='manualowner',displayName='Demo Owner',password=manual_pw),status=201)
assert manual['gymSlug']==manual_slug and 'password' not in manual and 'passwordHash' not in manual
a.call('/platform/admin/gyms',dict(gymSlug=f'orbit-{sfx}-blocked',gymName='Invalid',username='manualowner',displayName='Demo Owner',password=manual_pw),status=(401,403))
manual_owner=Browser()
actual=manual_owner.call('/auth/login',dict(gymSlug=manual_slug,username='manualowner',password=manual_pw))
assert actual['role']=='OWNER'
operator.call('/members',status=(401,403))
operator.call('/platform/billing',status=(401,403))
plans=Browser().call('/platform/plans')
assert len(plans)>=1 and all(p['active'] for p in plans)
options=Browser().call('/platform/payment-options')
assert options['demo'] and set(options['methods'])>={'CARD','WALLET','BANK_TRANSFER'}
p=plans[0]
a.call('/platform/billing/checkout', dict(planId=p['id'],period='MONTHLY',method='CARD',requestId=f'csrf-{sfx}'),status=403,csrf=False)
attempt=dict(planId=p['id'],period='MONTHLY',method='CARD',requestId=f'card-{sfx}')
pay=a.call('/platform/billing/checkout',attempt,status=(200,201))
assert pay['status']=='PAID' and pay['amount']==p['monthlyPrice'] and pay['gymSlug']==gym
same=a.call('/platform/billing/checkout',attempt,status=(200,201))
assert pay['id']==same['id'] and len(a.call('/platform/billing')['payments'])==1
wallet=a.call('/platform/billing/checkout',dict(planId=p['id'],period='YEARLY',method='WALLET',requestId=f'wallet-{sfx}'),status=(200,201))
assert wallet['status']=='PAID' and wallet['amount']==p['yearlyPrice']
assert b.call('/platform/billing')['payments']==[]
sub=a.call('/platform/billing')
before=sub['paidThrough']
bank=a.call('/platform/billing/checkout',dict(planId=p['id'],period='MONTHLY',method='BANK_TRANSFER',reference='TEST-ONLY-01',requestId=f'bank-{sfx}'),status=(200,201))
assert bank['status']=='PENDING' and a.call('/platform/billing')['paidThrough']==before
a.call(f"/platform/admin/payments/{bank['id']}/approve",{},status=(401,403))
approved=operator.call(f"/platform/admin/payments/{bank['id']}/approve",{},status=(200,201))
assert approved['status']=='PAID' and a.call('/platform/billing')['paidThrough']>before
bank2=b.call('/platform/billing/checkout',dict(planId=p['id'],period='MONTHLY',method='BANK_TRANSFER',reference='TEST-ONLY-02',requestId=f'bank-b-{sfx}'),status=(200,201))
rejected=operator.call(f"/platform/admin/payments/{bank2['id']}/reject",{},status=(200,201))
assert rejected['status']=='REJECTED' and b.call('/platform/billing')['status']=='TRIAL'
offline=dict(gymSlug=other,planId=p['id'],period='MONTHLY',method='VODAFONE_CASH',reference='TEST-OFFLINE',requestId=f'offline-{sfx}')
b.call('/platform/admin/payments/manual',offline,status=(401,403))
confirmed=operator.call('/platform/admin/payments/manual',offline,status=(200,201))
assert confirmed['status']=='PAID' and confirmed['method']=='VODAFONE_CASH' and confirmed['gymSlug']==other
t=b.call('/platform/billing')['paidThrough']
assert operator.call('/platform/admin/payments/manual',offline,status=(200,201))['id']==confirmed['id']
assert b.call('/platform/billing')['paidThrough']==t
cash=operator.call('/platform/admin/payments/manual',dict(gymSlug=other,planId=p['id'],period='MONTHLY',method='CASH',requestId=f'offline-cash-{sfx}'),status=(200,201))
assert cash['status']=='PAID' and b.call('/platform/billing')['paidThrough']>t
operator.call(f'/platform/admin/gyms/{gym}/suspend',{},status=(200,201))
assert a.call('/platform/billing')['status']=='SUSPENDED' and not a.call('/platform/billing')['canOperate']
a.call('/members',dict(name='Blocked',phone='01012345678',email='',notes=''),status=403)
b.call('/members',dict(name='Allowed',phone='01012345678',email='',notes=''),status=(200,201))
operator.call(f'/platform/admin/gyms/{gym}/restore',{},status=(200,201))
assert a.call('/platform/billing')['status']=='ACTIVE'
a.call('/members',dict(name='Restored',phone='01012345678',email='',notes=''),status=(200,201))
assert b.call('/members')[0]['name']=='Allowed'
assert a.call('/members')[0]['name']=='Restored'
plan=b.call('/plans',dict(name='Demo Member Plan',durationDays=30,price=100,active=True),status=(200,201))
member=b.call('/members')[0]
today=datetime.date.today().isoformat()
membership=b.call('/memberships',dict(memberId=member['id'],planId=plan['id'],startDate=today),status=(200,201))
rec=b.call('/payments',dict(membershipId=membership['id'],amount=100,method='VODAFONE_CASH',notes='Demo payment received'),status=(200,201))
assert rec['method']=='VODAFONE_CASH' and b.call('/memberships')[0]['balance']==0
assert not any(row['amount']==100 and row.get('gymSlug')==other for row in operator.call('/platform/admin/payments'))
admin=operator.call('/platform/admin/dashboard')
assert admin['gyms']>=2 and admin['revenueThisMonth']>=pay['amount']+wallet['amount']+approved['amount']
original=dict(nameAr='تجربة',nameEn=f'QA trial {sfx}',descriptionAr='جيم تجريبي',descriptionEn='Local gym QA',monthlyPrice=555,yearlyPrice=5100,active=True)
new=operator.call('/platform/admin/plans',original,status=(200,201))
assert any(row['id']==new['id'] for row in Browser().call('/platform/plans'))
original['active']=False
operator.call(f"/platform/admin/plans/{new['id']}",original,method='PUT')
assert not any(row['id']==new['id'] for row in Browser().call('/platform/plans'))
print('PASS: public catalog, trial, separate operator, source-priced card and wallet simulation, idempotency, transfer review, manual cash/wallet entry, separate member receipts, plan edits, suspension and gym isolation.')
