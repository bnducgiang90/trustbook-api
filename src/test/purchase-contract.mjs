import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'

const root = 'http://127.0.0.1:8081/api'
const password = process.env.PURCHASE_TEST_PASSWORD
assert.ok(password && process.env.E2E_MST === '9900000001')
const path = '/purchases/9900000001/2026-11'
const id = 'da1afefd-dcaa-474d-850d-bbfa1889f040'
const snapshots = []
async function login(username) {
  const res = await fetch(root+'/auth/login',{method:'POST',headers:{'Content-Type':'application/json','X-TrustBook-Session':'1'},
    body:JSON.stringify({username,password,mst:'9900000001',financialYear:2026})})
  assert.equal(res.status,200)
  const cookie = res.headers.get('set-cookie')
  assert.ok(cookie && /HttpOnly/i.test(cookie))
  assert.equal(res.headers.get('cache-control'),'no-store')
  assert.deepEqual(Object.keys(await res.json()).sort(),['expiresIn','user'])
  return async (route, body, status=200) => {
    const r = await fetch(root+route, {method:body?'POST':'GET',headers:{Cookie:cookie.split(';')[0],
      'X-TrustBook-Session':'1','Content-Type':'application/json'},body:body&&JSON.stringify(body)})
    assert.equal(r.status,status,route)
    const data = await r.json()
    if (status!==200) assert.equal(typeof data.message,'string')
    snapshots.push([route,status,r.headers.get('content-type'),data])
    return data
  }
}
const maker = await login('nguoilap')
const reviewer = await login('nguoiduyet')
const draft = {date:'2026-11-20',invoiceDate:'2026-11-19',supplier:'NCC01',series:'TEST',invoice:'00001',
  lines:[{sku:'VT01',warehouse:'K01',group:'VL',account:'152',qty:'1.125',price:'102.25',vat:'8'}]}
const save = {action:'SAVE',version:0,draft,uid:'pilot-2',mst:'9900000002',username:'spoof'}
const url = path+'/'+id
assert.equal((await maker('/purchases')).length,4)
await maker('/purchases/9999999999/2026-11',undefined,403)
await maker('/purchases/9900000001/2025-11/'+id,{...save,draft:{...draft,date:'2025-11-20',invoiceDate:'2025-11-19'}},409)
await maker(url,{action:'SAVE',version:-1},400)
await maker(url,{...save,draft:{...draft,lines:[]}},400)
if (process.argv.includes('--resume')) {
  const old = (await maker(path)).docs.find(d=>d.id===id)
  assert.equal(old.status,'DRAFT')
  assert.equal(old.body.invoice,'00001')
  assert.equal(old.history[0].actor,'nguoilap')
  assert.equal((await maker(url,{action:'SUBMIT',version:1})).version,2)
  assert.equal((await reviewer(url,{action:'APPROVE',version:2})).version,3)
  assert.equal((await reviewer(url,{action:'POST',version:3})).version,4)
  const state=await maker(path)
  assert.equal(state.docs.filter(d=>d.status==='POSTED').length,3)
  assert.equal(new Set(state.docs.map(d=>d.header_id)).size,3)
  console.log('PASS B3 draft -> posted, existing postings retained')
} else {
  assert.deepEqual(await maker(url,save),{id,version:1})
  const state = await maker(path)
  const doc = state.docs.find(d=>d.id===id)
  assert.equal(doc.mine,true)
  assert.equal(doc.history[0].actor,'nguoilap')
  assert.equal(doc.body.lines[0].price,102.25)
  const paid = state.docs.find(d=>d.header_id==='PN2')
  const payment = state.payments.find(p=>p.receipt===paid.id)
  const pay = {id:payment.id,amount:1000000,date:'2026-11-21',bank:'112'}
  const payPath = path+'/'+paid.id+'/payments'
  assert.deepEqual(await reviewer(payPath,pay),[{header:'PC3'}])
  await reviewer(payPath,{...pay,amount:1},409)
  await maker(payPath,pay,403)
  assert.equal((await maker(path)).payments.length,1)
  const ids = new Map([...state.docs.map(d=>[d.id,d.code]),[payment.id,'payment']])
  function normalize(v) {
    if(Array.isArray(v)) return v.map(normalize)
    if(v && typeof v==='object') return Object.fromEntries(Object.keys(v).sort().map(k=>[k,
      k==='at' && Number.isFinite(Date.parse(v[k]))?'timestamp':k==='invoice' && v[k]!=='00001'?'generated':normalize(v[k])]))
    if(typeof v==='string') for(const [uuid,label] of ids) v=v.replaceAll(uuid,label)
    return v
  }
  console.log('Contract', snapshots.length,createHash('sha256').update(JSON.stringify(normalize(snapshots))).digest('hex'))
}
