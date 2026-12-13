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
    const r=await fetch(root+'/portal/'+path,{method:body?'POST':'GET',headers:{Cookie:cookie,
      'X-TrustBook-Session':'1','X-Portal-Year':'2026','Content-Type':'application/json'},body:JSON.stringify(body)})
    assert.equal(r.status,status,path)
    const data=await r.json()
    output.push([status,data])
    return data
  }
}
const maker=await login('nguoilap'),admin=await login('nguoiduyet')
const month='2026-11-20'
const before=await admin('periods?year=2026')
assert.equal(before.manager,true)
assert.equal(before.months[10].locked_at,null)
assert.equal(before.months.length,12)
assert.equal((await maker('periods')).manager,false)
await maker('periods/lock',{month},403)
await admin('periods?year=2101',undefined,400)
await admin('periods/lock',{month:'2099-01-01'},400)
await admin('periods/lock',{},400)
const locks=await Promise.all([admin('periods/lock',{month}),admin('periods/lock',{month})])
assert.deepEqual(locks,[{month:'2026-11-01',locked:true},{month:'2026-11-01',locked:true}])
const locked=await admin('periods')
assert.equal(locked.log.length,before.log.length+1)
assert.equal(locked.log[0].action,'lock')
assert.equal(typeof locked.log[0].at,'string')
assert.equal(typeof locked.months[10].locked_at,'string')
await admin('periods/unlock',{month,reason:'a'},400)
assert.equal((await admin('periods/unlock',{month,reason:'Đối chiếu'})).locked,false)
await admin('periods/unlock',{month,reason:'Đối chiếu'},409)
const after=await admin('periods')
assert.equal(after.log.length,before.log.length+2)
assert.equal(after.months[10].locked_at,null)
const history=await maker('vouchers/PN2/history')
assert.equal(history.versions.at(-1).state.header.id,'PN2')
assert.equal(history.versions.at(-1).current,true)
await maker('vouchers/unknown/history',undefined,404)
function norm(v) {
  if(Array.isArray(v)) return v.map(norm)
  if(!v || typeof v!=='object') return v
  return Object.fromEntries(Object.keys(v).sort().map(k=>[k,['at','locked_at'].includes(k)&&v[k]?
    v[k].replace(/[0-9]/g,'0').replace(/\.0+/,'.0'):norm(v[k])]))
}
for(const [,data] of output) if(data.log) data.log=data.log.slice(0,data===after?2:data===locked?1:0)
console.log('Periods',output.length,createHash('sha256').update(JSON.stringify(norm(output))).digest('hex'))
