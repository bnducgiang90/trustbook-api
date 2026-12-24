-- Rollback of portal-ba1712-review-names-v1.sql: the procedure as in portal-ba1712-b4r3-v1.sql.
BEGIN;

CREATE OR REPLACE PROCEDURE portal_v2.review_queue_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    args jsonb := p_params::jsonb;
    v_mst text := args->>'mst';
    actor text := args->>'uid';
BEGIN
    OPEN p_result FOR
    SELECT v.id, v.day, v.kind, v.title, v.state, v.version, v.header_id,
           coalesce(v.voucher_number, h.kyhieu_ct) AS voucher_number,
           coalesce(v.stt_gs, h.stt_gs) AS stt_gs,
           v.payload::text AS body, v.history::text AS history,
           v.signing_required, v.signed_by, v.approved_by,
           (SELECT coalesce(nullif(btrim(u.fullname), ''), u.username)
            FROM public.k_users u WHERE u.u_id = v.approved_by LIMIT 1) AS approved_by_name,
           EXISTS (SELECT 1 FROM portal_v2.voucher_signer s WHERE s.mst = v.mst AND s.uid = m.uid)
               AND v.approved_by <> m.uid AND v.author <> m.uid AS may_sign,
           v.author = m.uid AS mine,
           m.reviewer AND v.author <> m.uid AS may_review,
           EXISTS (SELECT 1 FROM portal_v2.unit_permission up
                   WHERE up.mst = v.mst AND up.user_id = m.uid AND up.permission = 'voucher.reopen')
               AND v.author <> m.uid AS may_reopen,
           portal_v2.invoice_status(v.mst, v.header_id) AS invoice_status,
           CASE WHEN v.header_id IS NULL THEN '[]'::jsonb ELSE portal_v2.invoice_lines(v.mst, v.header_id) END AS invoice_lines
    FROM portal_v2.voucher_review v
    JOIN purchase.member m USING(mst)
    LEFT JOIN public.tblchungtu_hdr h ON h.mst = v.mst AND h.id = v.header_id
    WHERE m.mst = v_mst AND m.uid = actor AND (m.reviewer OR v.author = m.uid)
      AND extract(year FROM v.day) = (args->>'year')::int
    ORDER BY v.day DESC, v.id;
END $$;

COMMIT;
