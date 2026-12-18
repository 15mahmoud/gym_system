"""Disposable local PostgreSQL + production-profile smoke. Never point it at a live site."""
import base64
import hashlib
import hmac
import json
import os
import re
import struct
import time
from http.cookiejar import CookieJar, DefaultCookiePolicy
from urllib.error import HTTPError
from urllib.request import build_opener, HTTPCookieProcessor, Request

base=os.environ.get('GYM_TEST_URL','http://127.0.0.1:18223').rstrip('/')
assert re.fullmatch(r'http://127\.0\.0\.1:\d+',base), 'Run only against a disposable loopback process'
public=os.environ['GYM_PUBLIC_HOST']
admin=os.environ['GYM_OPERATOR_HOST']
assert public.endswith('.test') and admin.endswith('.test'), 'Use private staging host labels'
username=os.environ['GYM_PLATFORM_ADMIN_USERNAME']
password=os.environ['GYM_PLATFORM_ADMIN_PASSWORD']
secret=os.environ['GYM_PLATFORM_ADMIN_TOTP_SECRET']
class Client:
    def __init__(self,hostname):
        self.hostname=hostname
        # Test-only loopback emulation of the TLS edge. Production HTTPS uses normal browser cookie rules.
        self.jar=CookieJar(DefaultCookiePolicy(secure_protocols=('https','http')))
        self.opener=build_opener(HTTPCookieProcessor(self.jar))
    def call(self,path,body=None,expected=200,more=None):
        headers={'Host':self.hostname,'Accept':'application/json' if path.startswith('/api/') else 'text/html',**(more or {})}
        if body is not None:
            if not any(c.name=='XSRF-TOKEN' for c in self.jar):
                self.call('/api/auth/csrf')
            headers['X-XSRF-TOKEN']=next(c.value for c in self.jar if c.name=='XSRF-TOKEN')
            headers['Content-Type']='application/json'
        req=Request(base+path,headers=headers,data=json.dumps(body).encode() if body is not None else None)
        try:
            with self.opener.open(req,timeout=10) as res:
                status, h, raw=res.status,res.headers,res.read()
        except HTTPError as res:
            status,h,raw=res.code,res.headers,res.read()
        allowed=(expected,) if isinstance(expected,int) else expected
        assert status in allowed, f'{path}: expected {allowed}, got {status}, {raw[:240]!r}'
        if not raw or b'json' not in h.get('Content-Type','').encode(): return None,h,raw
        return json.loads(raw),h,raw

def code():
    key=base64.b32decode(secret+'='*((-len(secret))%8))
    message=struct.pack('>Q',int(time.time())//30)
    mac=hmac.new(key,message,hashlib.sha1).digest()
    off=mac[-1]&15
    return str((int.from_bytes(mac[off:off+4],'big') & 0x7fffffff)%1000000).zfill(6)

p=Client(public)
a=Client(admin)
_,html_headers,html=p.call('/')
assert b'NadiOrbit' in html and 'frame-ancestors' in html_headers['Content-Security-Policy']
assert "'unsafe-eval'" not in html_headers['Content-Security-Policy'] and "script-src 'self';" in html_headers['Content-Security-Policy']
assert html_headers.get('Strict-Transport-Security')
p.call('/api/platform/operator-entry',expected=404)
p.call('/api/platform/auth/me',expected=404,more={'X-Forwarded-Host':admin,'X-Forwarded-Proto':'https'})
p.call('/api/platform/admin/gyms',expected=404)
Client('unknown.example.test').call('/',expected=404)
opts,_,_=p.call('/api/platform/payment-options')
assert opts=={'demo':False,'methods':[]}
entry,_,_=a.call('/api/platform/operator-entry')
assert entry['enabled'] and entry['mfaRequired']
a.call('/api/members',expected=404)
a.call('/api/platform/admin/gyms',expected=401)
a.call('/api/platform/auth/login',dict(username=username,password=password),expected=(400,401))
token=code()
who,h,_=a.call('/api/platform/auth/login',dict(username=username,password=password,totp=token))
assert who['role']=='PLATFORM_ADMIN'
cookies=h.get_all('Set-Cookie') or []
session=next(c for c in cookies if c.startswith('__Host-NadiOrbitSession='))
assert all(x.lower() in session.lower() for x in ['Secure','HttpOnly','SameSite=Lax','Path=/'])
assert 'domain=' not in session.lower()
Client(admin).call('/api/platform/auth/login',dict(username=username,password=password,totp=token),expected=(400,401,403))
plan=dict(nameAr='خطة الاختبار',nameEn='Staging check',descriptionAr='',descriptionEn='',monthlyPrice=500,yearlyPrice=5500,active=True)
a.call('/api/platform/admin/plans',plan,expected=(200,201))
gym=dict(gymSlug='prod-smoke',gymName='Production Profile QA',username='stage_owner',displayName='Stage Owner',password='DisposableOwner!2026')
a.call('/api/platform/admin/gyms',gym,expected=201)
p.call('/api/auth/login',dict(gymSlug='prod-smoke',username='stage_owner',password=gym['password']))
original,_,_=p.call('/api/members')
p.call('/api/renewals')
p.call('/api/auth/csrf')
csrf=next(c.value for c in p.jar if c.name=='XSRF-TOKEN')
boundary='orbit-final-private-file-check'
wire=(f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="check.csv"\r\n'
      'Content-Type: text/csv\r\n\r\nname,phone,plan,startDate,price,paid\r\nFinal QA Import,01019999444,,,,\r\n'
      f'--{boundary}--\r\n').encode()
req=Request(base+'/api/imports/members/preview',data=wire,headers={'Host':public,'Content-Type':f'multipart/form-data; boundary={boundary}','X-XSRF-TOKEN':csrf})
with p.opener.open(req,timeout=12) as res: preview=json.load(res)
assert preview['valid']==1 and preview['invalid']==0 and preview['token'], preview
assert p.call('/api/members')[0]==original, 'Preview wrote to production-profile DB.'
p.call('/api/imports/members/commit',{'token':preview['token']},expected=(200,201))
assert any(row['name']=='Final QA Import' for row in p.call('/api/members')[0])
assert p.call('/api/payments')[0]==[]
print('PASS: owner preview then import on restricted PostgreSQL runtime, no new revenue.')
p.call('/api/platform/billing',expected=200)
p.call('/api/platform/billing/checkout',dict(planId=1,period='MONTHLY',method='WALLET',requestId='prod-no-demo'),expected=503)
p.call('/api/member/gyms/prod-smoke/auth/start',dict(phone='01000000001'),expected=503)
print('PASS: PostgreSQL production profile; no demo payments or SMS; public/operator separation; host-only secure cookie and CSP; TOTP required and replay refused; real application routes work.')
