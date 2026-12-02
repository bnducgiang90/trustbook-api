// Run against the disposable local pilot with PURCHASE_TEST_PASSWORD set.
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'

const url = 'http://127.0.0.1:8081/api'
const period = '/purchases/9900000001/2026-11'
const password = process.env.PURCHASE_TEST_PASSWORD
assert.ok(password, 'Set PURCHASE_TEST_PASSWORD for the local fixture')

async function request(path, token, body, expected = 200) {
  const headers = { 'Content-Type': 'application/json' }
  if (token) headers.Authorization = 'Bearer ' + token
  const res = await fetch(url + path, {
    method: body ? 'POST' : 'GET', headers, body: body && JSON.stringify(body)
  })
  const data = await res.json()
  assert.equal(res.status, expected, path + ' ' + (data.message || res.status))
  return data
}
async function login(username) {
  return (await request('/auth/login', null, { username, password })).accessToken
}
const maker = await login('nguoilap')
const reviewer = await login('nguoiduyet')
const id = randomUUID()
const invoice = id.slice(0, 12)
const draft = {
  date: '2026-11-20', invoiceDate: '2026-11-19', supplier: 'NCC01', series: '1C26TAA', invoice,
  note: 'Nhập vật liệu theo hóa đơn',
  lines: [
    { sku: 'VT01', warehouse: 'K01', group: 'VL', account: '152', qty: 3, price: 120000, vat: 10 },
    { sku: 'VT02', warehouse: 'K01', group: 'VL', account: '152', qty: 2, price: 80000, vat: 8 }
  ]
}
function change(token, action, version, fields = {}, status = 200) {
  return request(period + '/' + id, token, { action, version, ...fields }, status)
}
async function snapshot() {
  const state = await request(period, maker)
  return {
    doc: state.docs.find(d => d.id === id), entries: state.entries.filter(e => e.id === id),
    stock: state.stock.filter(s => s.id === id)
  }
}

await request('/purchases/9999999999/2026-11', maker, null, 403)
await change(maker, 'SAVE', 0, { draft: { ...draft, date: '2026-10-01' } }, 400)
await change(maker, 'SAVE', 0, { draft })
await change(maker, 'SAVE', 0, { draft })
await change(maker, 'SUBMIT', 1)
await change(maker, 'APPROVE', 2, {}, 403)
await change(reviewer, 'RETURN', 2, { reason: 'Đối chiếu lại hóa đơn' })
await change(maker, 'SAVE', 1, { draft }, 409)
await change(maker, 'SUBMIT', 3)
await change(reviewer, 'APPROVE', 4)
const before = await snapshot()
assert.equal(before.doc.status, 'APPROVED')
assert.equal(before.entries.length + before.stock.length, 0)
await Promise.all([change(reviewer, 'POST', 5), change(reviewer, 'POST', 5)])
const posted = await snapshot()
assert.equal(posted.doc.status, 'POSTED')
assert.equal(posted.doc.history.filter(h => h.action === 'POST').length, 1)
assert.deepEqual(posted.entries.map(e => [e.debit,e.credit,e.amount]), [
  ['152','331',360000], ['1331','331',36000], ['152','331',160000], ['1331','331',12800]
])
assert.equal(posted.entries.reduce((s,e) => s + e.amount, 0), 568800)
assert.deepEqual(posted.stock.map(s => [s.sku,s.qty,s.amount]), [['VT01',3,360000], ['VT02',2,160000]])
const other = await request('/purchases/9900000002/2026-11', maker)
assert.ok(!other.docs.some(d => d.id === id))
assert.ok(!other.entries.some(d => d.id === id))
await request('/purchases/9900000002/2026-11/' + id, reviewer, { action: 'POST', version: 5 }, 404)
console.log(posted.doc.code + ' passed. Inventory 520000, VAT 48800, payable 568800 VND.')

