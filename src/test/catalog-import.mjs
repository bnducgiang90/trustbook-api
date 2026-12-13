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


const id=process.env.TEST_CATALOG_CODE
assert.match(id,/^LAB[0-9]{3}$/)
for (const cat of ['accounts','account-details','customers','suppliers','warehouses','materials','assets']) {
  const col=await admin(cat+'/columns')
  assert.equal(col.key,cat)
  assert.ok(col.columns.length)
  const exported=await admin(cat+'/export')
  assert.deepEqual(exported.columns,col.columns)
  await admin(cat+'/import',{rows:[]},400)
  const failed=await admin(cat+'/import',{rows:[{}]},422)
  assert.ok(failed.issues.length && !failed.written)
}
const path='customers/import'
const row={id,ten_congty:'Công ty thử',mst_kh_ncc:'9900000001'}
assert.equal((await maker(path,{rows:[row],dryRun:true})).written,false)
assert.equal((await maker(path,{rows:[row,row]},422)).issues.at(-1).row,3)
assert.equal((await maker(path,{rows:[row]})).added,1)
assert.equal((await maker(path,{rows:[row]})).skipped,1)
assert.equal((await maker(path,{rows:[{id,ten_congty:'Đổi tên'}],mode:'update'})).updated,1)
const updated=(await maker('customers/export')).rows.find(r=>r.id===id)
assert.equal(updated.ten_congty,'Đổi tên')
assert.equal(updated.mst_kh_ncc,row.mst_kh_ncc)
await maker('copy',{from:'9900007001',group:'accounts'},403)
await admin('copy',{from:'9900000001',group:'partners'},400)
await admin('copy',{from:'9900007001',group:'missing'},400)
assert.deepEqual(await admin('copy',{from:'9900007001',group:'partners'}),{customers:0,suppliers:0})
console.log('PASS catalog import',output.length)
