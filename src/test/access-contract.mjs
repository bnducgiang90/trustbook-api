import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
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
    const r=await fetch(root+'/portal/access/'+path,{method:body?'POST':'GET',headers:{Cookie:cookie,
      'X-TrustBook-Session':'1','X-Portal-Year':'2026','Content-Type':'application/json'},body:JSON.stringify(body)})
    assert.equal(r.status,status,path)
    const data=await r.json()
    output.push([status,data])
    return data
  }
}
assert.equal(process.env.PGHOST,'127.0.0.1')
assert.equal(process.env.PGPORT,'56432')
assert.ok(['tb_round_b1','tb_round_b2','tb_real_b2'].includes(process.env.PGDATABASE))
const sql=q=>execFileSync('psql',['-XAtw','-v','ON_ERROR_STOP=1','-c',q],{encoding:'utf8'}).trim()
assert.equal(sql("select current_database()||':'||inet_server_port()"),process.env.PGDATABASE+':56432')
const maker=await login('nguoilap'),admin=await login('nguoiduyet')

await maker('history',undefined,403)
await admin('history')
await admin('leave',{},409)
await maker('transfer/code',{username:'nguoiduyet'},403)
await admin('transfer/code',{username:'unknown'},404)
await admin('transfer/code',{username:'nguoiduyet'},409)
const target={username:'nguoilap'}
await admin('transfer',{...target,code:'x'},400)
await admin('transfer',{...target,after:'leave',code:'111111'},409)
await admin('transfer',{...target,code:'111111'},400)
async function transfer(sender,username) {
  const request={username}
  const sent=await sender('transfer/code',request)
  assert.match(sent.sentTo,/^[a-z]\*\*\*@example\.invalid$/)
  const code=sql("select data->>'code' from commerce.mail_outbox where template='E22' and recipient like '%@example.invalid' order by created_at desc limit 1")
  assert.ok(/^\d{6}$/.test(code))
  await sender('transfer',{...request,code:code==='000000'?'000001':'000000'},400)
  assert.deepEqual(await sender('transfer',{...request,code}),{transferred:true,left:false})
}
await transfer(admin,'nguoilap')
await admin('history',undefined,403)
assert.equal((await maker('history')).length,2)
await transfer(maker,'nguoiduyet')
const history=await admin('history')
assert.equal(history.length,4)
assert.deepEqual(history.map(row=>row.action),['change','transfer','change','transfer'])
assert.ok(history.every(row=>typeof row.at==='string'))
console.log('PASS access',output.length,'including two transfers and restoration')
