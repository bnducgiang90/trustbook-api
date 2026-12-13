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
    const r=await fetch(root+'/account/'+path,{method:path==='sessions/end'?'POST':body?'PUT':'GET',headers:{Cookie:cookie,
      'X-TrustBook-Session':'1','X-Portal-Year':'2026','Content-Type':'application/json'},body:JSON.stringify(body)})
    assert.equal(r.status,status,path)
    const data=status===200?await r.json():null
    output.push([status,data])
    return data
  }
}

const user=await login('test_user_5')
const old=await user('profile')
assert.equal(old.username,'test_user_5')
await user('profile',{fullName:'A'},400)
await user('profile',{fullName:'Test',phone:'123'},400)
const input={fullName:'Thử   hồ sơ',phone:'0900 000.000',address:' Test ',title:' Kế toán ',uid:'pilot-2'}
const saved=await user('profile',input)
assert.deepEqual(saved,{...old,fullName:'Thử hồ sơ',phone:'0900000000',address:'Test',title:'Kế toán'})
assert.deepEqual(await user('profile',old),old)
await user('avatar/'+old.uid,undefined,404)
await new Promise(resolve=>setTimeout(resolve,1100))
assert.deepEqual(await user('sessions/end',{}),{ended:true})
await user('profile',undefined,401)
const fresh=await login('test_user_5')
assert.deepEqual(await fresh('profile'),old)
console.log('PASS profile and sessions',output.length)
