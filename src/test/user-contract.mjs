import assert from 'node:assert/strict'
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
    const r=await fetch(root+path,{method:body?'POST':'GET',headers:{Cookie:cookie,
      'X-TrustBook-Session':'1','Content-Type':'application/json'},body:JSON.stringify(body)})
    assert.equal(r.status,status,path)
    const data=await r.text()
    output.push([status,data])
    return data
  }
}
const maker=await login('nguoilap'),admin=await login('nguoiduyet')

const create='/portal/access/users',register='/auth/register'
const input={username:'test_user_5',password,email:'test5@example.invalid',name:'Người thử'}
await maker(create,input,409)
await admin(create,{...input,password:'abc'},400)
assert.equal(await admin(create,input),'')
await admin(create,input,409)
const other={...input,username:'test_user_2',email:'test2@example.invalid',fullname:'Tên thử'}
await admin(register,other,400)
Object.assign(other,{org_id:1,org_u_id:'00000000-0000-4000-8000-000000000001'})
assert.equal(await admin(register,other,201),'User registered successfully')
await admin(register,other,409)
await login(input.username)
await login(other.username)
console.log('PASS user creation',output.length,'responses and two logins')
