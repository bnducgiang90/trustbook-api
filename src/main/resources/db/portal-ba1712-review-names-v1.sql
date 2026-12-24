-- FINAL / TASK-REVIEW-NAMES: the review list adds submitted_by_name, history[].actorName and
-- history[].reopenedByName. Copied from portal-ba1712-b4r3-v1.sql with those additions only; every existing
-- key stays. Signature, and therefore grants, are unchanged.
BEGIN;

CREATE OR REPLACE PROCEDURE portal_v2.review_queue_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    args jsonb := p_params::jsonb;
    v_mst text := args->>'mst';
    actor text := args->>'uid';
    v_names jsonb;
BEGIN
    -- Display names of the people of this unit only; anyone else, or a deleted user, has no name.
    SELECT coalesce(jsonb_object_agg(u.u_id, coalesce(nullif(btrim(u.fullname), ''), u.username)), '{}') INTO v_names
    FROM public.k_users u
    WHERE EXISTS (SELECT 1 FROM purchase.member pm WHERE pm.mst = v_mst AND pm.uid = u.u_id)
       OR EXISTS (SELECT 1 FROM portal_v2.unit_access ua WHERE ua.mst = v_mst AND ua.user_id = u.u_id)
       OR EXISTS (SELECT 1 FROM public.k_orgs o WHERE o.u_id = u.org_u_id AND o.tax_code = v_mst);
    OPEN p_result FOR
    SELECT v.id, v.day, v.kind, v.title, v.state, v.version, v.header_id,
           coalesce(v.voucher_number, h.kyhieu_ct) AS voucher_number,
           coalesce(v.stt_gs, h.stt_gs) AS stt_gs,
           v.payload::text AS body,
           (SELECT coalesce(jsonb_agg(e.event || jsonb_build_object('actorName', v_names->>(e.event->>'actor'))
                       || CASE WHEN e.event->>'action' = 'reopen'
                               THEN jsonb_build_object('reopenedByName', v_names->>(e.event->>'reopenedBy'))
                               ELSE '{}'::jsonb END ORDER BY e.n), '[]'::jsonb)
            FROM jsonb_array_elements(v.history) WITH ORDINALITY e(event, n))::text AS history,
           v_names->>(SELECT e.event->>'actor' FROM jsonb_array_elements(v.history) WITH ORDINALITY e(event, n)
                      WHERE e.event->>'action' IN ('submit', 'resubmit') ORDER BY e.n DESC LIMIT 1) AS submitted_by_name,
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
