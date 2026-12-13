import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'

const api = 'http://127.0.0.1:8081/api'
const password=process.env.PURCHASE_TEST_PASSWORD
const mst=process.env.TEST_NEW_MST
assert.ok(password && process.env.E2E_MST==='9900000001' && /^9900007[0-9]{3}$/.test(mst))
const responses=[]
async function login(username) {
  const r=await fetch(api+'/auth/login',{method:'POST',headers:{'Content-Type':'application/json','X-TrustBook-Session':'1'},
    body:JSON.stringify({username,password,financialYear:2026,mst:'9900000001'})})
  assert.equal(r.status,200)
  const cookie=r.headers.get('set-cookie').split(';')[0]
  return async (method,path,data,expected=200,unit) => {
    const res=await fetch(api+'/portal/access/'+path,{method,headers:{Cookie:cookie,'Content-Type':'application/json',
      'X-TrustBook-Session':'1',...(unit?{'X-Portal-Unit':unit,'X-Portal-Year':'2026'}:{})},body:JSON.stringify(data)})
    assert.equal(res.status,expected,method+' '+path)
    const raw=await res.text()
    responses.push([res.status,raw.replaceAll(mst,'MST')])
    return raw?JSON.parse(raw):null
  }
}
const admin=await login('nguoiduyet'),maker=await login('nguoilap')
const unit={mst,name:'Đơn vị thử',email:mst+'@example.invalid',year:2026}
await maker('POST','units',unit,409)
await admin('POST','units',{...unit,year:1800},400)
await admin('POST','units',unit)
await admin('POST','units',unit,409)
await admin('PUT','profile',{mode:'enterprise'},200,mst)
await admin('PUT','profile',{mode:'bad'},400,mst)
const grant={username:'nguoilap',role:'accountant'}
await admin('PUT','people',{...grant,username:'nguoiduyet'},409,mst)
await admin('PUT','people',{...grant,username:'not-found'},404,mst)
await admin('PUT','people',grant,200,mst)
await admin('PUT','people',grant,200,mst)
await maker('PUT','profile',{mode:'sme'},403,mst)
await maker('PUT','people',{username:'nguoiduyet',role:'accountant'},403,mst)
await admin('PUT','people',{...grant,role:'manager'},200,mst)
await admin('DELETE','people?username=nguoilap',undefined,200,mst)
const denied=await maker('GET','people',undefined,403,mst)
assert.equal(denied.code,'unit_access_revoked')
assert.ok(responses.filter(([s])=>s===200).every(([,body])=>body===''))
console.log('Units',responses.length,createHash('sha256').update(JSON.stringify(responses)).digest('hex'))

// Keep the raw fingerprint. The JVM may iterate keys in a different order across runs.
const normalized=responses.map(([status,raw])=>[status,raw ? JSON.parse(raw) : null])
const sorted=JSON.stringify(normalized,(_,value)=>value && typeof value==='object' && !Array.isArray(value)
  ? Object.fromEntries(Object.keys(value).sort().map(key=>[key,value[key]])) : value)
console.log('Units canonical',createHash('sha256').update(sorted).digest('hex'))
