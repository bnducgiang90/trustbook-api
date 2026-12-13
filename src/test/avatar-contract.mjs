import assert from 'node:assert/strict'
import { deflateSync, crc32 } from 'node:zlib'
const root='http://127.0.0.1:8081/api'
const password=process.env.PURCHASE_TEST_PASSWORD
assert.ok(password && process.env.E2E_MST==='9900000001')

async function login(username) {
  const res=await fetch(root+'/auth/login',{method:'POST',headers:{'Content-Type':'application/json','X-TrustBook-Session':'1'},
    body:JSON.stringify({username,password,mst:'9900000001',financialYear:2026})})
  assert.equal(res.status,200)
  const cookie=res.headers.get('set-cookie').split(';')[0]
  return {Cookie:cookie,'X-TrustBook-Session':'1'}
}
function uint(n) {
  const value=Buffer.alloc(4)
  value.writeUInt32BE(n)
  return value
}
function chunk(type,content) {
  const bytes=Buffer.concat([Buffer.from(type),content])
  return Buffer.concat([uint(content.length),bytes,uint(crc32(bytes))])
}
const png=Buffer.concat([Buffer.from('89504e470d0a1a0a','hex'),
  chunk('IHDR',Buffer.concat([uint(64),uint(64),Buffer.from([8,2,0,0,0])])),
  chunk('IDAT',deflateSync(Buffer.alloc(64*(1+64*3)))),chunk('IEND',Buffer.alloc(0))])
const headers=await login('test_user_5')
const url=root+'/account/avatar'
const old=await (await fetch(root+'/account/profile',{headers})).json()
assert.equal(old.username,'test_user_5')
assert.equal(old.avatar,null)
const form=new FormData()
form.append('file',new Blob([png],{type:'image/png'}),'fixture.png')
const put=await fetch(url,{method:'PUT',headers,body:form})
assert.equal(put.status,200)
const saved=await put.json()
try {
  assert.match(saved.avatar,/^\d+$/)
  const r=await fetch(url+'/'+old.uid,{headers})
  assert.equal(r.status,200)
  assert.equal(r.headers.get('content-type'),'image/png')
  assert.equal(r.headers.get('x-content-type-options'),'nosniff')
  assert.match(r.headers.get('cache-control'),/private/)
  const bytes=Buffer.from(await r.arrayBuffer())
  assert.equal(bytes.readUInt32BE(16),256)
  assert.equal(bytes.readUInt32BE(20),256)
} finally {
  const del=await fetch(url,{method:'DELETE',headers})
  assert.equal(del.status,200)
  assert.deepEqual(await del.json(),old)
}
assert.equal((await fetch(url+'/'+old.uid,{headers})).status,404)
console.log('PASS avatar 256x256, private cache, removal')
