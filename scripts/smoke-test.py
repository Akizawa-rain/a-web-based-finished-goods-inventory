"""Run against a local development server; creates clearly named test records."""
import http.cookiejar
import json
import os
import time
import uuid
import urllib.request
import urllib.error
from concurrent.futures import ThreadPoolExecutor

BASE = 'http://127.0.0.1:8080/api'
class Client:
    def __init__(self):
        self.http = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
    def call(self, path, body=None, status=200):
        request = urllib.request.Request(BASE+path, data=None if body is None else json.dumps(body).encode(), headers={'Content-Type':'application/json'})
        try:
            response = self.http.open(request)
        except urllib.error.HTTPError as error:
            response = error
        data = response.read()
        assert response.status == status, (path,response.status,data.decode())
        return json.loads(data) if data else None

admin=Client(); admin.call('/login',{'username':'admin','password':os.environ['ADMIN_PASSWORD']})
stamp=str(time.time_ns()); password=uuid.uuid4().hex
for role in ['WAREHOUSE','REVIEWER']:
    admin.call('/users',{'username':role+stamp,'password':password,'role':role,'enabled':True})
warehouse=Client(); warehouse.call('/login',{'username':'WAREHOUSE'+stamp,'password':password})
reviewer=Client(); reviewer.call('/login',{'username':'REVIEWER'+stamp,'password':password})
warehouse.call('/users',status=403)
warehouse.call('/products',{'code':'TEST-'+stamp,'name':'Integration test','unit':'pcs'})
product=warehouse.call('/products')[0]['id']
def stock(): return next(p['stock'] for p in warehouse.call('/products') if p['id']==product)
def submit(kind,quantity):
    body={'product_id':product,'type':kind,'quantity':quantity,'reason':'Integration test','request_key':str(uuid.uuid4())}
    warehouse.call('/documents',body)
    return warehouse.call('/documents')[0]['id'],body
inbound,body=submit('IN',10)
assert stock()==0
warehouse.call('/documents',body,status=409)
reviewer.call(f'/documents/{inbound}/review',{'approved':True})
assert stock()==10
reviewer.call(f'/documents/{inbound}/review',{'approved':True},status=400)
for quantity in [0,-1,1.5]:
    warehouse.call('/documents',dict(body,request_key=str(uuid.uuid4()),quantity=quantity),status=400)
a,_=submit('OUT',7); b,_=submit('OUT',7)
def approve(doc):
    try: reviewer.call(f'/documents/{doc}/review',{'approved':True}); return True
    except AssertionError as e:
        assert e.args[0][1]==400,e
        return False
with ThreadPoolExecutor(2) as pool: assert sorted(pool.map(approve,[a,b]))==[False,True]
assert stock()==3
reviewer.call(f'/documents/{inbound}/reverse',{'reason':'Insufficient stock test'},status=400)
pending,_=submit('IN',1)
warehouse.call(f'/documents/{pending}/delete',{'reason':'Accidental deletion test'})
reviewer.call(f'/documents/{pending}/review',{'approved':True},status=404)
warehouse.call(f'/documents/{pending}/restore',{})
reviewer.call(f'/documents/{pending}/review',{'approved':False,'note':'Rejection test'})
assert stock()==3
outbound=next(d['id'] for d in warehouse.call('/documents') if d['id'] in [a,b] and d['status']=='APPROVED')
reviewer.call(f'/documents/{outbound}/reverse',{'reason':'Reversal test'})
assert stock()==10
admin.call(f'/documents/{outbound}/restore',{})
assert stock()==3
movements=[m for m in admin.call('/movements') if m['product_id']==product]
assert sum(m['delta'] for m in movements)==stock()
assert len(movements)==4
assert any(l['action']=='RESTORE' and l['entity_id']==pending for l in admin.call('/logs'))
warehouse.call(f'/products/{product}/delete',{},status=400)
print('PASS: login, role checks, integer validation, duplicate prevention, concurrent outbound, review, rejection, deletion, restore, reversal and ledger consistency')
# Permission updates apply to an already logged-in account.
permissions=admin.call('/permissions')
original=[g['permission'] for g in permissions['grants'] if g['role']=='WAREHOUSE']
try:
    admin.call('/permissions/WAREHOUSE',[p for p in original if p!='submit'])
    warehouse.call('/documents',dict(body,request_key=str(uuid.uuid4())),status=403)
finally:
    admin.call('/permissions/WAREHOUSE',original)
# Product recovery and expiry checks use only records created by this test.
warehouse.call('/products',{'code':'TRASH-'+stamp,'name':'Recovery test','unit':'pcs'})
trash_product=warehouse.call('/products')[0]['id']
warehouse.call(f'/products/{trash_product}/delete',{})
warehouse.call(f'/products/{trash_product}/restore',{})
warehouse.call(f'/products/{trash_product}/delete',{})
import subprocess
subprocess.run(['/usr/local/mysql/bin/mysql','-u',os.environ['DB_USER'],'inventory','-e',f'UPDATE products SET deleted_at=NOW()-INTERVAL 8 DAY WHERE id={trash_product}'],env=dict(os.environ,MYSQL_PWD=os.environ['DB_PASSWORD']),check=True,capture_output=True)
warehouse.call(f'/products/{trash_product}/restore',{},status=400)
# Disabled accounts lose access immediately.
account=next(u for u in admin.call('/users') if u['username']=='WAREHOUSE'+stamp)
admin.call('/users',dict(account,enabled=False))
warehouse.call('/products',status=401)
print('PASS: permission revoke/grant, product recovery, expired recovery rejection, account disable')
