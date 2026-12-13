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
    const r=await fetch(root+'/dm/'+path,{method:body?'POST':'GET',headers:{Cookie:cookie,
      'X-TrustBook-Session':'1','X-Portal-Year':'2026','Content-Type':'application/json'},body:JSON.stringify(body)})
    assert.equal(r.status,status,path)
    const data=await r.json()
    output.push([status,data])
    return data
  }
}
const maker=await login('nguoilap'),admin=await login('nguoiduyet')

const path='accounts/template-new'
assert.equal((await maker(path)).canAdd,false)
assert.equal((await admin(path)).canAdd,true)
await maker(path,{codes:['111']},403)
await maker('accounts/import',{mode:'add',rows:[],dryRun:true},403)
for (const cat of ['accounts','assets']) {
  await admin(cat+'/columns')
  await admin(cat+'/export')
}
await admin('copy-sources')
await admin('invalid/columns',undefined,404)
console.log('Catalog',output.length,createHash('sha256').update(JSON.stringify(output)).digest('hex'))

// Keep the raw digest above and separate object-key order from array order and type changes.
function canonical(value) {
  if (Array.isArray(value)) return value.map(canonical)
  if (value && typeof value === 'object') {
    return Object.fromEntries(Object.keys(value).sort().map(key => [key, canonical(value[key])]))
  }
  return value
}
console.log('Catalog canonical',createHash('sha256').update(JSON.stringify(canonical(output))).digest('hex'))
if (process.env.TEST_CATALOG_COMPARE === '1') {
  for (const [index,item] of output.entries()) console.log(index,createHash('sha256')
    .update(JSON.stringify(canonical(item))).digest('hex').slice(0,16))
}
