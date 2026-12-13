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
    const r=await fetch(root+'/core/'+path,{method:['/assignment','/period'].includes(path)?'PUT':body?'POST':'GET',headers:{Cookie:cookie,
      'X-TrustBook-Session':'1','X-Portal-Year':'2026','Content-Type':'application/json'},body:JSON.stringify(body)})
    assert.equal(r.status,status,path)
    const raw=await r.text();const data=raw?JSON.parse(raw):null
    output.push([status,data])
    return data
  }
}
const maker=await login('nguoilap'),admin=await login('nguoiduyet')

const id=process.env.TEST_REVIEW_ID
assert.match(id,/^da1afefd-dcaa-474d-850d-bbfa1889f04[1-9]$/)

const upsert='upsert-tax-doc'
const doc={requestId:id,loaiChungTu:'chungtughiso',
  nhatKyChung:{chungTu:{ngay:'13/11/2026',noiDung:'Thử chứng từ cũ'},thongTinKhachHang:{}},
  hachToanData:[{tkNo:'152',tkCo:'331',soTien:100}]}
await maker(upsert,{...doc,requestId:'ABC'},400)
const result={errorCode:'000',data:{hdr_id:id,state:'pending'}}
assert.deepEqual(await maker(upsert,doc),result)
assert.deepEqual(await maker(upsert,doc),result)
await admin(upsert,doc,409)
await maker(upsert,{...doc,hachToanData:[]},400)
console.log('PASS legacy voucher',output.length)
