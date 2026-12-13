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
    const r=await fetch(root+'/portal/notices'+path,{method:path==='/muted'?'PUT':body?'POST':'GET',headers:{Cookie:cookie,
      'X-TrustBook-Session':'1','X-Portal-Year':'2026','Content-Type':'application/json'},body:JSON.stringify(body)})
    assert.equal(r.status,status,path)
    const data=await r.json()
    output.push([status,data])
    return data
  }
}
const maker=await login('nguoilap'),admin=await login('nguoiduyet')

await maker('/muted',{groups:[]})
const first=await maker('')
assert.deepEqual(Object.keys(first.groups),['service','books','access','vouchers'])
assert.ok(first.items.some(item=>item.group==='access'))
assert.ok(first.items.every(item=>typeof item.at==='string' && typeof item.unread==='boolean'))
await maker('/muted',{groups:['bad']},400)
assert.deepEqual(await maker('/muted',{groups:['books','access','access']}),{muted:['access','books']})
const muted=await maker('')
assert.ok(muted.items.every(item=>!muted.muted.includes(item.group)))
assert.deepEqual((await admin('')).muted,[])
await maker('/muted',{groups:[]})
assert.deepEqual(await maker('/read',{}),{read:true})
const last=await maker('')
assert.equal(last.unread,0)
assert.ok(last.items.every(item=>!item.unread))
console.log('Notices',output.length,createHash('sha256').update(JSON.stringify(last)).digest('hex'))
