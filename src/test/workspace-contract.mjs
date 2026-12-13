import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import { randomUUID } from 'node:crypto'

const api = 'http://127.0.0.1:8081/api'
const password = process.env.PURCHASE_TEST_PASSWORD
assert.ok(password && process.env.E2E_MST==='9900000001')
const digest = createHash('sha256')
const id = randomUUID()
let count = 0
async function user(username) {
  const auth = await fetch(api+'/auth/login',{method:'POST',headers:{'Content-Type':'application/json','X-TrustBook-Session':'1'},
    body:JSON.stringify({username,password,financialYear:2026,mst:'9900000001'})})
  assert.equal(auth.status,200)
  const headers = {Cookie:auth.headers.get('set-cookie').split(';')[0],'X-TrustBook-Session':'1','X-Portal-Year':'2026','Content-Type':'application/json'}
  return async (category,method='GET',item,status=200) => {
    const path = category+(method==='GET'?'':'/'+id)+(method==='DELETE'?'?version='+item.version:'')
    const r = await fetch(api+'/portal/work/'+path,{method,headers,body:method==='PUT'?JSON.stringify(item):undefined})
    assert.equal(r.status,status,method+' '+category)
    const raw = await r.text()
    const body = raw ? JSON.parse(raw) : null
    if (body?.timestamp) delete body.timestamp
    digest.update(JSON.stringify([r.status,r.headers.get('content-type'),body],(k,v)=>
      typeof v==='string'?v.replaceAll(id,'UUID'):v && typeof v==='object' && !Array.isArray(v)?
        Object.fromEntries(Object.keys(v).sort().map(k=>[k,v[k]])):v))
    count++
    return body
  }
}
const maker=await user('nguoilap'),other=await user('nguoiduyet')
await maker('none','GET',null,404)
for (const category of ['reports','vouchers','schedules','policies','imports','connections','reconciliations']) {
  const item={title:'  Phiếu 01  ',date:'2026-11-02',details:{year:'2026',legacy:true,amount:987654,lines:[null,'001']},version:0,owner:'pilot-2',mst:'9900000002'}
  await maker(category,'PUT',{...item,details:[]},400)
  const saved=await maker(category,'PUT',item)
  assert.equal(saved.title,'Phiếu 01')
  assert.equal(typeof saved.payload,'string')
  assert.deepEqual(JSON.parse(saved.payload),item.details)
  assert.equal(saved.version,1)
  assert.ok(!(await other(category)).some(row=>row.id===id))
  await maker(category,'PUT',item,409)
  const updated=await maker(category,'PUT',{...item,version:1})
  assert.equal(updated.version,2)
  assert.deepEqual((await maker(category)).find(row=>row.id===id),updated)
  await maker(category,'DELETE',saved,409)
  await other(category,'DELETE',updated,409)
  assert.equal(await maker(category,'DELETE',updated),null)
}
console.log('Workspace',count,digest.digest('hex'))
