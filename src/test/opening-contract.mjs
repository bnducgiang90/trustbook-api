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
    const r=await fetch(root+'/portal/opening'+path,{method:body?'POST':'GET',headers:{Cookie:cookie,
      'X-TrustBook-Session':'1','X-Portal-Year':'2026','Content-Type':'application/json'},body:JSON.stringify(body)})
    assert.equal(r.status,status,path)
    const data=await r.json()
    output.push([status,data])
    return data
  }
}
const maker=await login('nguoilap'),admin=await login('nguoiduyet')

const before=await admin('')
assert.equal(before.manager,true)
assert.equal(before.locked,false)
assert.equal(before.year,2025)
assert.equal((await maker('')).manager,false)
for(const tab of ['accounts','details','stock','assets']) {
  const fields=await maker('/'+tab+'/columns')
  assert.equal(fields.maxRows,5000)
  assert.ok(fields.columns.length)
  const report=await maker('/'+tab+'/export')
  assert.deepEqual(report.rows,tab==='accounts'?before.accounts.filter(a=>a.leaf).map(({account,name,debit,credit})=>({account,name,debit,credit})):before[tab])
  await maker('/'+tab+'/import',{rows:[]},400)
}
await maker('/unknown/columns',undefined,404)
await maker('/lock',{},403)
await maker('/unlock',{reason:'Kiểm tra'},403)
await admin('/unlock',{reason:'a'},400)
await admin('/unlock',{reason:'Kiểm tra'},409)
await admin('/lock',{},409)
const invalid=await maker('/accounts/import',{rows:[{account:'112',debit:1},{account:'abc',credit:-1},{account:'112',_line:7}]},422)
assert.equal(invalid.issues.at(-1).row,7)
await maker('/assets/import',{rows:[{code:'X',cost:1,depreciation:2}]},422)
await maker('/stock/import',{rows:[{code:'X',warehouse:'WH',quantity:1}]},422)
await maker('/details/import',{rows:[{account:'1121',code:'',debit:'bad'}]},422)
const valid={rows:[{account:'1121',debit:'1.250',credit:0}]}
assert.deepEqual(await maker('/accounts/import',{...valid,dryRun:true}),{added:0,updated:1,skipped:0,issues:[]})
assert.deepEqual(await admin(''),before)
await maker('/accounts/import',valid)
const after=await admin('')
assert.equal(Number(after.accounts.find(a=>a.account==='112').debit),1250)
await maker('/accounts/import',{rows:[{account:'1121',debit:1000,credit:0}]})
assert.deepEqual(await admin(''),before)
const ordered=JSON.stringify(output,(k,v)=>v && typeof v==='object' && !Array.isArray(v)?
  Object.fromEntries(Object.keys(v).sort().map(k=>[k,v[k]])):v)
console.log('Opening',output.length,createHash('sha256').update(ordered).digest('hex'))
