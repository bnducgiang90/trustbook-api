import assert from 'node:assert/strict'
import { randomUUID, createHash } from 'node:crypto'

const api = 'http://127.0.0.1:8081/api'
const password = process.env.PURCHASE_TEST_PASSWORD
assert.ok(password && process.env.E2E_MST==='9900000001')
const results = []
async function login(username) {
  const auth = await fetch(api+'/auth/login',{method:'POST',headers:{'Content-Type':'application/json','X-TrustBook-Session':'1'},
    body:JSON.stringify({username,password,financialYear:2026,mst:'9900000001'})})
  assert.equal(auth.status,200)
  const headers = {Cookie:auth.headers.get('set-cookie').split(';')[0],'X-TrustBook-Session':'1','Content-Type':'application/json'}
  return async (path,method='GET',data,status=200) => {
    const r = await fetch(api+'/portal/'+path,{method,headers,body:JSON.stringify(data)})
    assert.equal(r.status,status,path)
    const raw=await r.text()
    const value = raw ? JSON.parse(raw) : null
    if(value?.timestamp) delete value.timestamp
    results.push([status,r.headers.get('content-type'),value])
    return value
  }
}
const maker=await login('nguoilap'),other=await login('nguoiduyet')
assert.equal((await maker('access/units'))[0].mst,'9900000001')
assert.equal((await maker('access/people'))[0].self,true)
assert.equal((await maker('access/periods?year=2025'))[0].is_open,false)
assert.equal((await maker('access/periods?year=2026'))[0].is_open,true)
await maker('access/periods?year=1899','GET',undefined,400)
const id=randomUUID()
const report={date:'2026-11-01',title:'B02',details:{manual:987654},version:0}
const route='work/reports/'+id
await maker(route,'PUT',report)
const validUntil=new Date(Date.now()+86400000*5).toISOString().slice(0,10)
const input={reportId:id,validUntil}
await other('shares','POST',input,404)
await maker('shares','POST',{...input,validUntil:'2000-01-01'},400)
await maker('shares','POST',{...input,recipientEmail:'nobody@example.invalid'},404)
const share=await maker('shares','POST',input)
assert.ok((await maker('shares/mine')).some(s=>s.id===share.id))
await other('shares/'+share.id,'DELETE')
assert.deepEqual(JSON.parse((await other('shares/'+share.id)).payload),report.details)
await maker('shares/'+share.id,'DELETE')
await other('shares/'+share.id,'GET',undefined,404)
await maker(route+'?version=1','DELETE')
const key={seller:'9900000003',form:'01',series:'Q1',number:'000001'}
await maker('inbox/draft','POST',{...key,seller:''},400)
await maker('inbox/draft','POST',{...key,number:'never'},404)
const invoice={...key,buyer:'9900000001',currency:'VND',date:'2026-11-01',partner:'Test',net:100,tax:8,gross:108,lines:[]}
const receipt=await maker('inbox/import','POST',invoice)
assert.equal(typeof receipt.created,'boolean')
const draft=await maker('inbox/draft','POST',key)
assert.deepEqual(await maker('inbox/draft','POST',key),draft)
const item=(await maker('work/vouchers')).find(x=>x.id===draft.id)
assert.equal(JSON.parse(item.payload).invoice.number,key.number)
await maker('work/vouchers/'+draft.id+'?version=1','DELETE')
const json=JSON.stringify(results,(k,v)=>v && typeof v==='object' && !Array.isArray(v)?
  Object.fromEntries(Object.keys(v).sort().map(k=>[k,v[k]])):v).replaceAll(id,'REPORT').replaceAll(share.id,'SHARE')
console.log('Portal actions',results.length,createHash('sha256').update(json).digest('hex'))
