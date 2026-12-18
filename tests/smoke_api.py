"""Functional and tenant-separation test of the running local GymDesk stack."""
from http.cookiejar import CookieJar
from urllib.request import build_opener, HTTPCookieProcessor, Request
from urllib.error import HTTPError
from urllib.parse import unquote
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo
import json, os, secrets

base = os.environ.get('GYM_URL','http://127.0.0.1:8080').rstrip('/')
today = datetime.now(ZoneInfo('Africa/Cairo')).date()
password = 'SaaS-Test!2026'
run = secrets.token_hex(3)

class Gym:
    def __init__(self):
        self.cookies = CookieJar()
        self.client = build_opener(HTTPCookieProcessor(self.cookies))
    def call(self, route, data=None, method=None, ok=200, csrf=True):
        method = method or ('POST' if data is not None else 'GET')
        args = {'Accept':'application/json'}
        if method in ('POST','PUT','DELETE'):
            args['Content-Type']='application/json'
            if csrf:
                if not any(x.name=='XSRF-TOKEN' for x in self.cookies):
                    self.call('/auth/csrf')
                xsrf = next((unquote(x.value) for x in self.cookies if x.name=='XSRF-TOKEN'),None)
                assert xsrf, 'Expected Angular-compatible XSRF token cookie'
                args['X-XSRF-TOKEN']=xsrf
        req = Request(base+'/api'+route, json.dumps(data).encode() if data is not None else None, args, method=method)
        try:
            with self.client.open(req, timeout=10) as res:
                raw=res.read(); status=res.status
        except HTTPError as res:
            raw=res.read(); status=res.code
        expected = (ok,) if isinstance(ok,int) else ok
        assert status in expected, f'{method} {route}: expected {expected}, got {status}: {raw[:500]!r}'
        return json.loads(raw) if raw and raw.lstrip()[:1] in (b'[',b'{') else None

def create_gym(slug):
    g=Gym()
    who=g.call('/auth/register',dict(gymSlug=slug,gymName='Gym '+slug,username='owner',displayName='Test Owner',password=password),ok=(200,201))
    assert who['role']=='OWNER' and who['gymSlug']==slug
    assert g.call('/auth/me')['gymSlug']==slug
    assert g.call('/members')==[]
    return g

def post(g,r,obj):
    return g.call(r,obj,ok=(200,201))

unauth=Gym()
unauth.call('/members',ok=401)
unauth.call('/auth/register',dict(gymSlug='no-csrf-'+run,gymName='No CSRF',username='owner',displayName='Owner',password=password),ok=403,csrf=False)
a, b = create_gym('gym-a-'+run), create_gym('gym-b-'+run)
m=post(a,'/members',dict(name='Demo Member',phone='01000123456',email='sample@example.invalid',notes='test'))
p=post(a,'/plans',dict(name='Thirty Days',durationDays=30,price=650,active=True))
sub=post(a,'/memberships',dict(memberId=m['id'],planId=p['id'],startDate=today.isoformat()))
assert sub['status']=='ACTIVE' and sub['balance']==650
post(a,'/payments',dict(membershipId=sub['id'],amount=250,method='CASH',notes='Demo'))
a.call('/payments',dict(membershipId=sub['id'],amount=401,method='CASH',notes='Overpayment'),ok=(400,409))
assert a.call('/memberships')[0]['balance']==400
post(a,'/check-ins',dict(memberId=m['id']))
a.call('/check-ins',dict(memberId=m['id']),ok=(400,409))
post(a,'/expenses',dict(title='Demo supplies',category='Supplies',amount=50,date=today.isoformat(),notes='test'))
c=post(a,'/classes',dict(name='Strength',trainer='Demo Trainer',startsAt=(today+timedelta(days=1)).isoformat()+'T18:30',capacity=1))
booking=post(a,f"/classes/{c['id']}/bookings",dict(memberId=m['id']))
assert len(a.call(f"/classes/{c['id']}/bookings"))==1
a.call(f"/classes/{c['id']}/bookings/{booking['id']}",method='DELETE',ok=(200,204))
assert not a.call(f"/classes/{c['id']}/bookings")
m2=post(a,'/members',dict(name='Second Member',phone='01000123457',email='',notes=''))
post(a,'/memberships',dict(memberId=m2['id'],planId=p['id'],startDate=today.isoformat()))
post(a,f"/classes/{c['id']}/bookings",dict(memberId=m['id']))
a.call(f"/classes/{c['id']}/bookings",dict(memberId=m2['id']),ok=(400,409))
for r in ['/members','/memberships','/check-ins','/payments','/expenses','/classes','/plans']:
    assert b.call(r)==[], f'{r} data crossed tenant'
