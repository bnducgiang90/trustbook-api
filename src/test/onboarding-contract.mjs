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
    const r=await fetch(root+'/portal/onboarding'+path,{method:body?'POST':'GET',headers:{Cookie:cookie,
      'X-TrustBook-Session':'1','X-Portal-Year':'2026','Content-Type':'application/json'},body:JSON.stringify(body)})
    assert.equal(r.status,status,path)
    const data=await r.json()
    output.push([status,data])
    return data
  }
}
const maker=await login('nguoilap'),admin=await login('nguoiduyet')

const initial=await admin('')
assert.equal(initial.manager,true)
assert.equal(initial.accounts,5)
assert.equal(initial.canSeed,false)
assert.equal((await maker('')).manager,false)
await maker('/seed-catalog',{},403)
await admin('/seed-catalog',{},409)
await admin('/steps/unknown',{},400)
for(const step of ['balances','partners','voucher','invite','hidden']) {
  const saved=await maker('/steps/'+step,{})
  assert.equal(step==='hidden'?saved.hidden:saved.steps[step],true)
  assert.deepEqual(await maker('/steps/'+step,{}),saved)
}
const final=await admin('')
console.log('Onboarding',output.length,createHash('sha256').update(JSON.stringify(final)).digest('hex'))
