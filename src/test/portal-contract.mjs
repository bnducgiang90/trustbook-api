import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'

const views = ('dashboard units partners assets warehouses items stock documents entries invoices ledger balance vat ' +
  'rates reconciliation performance income cashflow openingcheck trial debts inbox unlisted inventory assetmoves ' +
  'allocations banks contacts payment_methods currencies').split(' ')
const api = 'http://127.0.0.1:8081/api'
const password = process.env.PURCHASE_TEST_PASSWORD
assert.ok(password && process.env.E2E_MST==='9900000001')
const auth = await fetch(api+'/auth/login',{method:'POST',headers:{'Content-Type':'application/json','X-TrustBook-Session':'1'},
  body:JSON.stringify({username:'nguoilap',password,financialYear:2026,mst:'9900000001'})})
assert.equal(auth.status,200)
const headers = {Cookie:auth.headers.get('set-cookie').split(';')[0],'X-TrustBook-Session':'1','X-Portal-Year':'2026'}
const digest = createHash('sha256')
let count = 0
function canonical(value) {
  if (Array.isArray(value)) return value.map(canonical)
  return value && typeof value==='object' ? Object.fromEntries(Object.keys(value).sort().map(k=>[k,canonical(value[k])])) : value
}
async function check(route,status=200,extra={}) {
  const r = await fetch(api+'/portal/'+route,{headers:{...headers,...extra}})
  assert.equal(r.status,status,route)
  const body = status===200 ? await r.json() : null
  digest.update(JSON.stringify([route,r.status,r.headers.get('content-type'),canonical(body)]))
  count++
  return body
}
for(const view of views) {
  const q = view+'?from=2026-11-01&to=2026-11-30'
  const first = await check(q+'&size=500')
  assert.equal(first.mst,'9900000001')
  assert.equal(first.rows.length,first.total,view)
  const second = await check(q+'&page=2&size=1')
  assert.equal(first.total,second.total)
  assert.deepEqual(second.rows,first.rows.slice(1,2))
}
await check('access/workload?month=2026-11')
await check('documents?search=PN-3')
await check('ledger?ref=152')
await check('entries?ref=PN2')
await check('documents?ref=PN2')
await check('documents?size=501',400)
await check('documents?page=0',400)
await check('documents?from=2026-11-30&to=2026-11-01',400)
await check('missing',404)
await check('documents',403,{'X-Portal-Unit':'9900000002'})
console.log('Portal',count,digest.digest('hex'))