b.call(f"/members/{m['id']}",dict(name='Out of tenant',phone=m['phone'],email='',notes=''),method='PUT',ok=404)
b.call(f"/classes/{c['id']}/bookings",ok=404)
b.call('/memberships',dict(memberId=m['id'],planId=p['id'],startDate=today.isoformat()),ok=404)
b.call('/check-ins',dict(memberId=m['id']),ok=404)
b.call('/payments',dict(membershipId=sub['id'],amount=30,method='CASH',notes=''),ok=404)
assert a.call('/dashboard')['members']==2 and b.call('/dashboard')['members']==0
m_other=post(b,'/members',dict(name='Same Phone Different Gym',phone=m['phone'],email='',notes=''))
assert b.call('/members')[0]['id']==m_other['id']
assert all(person['id']!=m_other['id'] for person in a.call('/members'))
a.call('/auth/register',dict(gymName='Duplicate',gymSlug='gym-b-'+run,username='newowner',displayName='Owner',password=password),ok=409)
s1=post(a,'/staff',dict(username='desk',displayName='Private Reception',role='RECEPTION',password=password))
assert 'password' not in s1 and 'passwordHash' not in s1
b.call(f"/staff/{s1['id']}",dict(displayName='Out of tenant',role='RECEPTION',active=False),method='PUT',ok=404)
desk=Gym()
assert desk.call('/auth/login',dict(gymSlug='gym-a-'+run,username='desk',password=password))['role']=='RECEPTION'
desk.call('/staff',ok=403)
desk.call('/expenses',ok=403)
a.call(f"/staff/{s1['id']}",dict(displayName=s1['displayName'],role='RECEPTION',active=False),method='PUT')
desk.call('/auth/me',ok=401)
owner=next(person for person in a.call('/staff') if person['role']=='OWNER')
a.call(f"/staff/{owner['id']}",dict(displayName=owner['displayName'],role='RECEPTION',active=False),method='PUT',ok=409)
for action, status in [('freeze','FROZEN'),('resume','ACTIVE'),('cancel','CANCELLED')]:
    assert a.call(f"/memberships/{sub['id']}/{action}",{},ok=(200,201))['status']==status
assert a.call('/memberships')[0] is not None
a.call('/auth/logout',{},ok=(200,204))
a.call('/auth/me',ok=401)
a.call('/auth/login',dict(gymSlug='gym-a-'+run,username='owner',password=password))
assert len(a.call('/members'))==2
print('PASS: self-service onboarding, owner session, CSRF, 7 isolated data collections, cross-tenant writes blocked, membership transitions, payment/balance, check-in, class capacity/booking, expenses and dashboard.')
if os.getenv('GYM_TEST_DEMO','1')=='1':
    d=Gym()
    result=d.call('/auth/login',dict(gymSlug='iron-house',username='reception',password='GymDeskDesk!2026'))
    assert result['role']=='RECEPTION'
    d.call('/expenses',ok=403)
    assert d.call('/dashboard')['revenueThisMonth'] is None
    assert isinstance(d.call('/members'),list)
    print('PASS: demo reception can read members, not expenses or revenue aggregates.')
