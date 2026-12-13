-- Read from a separate connection after purchase-workflow.mjs and purchase-browser.cjs.
-- Compare generated IDs by receipt number and the actual header foreign keys.
with docs as (
 select r.mst,r.number,r.status,r.version,r.header_id,r.body,
   (select string_agg(e->>'action'||'/'||(e->>'actor'),',' order by i)
    from jsonb_array_elements(history) with ordinality h(e,i)) as audit,
   (select sum(amount) from purchase.payment where receipt=r.id) as paid
 from purchase.receipt r where r.mst='9900000001' and r.month='2026-11-01'
), accounts as (
 select mst,hdr_id,sum(so_tien) filter(where tk_co='331') payable,
        sum(so_tien) filter(where tk_no='1331') vat
 from tblchungtu_dtl_hachtoan group by mst,hdr_id
), stock as (
 select mst,hdr_id,sum(soluong) qty,sum(thanh_tien) net from tblgiaodich_vattu group by mst,hdr_id
), ledger as (
 select mst,hdr_id,sum(so_tien_no) dr,sum(so_tien_co) cr from tblgiaodich_taikhoan group by mst,hdr_id
)
select d.number,d.status,d.version,d.header_id,h.kyhieu_ct,h.stt_gs,d.audit,a.payable,a.vat,s.qty,s.net,
       coalesce(d.paid,0) paid,a.payable-coalesce(d.paid,0) balance,l.dr,l.cr,
       (select sum(tongtien) from tblchungtu_dtl_hoadon i where i.mst=d.mst and i.hdr_id=d.header_id) gross
from docs d left join tblchungtu_hdr h on h.mst=d.mst and h.id=d.header_id
left join accounts a on a.mst=d.mst and a.hdr_id=d.header_id
left join stock s on s.mst=d.mst and s.hdr_id=d.header_id
left join ledger l on l.mst=d.mst and l.hdr_id=d.header_id
order by d.number;
select p.header_id,p.day,p.amount,d.tk_no,d.tk_co,d.so_tien,
       (select sum(so_tien_no)-sum(so_tien_co) from tblgiaodich_taikhoan l
         where l.mst=d.mst and l.hdr_id=p.header_id) difference
from purchase.payment p join purchase.receipt r on r.id=p.receipt
join tblchungtu_dtl_hachtoan d on d.hdr_id=p.header_id and d.mst=r.mst order by p.header_id;
