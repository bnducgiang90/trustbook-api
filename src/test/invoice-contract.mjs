import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'

const api='http://127.0.0.1:8081/api'
const password=process.env.PURCHASE_TEST_PASSWORD
assert.ok(password && process.env.E2E_MST==='9900000001')
const login=await fetch(api+'/auth/login',{method:'POST',headers:{'Content-Type':'application/json','X-TrustBook-Session':'1'},
  body:JSON.stringify({username:'nguoiduyet',password,financialYear:2026,mst:'9900000001'})})
assert.equal(login.status,200)
const cookie=login.headers.get('set-cookie').split(';')[0]
let requests=0
async function call(path,status,body,auth,method=body?'POST':'GET') {
  const headers={'Content-Type':'application/json',...(auth?{Authorization:'Bearer '+auth}:{Cookie:cookie,'X-TrustBook-Session':'1'})}
  const res=await fetch(api+path,{method,headers,body:JSON.stringify(body)})
  assert.equal(res.status,status,path)
  requests++
  const raw=await res.text()
  return raw?JSON.parse(raw):null
}
const prefix='/portal/connections/'
const invoice={seller:'9900000001',buyer:'9900000003',currency:'VND',form:'01',series:'T1',
  number:randomUUID().slice(0,12),date:'2026-11-20',net:'925926.01',tax:74074,gross:'1000000.01',lines:[{code:'0001'}]}
const post='/integrations/invoices'
await call(prefix+'keys',400,{title:'',days:1})
const title=randomUUID()
const result=await call(prefix+'keys',200,{title,days:1})
assert.ok(typeof result.key==='string' && result.key.length===43)
const lookup=async()=> (await call(prefix+'list',200)).find(r=>r.title===title)
const connection=await lookup()
try {
  assert.equal(connection.received,0)
  await call(post,401,invoice,'x')
  await call(post,400,{...invoice,gross:null},result.key)
  const sent=await Promise.all([call(post,200,invoice,result.key),call(post,200,invoice,result.key)])
  assert.deepEqual(sent.map(r=>r.created).sort(),[false,true])
  await call(post,409,{...invoice,gross:1},result.key)
  assert.equal((await call('/portal/inbox/import',200,invoice)).created,false)
  const next=await lookup()
  assert.equal(next.received,1)
  assert.ok(next.last_received)
} finally {
  await call(prefix+'keys/'+connection.id,200,undefined,null,'DELETE')
}
await call(post,401,invoice,result.key)
assert.equal((await lookup()).status,'Đã thu hồi')
console.log('PASS integration + manual import',requests)
