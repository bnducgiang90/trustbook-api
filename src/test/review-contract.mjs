import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
const root='http://127.0.0.1:8081/api'
const password=process.env.PURCHASE_TEST_PASSWORD
assert.ok(password && process.env.E2E_MST==='9900000001')
const output=[]
async function login(username) {
  const res=await fetch(root+'/auth/login',{method:'POST',headers:{'Content-Type':'application/json','X-TrustBook-Session':'1'},
    body:JSON.stringify({username,password,mst:'9900000001',financialYear:2026})})
  assert.equal(res.status,200)
  const cookie=res.headers.get('set-cookie').split(';')[0]
  return async (path,body,status=200) => {
    const r=await fetch(root+'/portal/voucher-reviews'+path,{method:['/assignment','/period'].includes(path)?'PUT':body?'POST':'GET',headers:{Cookie:cookie,
      'X-TrustBook-Session':'1','X-Portal-Year':'2026','Content-Type':'application/json'},body:JSON.stringify(body)})
    assert.equal(r.status,status,path)
    const raw=await r.text();const data=raw?JSON.parse(raw):null
    output.push([status,data])
    return data
  }
}
const maker=await login('nguoilap'),admin=await login('nguoiduyet')

const id=process.env.TEST_REVIEW_ID
assert.match(id,/^da1afefd-dcaa-474d-850d-bbfa1889f04[1-9]$/)
const day='2026-11-13', kind='chungtughiso'
const payload={currency:'VND',entries:[{debit:'152',credit:'331',amount:'123456'}]}
const doc={id,day,kind,title:'Kiểm thử duyệt',payload}
const path='/'+id
await maker('/assignment',{username:'nguoilap'},403)
await admin('/assignment',{username:'unknown'},400)
await admin('/assignment',{username:'nguoilap',reviewer:false,signer:true},400)
await admin('/assignment',{username:'nguoilap',reviewer:false,signer:false})
await maker('/period',{month:'2026-11-01',open:true},403)
await admin('/period',{month:'2026-11-02',open:true},400)
await admin('/period',{month:'2026-11-01',open:true})
await maker('',{...doc,payload:{entries:[]}},400)
await maker('',{...doc,payload:{entries:[{debit:'99999',credit:'331',amount:'1'}]}},400)
const first=await maker('',doc)
assert.deepEqual(first,{id,state:'pending',version:1,header_id:null})
assert.deepEqual(await maker('',doc),first)
await maker('',{...doc,title:'Khác'},409)
await admin('',doc,409)
await maker(path,{action:'approve',version:1},403)
await admin(path,{action:'approve',version:0},409)
await admin(path,{action:'return',version:1,reason:''},400)
assert.deepEqual(await admin(path,{action:'return',version:1,reason:'Kiểm tra'}),{state:'returned',version:2})
assert.equal((await maker('',doc)).version,3)
const row=(await admin('')).find(v=>v.id===id)
assert.equal(row.may_review,true)
assert.deepEqual(JSON.parse(row.body),payload)
assert.equal(JSON.parse(row.history).length,3)
assert.deepEqual(await admin(path,{action:'approve',version:3}),{state:'approved',version:4})
assert.deepEqual(await admin(path,{action:'post',version:4}),{state:'posted',version:5})
const retry=await admin(path,{action:'post',version:4})
assert.equal(retry.state,'posted')
assert.ok(retry.header_id)
const own=(await maker('')).find(v=>v.id===id)
assert.equal(own.header_id,retry.header_id)
assert.equal(own.mine,true)
console.log('PASS review',output.length,'requests, submit → return → approve → post → retry')
