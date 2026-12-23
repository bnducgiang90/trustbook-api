-- Privileges for the application role (BA spec G22, G23). Run as the database owner after every migration:
--   psql -v ON_ERROR_STOP=1 -v app_role=trustbook_app -f grants.sql
-- Grants cover the tables that exist when this runs, so a new table needs this script again.
BEGIN;

GRANT USAGE ON SCHEMA public, portal_v2, purchase, commerce TO :"app_role";

-- Application schemas: the application owns the rows; append-only tables are narrowed below.
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA portal_v2, purchase, commerce TO :"app_role";
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA portal_v2, purchase, commerce TO :"app_role";

-- Evidence tables: insert and read only.
REVOKE UPDATE, DELETE ON commerce.ops_log, commerce.invoice_amendment, commerce.handover,
  commerce.payment_file, commerce.payment_entry_file, commerce.invoice_file, portal_v2.access_log FROM :"app_role";
REVOKE UPDATE, DELETE ON portal_v2.year_log FROM :"app_role";
-- Money records change state but are never deleted by the application.
REVOKE DELETE ON commerce.receipt, commerce.payment_entry, commerce.payment_claim, commerce.refund,
  commerce.bank_account FROM :"app_role";
-- Product v4: lock logs and voucher history are evidence; a trial row is how one MST and one email get one trial.
REVOKE UPDATE, DELETE ON portal_v2.period_log, portal_v2.opening_log, portal_v2.voucher_history FROM :"app_role";
REVOKE DELETE ON commerce.trial FROM :"app_role";
REVOKE UPDATE, DELETE ON portal_v2.voucher_number_registry FROM :"app_role";
REVOKE DELETE ON portal_v2.voucher_counter FROM :"app_role";
-- Voucher entry: the kind catalog is fixed by migration, a unit setting is changed but never removed.
REVOKE INSERT, UPDATE, DELETE ON portal_v2.voucher_kind FROM :"app_role";
REVOKE DELETE ON portal_v2.voucher_setting FROM :"app_role";
GRANT EXECUTE ON FUNCTION portal_v2.voucher_kind_code(text), portal_v2.next_voucher_number(text,integer,text,text,text), portal_v2.next_book_stt(text,integer) TO :"app_role";
GRANT EXECUTE ON FUNCTION portal_v2.account_detail_source(text, text),
    portal_v2.upsert_partner_bank_account(text, text, text, text, boolean) TO :"app_role";
GRANT EXECUTE ON PROCEDURE portal_v2.partner_profile_sync_v1(text, refcursor) TO :"app_role";
GRANT EXECUTE ON FUNCTION portal_v2.account_detail_valid(text,text,text), portal_v2.check_account_details(text,jsonb),
    portal_v2.check_account_details(text,jsonb,boolean),
    portal_v2.assert_number_scope(text,text,text,text,integer), portal_v2.fail(text,text,text,text,integer,text,text),
    portal_v2.rows_of(jsonb,text), portal_v2.unit_setting(text), portal_v2.tax_type_code(text),
    portal_v2.invoice_blank(jsonb), portal_v2.invoice_lines(text,text), portal_v2.invoice_status(text,text),
    portal_v2.payload_invoice_status(jsonb,boolean), portal_v2.inventory_rows(text,date,date),
    portal_v2.stock_warnings(text,date,jsonb), portal_v2.stock_detail_warnings(text,jsonb),
    portal_v2.non_deductible_tax(jsonb), portal_v2.has_non_deductible(jsonb), portal_v2.check_deduction(jsonb,integer),
    portal_v2.draft_kind(jsonb), portal_v2.draft_amount(jsonb), portal_v2.voucher_rows(text,text,date,date) TO :"app_role";
GRANT EXECUTE ON PROCEDURE portal_v2.voucher_list_v1(text,refcursor), portal_v2.voucher_counts_v1(text,refcursor),
    portal_v2.voucher_kinds_v1(text,refcursor), portal_v2.taxable_goods_v1(text,refcursor),
    portal_v2.voucher_setting_get_v1(text,refcursor), portal_v2.voucher_setting_save_v1(text,refcursor),
    portal_v2.employee_search_v1(text,refcursor), portal_v2.employee_save_v1(text,refcursor),
    portal_v2.review_invoice_v1(text,refcursor) TO :"app_role";

-- Legacy accounting schema: read everything, write only what the portal and posting procedures need.
GRANT SELECT ON ALL TABLES IN SCHEMA public TO :"app_role";
GRANT INSERT, UPDATE ON public.k_orgs, public.k_users, public.tbldmnamtaichinh, public.tblchungtu_hdr,
  public.tblchungtu_dtl_hachtoan, public.tblchungtu_dtl_nhapvattu, public.tblchungtu_dtl_hoadon,
  public.tblgiaodich_taikhoan, public.tblgiaodich_vattu TO :"app_role";
-- Vouchers in a foreign currency also write the foreign currency book.
GRANT INSERT ON public.tblgiaodich_ngoaite TO :"app_role";
-- Employee catalog for account 141, and the issue details of a sales invoice filled in after posting. No money column.
GRANT INSERT, UPDATE ON public.tbldmcanbo_141 TO :"app_role";
GRANT UPDATE (mau_hoadon, kyhieu_hoadon, so_hoadon, ngay_hoadon, trang_thai_phat_hanh, nguon_cap_nhat, ma_tra_cuu,
  nguoi_cap_nhat, thoi_gian_cap_nhat) ON public.tblchungtu_dtl_hoadon_banra TO :"app_role";
GRANT INSERT ON public.tblchungtu_dtl_xuatvattu, public.tblchungtu_dtl_hoadon_banra, public.tblchungtu_dtl_tangtaisan,
  public.tblchungtu_dtl_giamtaisan, public.tblchungtu_dtl_khaohao TO :"app_role";
-- Applying a cost run rewrites the price and value of issue lines, and nothing else on them (portal_v2.cost_apply_v1).
GRANT UPDATE (don_gia, thanh_tien) ON public.tblchungtu_dtl_xuatvattu TO :"app_role";
GRANT USAGE ON SEQUENCE public.k_orgs_id_seq1, public.k_users_id_seq1 TO :"app_role";
-- Catalog screens write through sp_cate_upsert and sp_cate_update_status, which run with the caller's rights.
GRANT INSERT, UPDATE ON public.tbldmtaisan, public.tbldmchiphi_tratruoc,
  public.tbldmvattu_hanghoa, public.tbldmkhohang, public.tbldmnhomhang, public.tbldmtaikhoan, public.tbldmtaikhoan_chitiet TO :"app_role";
GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA public TO :"app_role";

GRANT EXECUTE ON PROCEDURE purchase.assignments_v1(text,refcursor), purchase.workspace_v1(text,refcursor),
    purchase.change_v1(text,refcursor), purchase.pay_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE portal_v2.read_view_v1(text,refcursor), portal_v2.workload_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE portal_v2.work_list_v1(text,refcursor), portal_v2.work_save_v1(text,refcursor),
    portal_v2.work_remove_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE portal_v2.units_v1(text,refcursor),
    portal_v2.people_v1(text,refcursor),
    portal_v2.periods_v1(text,refcursor),
    portal_v2.invoice_draft_v1(text,refcursor),
    portal_v2.share_create_v1(text,refcursor),
    portal_v2.share_list_v1(text,refcursor),
    portal_v2.share_read_v1(text,refcursor),
    portal_v2.share_revoke_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE portal_v2.access_unit_v1(text,refcursor), portal_v2.access_year_v1(text,refcursor),
    portal_v2.access_purchase_v1(text,refcursor), portal_v2.access_book_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE portal_v2.connection_list_v1(text,refcursor), portal_v2.connection_create_v1(text,refcursor),
    portal_v2.connection_revoke_v1(text,refcursor), portal_v2.connection_lock_v1(text,refcursor),
    portal_v2.invoice_receive_v1(text,refcursor), portal_v2.connection_count_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE portal_v2.unit_create_v1(text,refcursor), portal_v2.unit_profile_v1(text,refcursor),
    portal_v2.unit_role_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE portal_v2.user_create_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE portal_v2.period_months_v1(text,refcursor), portal_v2.period_log_v1(text,refcursor),
    portal_v2.period_change_v1(text,refcursor), portal_v2.voucher_history_v1(text,refcursor) TO :"app_role";

COMMIT;

GRANT EXECUTE ON PROCEDURE portal_v2.notice_list_v1(text,refcursor), portal_v2.notice_read_v1(text,refcursor),
    portal_v2.notice_mute_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE portal_v2.onboarding_state_v1(text,refcursor), portal_v2.onboarding_mark_v1(text,refcursor),
    portal_v2.onboarding_seed_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE portal_v2.review_queue_v1(text,refcursor),
    portal_v2.review_assign_v1(text,refcursor),
    portal_v2.review_period_v1(text,refcursor),
    portal_v2.review_enabled_v1(text,refcursor),
    portal_v2.review_decide_v1(text,refcursor),
    portal_v2.review_submit_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE portal_v2.chart_access_v1(text,refcursor), portal_v2.asset_taken_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE portal_v2.membership_scope_v1(text,refcursor),
    portal_v2.membership_history_v1(text,refcursor),
    portal_v2.membership_issue_v1(text,refcursor),
    portal_v2.membership_attempt_v1(text,refcursor),
    portal_v2.membership_leave_v1(text,refcursor),
    portal_v2.membership_transfer_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE portal_v2.account_profile_v1(text,refcursor),
    portal_v2.account_update_v1(text,refcursor),
    portal_v2.account_picture_v1(text,refcursor),
    portal_v2.account_avatar_v1(text,refcursor),
    portal_v2.account_revoked_v1(text,refcursor),
    portal_v2.account_end_v1(text,refcursor),
    portal_v2.account_attempt_v1(text,refcursor),
    portal_v2.account_change_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE portal_v2.opening_state_v1(text,refcursor),
    portal_v2.opening_rows_v1(text,refcursor),
    portal_v2.opening_counts_v1(text,refcursor),
    portal_v2.opening_rollup_v1(text,refcursor),
    portal_v2.opening_save_v1(text,refcursor),
    portal_v2.opening_change_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE portal_v2.catalog_export_v1(text,refcursor),
    portal_v2.catalog_existing_v1(text,refcursor),
    portal_v2.catalog_references_v1(text,refcursor),
    portal_v2.catalog_write_v1(text,refcursor),
    portal_v2.catalog_sources_v1(text,refcursor),
    portal_v2.catalog_copy_v1(text,refcursor),
    portal_v2.catalog_template_v1(text,refcursor),
    portal_v2.catalog_missing_v1(text,refcursor),
    portal_v2.catalog_add_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE portal_v2.auth_identifier_v1(text,refcursor),
    portal_v2.auth_latest_v1(text,refcursor),
    portal_v2.auth_failures_v1(text,refcursor),
    portal_v2.auth_failed_v1(text,refcursor),
    portal_v2.auth_succeeded_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE portal_v2.lookup_accounts_v1(text,refcursor),
    portal_v2.lookup_details_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE portal_v2.metadata_tables_v1(text,refcursor),
    portal_v2.metadata_read_v1(text,refcursor),
    portal_v2.metadata_write_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE commerce.mail_recipient_v1(text,refcursor),
    commerce.mail_order_v1(text,refcursor),
    commerce.mail_claim_v1(text,refcursor),
    commerce.mail_entry_v1(text,refcursor),
    commerce.mail_ready_v1(text,refcursor),
    commerce.mail_receipt_v1(text,refcursor),
    commerce.mail_books_v1(text,refcursor),
    commerce.mail_rejection_v1(text,refcursor),
    commerce.mail_unit_v1(text,refcursor),
    commerce.mail_invoice_v1(text,refcursor),
    commerce.mail_workspace_v1(text,refcursor),
    commerce.mail_invite_v1(text,refcursor),
    commerce.mail_quote_v1(text,refcursor),
    commerce.mail_organization_v1(text,refcursor),
    commerce.mail_request_v1(text,refcursor),
    commerce.mail_applicant_v1(text,refcursor),
    commerce.mail_claimed_v1(text,refcursor),
    commerce.mail_enqueue_v1(text,refcursor),
    commerce.rate_hit_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE commerce.payment_scope_v1(text,refcursor),
    commerce.payment_order_v1(text,refcursor),
    commerce.payment_buyer_v1(text,refcursor),
    commerce.payment_receipts_v1(text,refcursor),
    commerce.payment_store_v1(text,refcursor),
    commerce.payment_claim_v1(text,refcursor),
    commerce.payment_download_v1(text,refcursor),
    commerce.payment_audit_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE commerce.queue_cleanup_v1(text,refcursor),
    commerce.queue_quota_v1(text,refcursor),
    commerce.queue_next_v1(text,refcursor),
    commerce.queue_finish_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE commerce.staff_identity_v1(text,refcursor),
    commerce.staff_verified_v1(text,refcursor),
    commerce.staff_log_v1(text,refcursor),
    commerce.staff_list_v1(text,refcursor),
    commerce.staff_people_v1(text,refcursor),
    commerce.staff_prior_v1(text,refcursor),
    commerce.staff_others_v1(text,refcursor),
    commerce.staff_save_v1(text,refcursor),
    commerce.staff_remove_v1(text,refcursor),
    commerce.staff_actor_v1(text,refcursor),
    commerce.staff_customers_v1(text,refcursor),
    commerce.staff_orders_v1(text,refcursor),
    commerce.staff_units_v1(text,refcursor),
    commerce.staff_requests_v1(text,refcursor),
    commerce.staff_issue_v1(text,refcursor),
    commerce.staff_attempt_v1(text,refcursor),
    commerce.staff_clear_v1(text,refcursor),
    commerce.staff_enter_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE commerce.book_manager_v1(text,refcursor),
    commerce.book_export_v1(text,refcursor),
    commerce.book_manage_v1(text,refcursor),
    commerce.book_target_v1(text,refcursor),
    commerce.book_assign_v1(text,refcursor),
    commerce.book_period_v1(text,refcursor),
    commerce.book_access_v1(text,refcursor),
    commerce.book_list_v1(text,refcursor),
    commerce.book_dues_v1(text,refcursor),
    commerce.book_lock_v1(text,refcursor),
    commerce.book_remaining_v1(text,refcursor),
    commerce.book_entry_v1(text,refcursor),
    commerce.book_due_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE commerce.approval_active_v1(text,refcursor),
    commerce.approval_pending_v1(text,refcursor),
    commerce.approval_banks_v1(text,refcursor),
    commerce.approval_published_v1(text,refcursor),
    commerce.approval_current_v1(text,refcursor),
    commerce.approval_proposed_v1(text,refcursor),
    commerce.approval_versions_v1(text,refcursor),
    commerce.approval_lockbank_v1(text,refcursor),
    commerce.approval_lockplan_v1(text,refcursor),
    commerce.approval_newbank_v1(text,refcursor),
    commerce.approval_newplan_v1(text,refcursor),
    commerce.approval_decidebank_v1(text,refcursor),
    commerce.approval_decideplan_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE commerce.billing_member_v1(text,refcursor),
    commerce.billing_units_v1(text,refcursor),
    commerce.billing_orders_v1(text,refcursor),
    commerce.billing_payments_v1(text,refcursor),
    commerce.billing_requests_v1(text,refcursor),
    commerce.billing_amendments_v1(text,refcursor),
    commerce.billing_cases_v1(text,refcursor),
    commerce.billing_notices_v1(text,refcursor),
    commerce.billing_seen_v1(text,refcursor),
    commerce.billing_claims_v1(text,refcursor),
    commerce.billing_mails_v1(text,refcursor),
    commerce.billing_catalog_v1(text,refcursor),
    commerce.billing_spaces_v1(text,refcursor),
    commerce.billing_profile_v1(text,refcursor),
    commerce.billing_usage_v1(text,refcursor),
    commerce.billing_pending_v1(text,refcursor),
    commerce.billing_status_v1(text,refcursor),
    commerce.billing_terms_v1(text,refcursor),
    commerce.billing_quotes_v1(text,refcursor),
    commerce.billing_expire_v1(text,refcursor),
    commerce.billing_mark_v1(text,refcursor),
    commerce.billing_create_v1(text,refcursor),
    commerce.billing_cancel_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE commerce.order_scope_v1(text,refcursor),
    commerce.order_prior_v1(text,refcursor),
    commerce.order_recovery_v1(text,refcursor),
    commerce.order_offer_v1(text,refcursor),
    commerce.order_pending_v1(text,refcursor),
    commerce.order_insertorder_v1(text,refcursor),
    commerce.order_stamp_v1(text,refcursor),
    commerce.order_finish_v1(text,refcursor),
    commerce.order_parent_v1(text,refcursor),
    commerce.order_books_v1(text,refcursor),
    commerce.order_count_v1(text,refcursor),
    commerce.order_setup_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE commerce.settlement_register_v1(text,refcursor),
    commerce.settlement_held_v1(text,refcursor),
    commerce.settlement_link_v1(text,refcursor),
    commerce.settlement_workspace_v1(text,refcursor),
    commerce.settlement_order_v1(text,refcursor),
    commerce.settlement_review_v1(text,refcursor),
    commerce.settlement_apply_v1(text,refcursor),
    commerce.settlement_clock_v1(text,refcursor),
    commerce.settlement_activate_v1(text,refcursor),
    commerce.settlement_notices_v1(text,refcursor),
    commerce.settlement_pending_v1(text,refcursor),
    commerce.settlement_books_v1(text,refcursor),
    commerce.settlement_allocated_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE commerce.signup_gateway_v1(text,refcursor),
    commerce.signup_offer_v1(text,refcursor),
    commerce.signup_email_v1(text,refcursor),
    commerce.signup_lock_v1(text,refcursor),
    commerce.signup_checks_v1(text,refcursor),
    commerce.signup_spaces_v1(text,refcursor),
    commerce.signup_pending_v1(text,refcursor),
    commerce.signup_trial_v1(text,refcursor),
    commerce.signup_savepaid_v1(text,refcursor),
    commerce.signup_savetrial_v1(text,refcursor),
    commerce.signup_notice_v1(text,refcursor),
    commerce.signup_status_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE commerce.invitation_owner_v1(text,refcursor),
    commerce.invitation_manager_v1(text,refcursor),
    commerce.invitation_member_v1(text,refcursor),
    commerce.invitation_prior_v1(text,refcursor),
    commerce.invitation_usage_v1(text,refcursor),
    commerce.invitation_create_v1(text,refcursor),
    commerce.invitation_lock_v1(text,refcursor),
    commerce.invitation_accept_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE commerce.enrollment_history_v1(text,refcursor),
    commerce.enrollment_seed_v1(text,refcursor),
    commerce.enrollment_owner_v1(text,refcursor),
    commerce.enrollment_draft_v1(text,refcursor),
    commerce.enrollment_save_v1(text,refcursor),
    commerce.enrollment_apply_v1(text,refcursor),
    commerce.enrollment_notice_v1(text,refcursor),
    commerce.enrollment_clear_v1(text,refcursor),
    commerce.enrollment_recover_v1(text,refcursor),
    commerce.enrollment_cases_v1(text,refcursor),
    commerce.enrollment_prior_v1(text,refcursor),
    commerce.enrollment_unit_v1(text,refcursor),
    commerce.enrollment_usage_v1(text,refcursor),
    commerce.enrollment_linked_v1(text,refcursor),
    commerce.enrollment_transfer_v1(text,refcursor),
    commerce.enrollment_lock_v1(text,refcursor),
    commerce.enrollment_existing_v1(text,refcursor),
    commerce.enrollment_register_v1(text,refcursor),
    commerce.enrollment_year_v1(text,refcursor),
    commerce.enrollment_profile_v1(text,refcursor),
    commerce.enrollment_decision_v1(text,refcursor),
    commerce.enrollment_take_v1(text,refcursor),
    commerce.enrollment_info_v1(text,refcursor),
    commerce.enrollment_access_v1(text,refcursor),
    commerce.enrollment_reply_v1(text,refcursor),
    commerce.enrollment_alert_v1(text,refcursor),
    commerce.enrollment_files_v1(text,refcursor),
    commerce.enrollment_attach_v1(text,refcursor),
    commerce.enrollment_paid_v1(text,refcursor),
    commerce.enrollment_trial_v1(text,refcursor),
    commerce.enrollment_pending_v1(text,refcursor),
    commerce.enrollment_failure_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE commerce.opsmail_email_v1(text,refcursor),
    commerce.opsmail_status_v1(text,refcursor),
    commerce.opsmail_last_v1(text,refcursor),
    commerce.opsmail_history_v1(text,refcursor),
    commerce.opsmail_originals_v1(text,refcursor),
    commerce.opsmail_count_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE commerce.provider_member_v1(text,refcursor),
    commerce.provider_expired_v1(text,refcursor),
    commerce.provider_invoice_v1(text,refcursor),
    commerce.provider_lockmember_v1(text,refcursor),
    commerce.provider_transition_v1(text,refcursor),
    commerce.provider_create_v1(text,refcursor),
    commerce.provider_feed_v1(text,refcursor),
    commerce.provider_cases_v1(text,refcursor),
    commerce.provider_prior_v1(text,refcursor),
    commerce.provider_replace_v1(text,refcursor),
    commerce.provider_lock_v1(text,refcursor),
    commerce.provider_failed_v1(text,refcursor),
    commerce.provider_issue_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE commerce.proposal_space_v1(text,refcursor),
    commerce.proposal_ticket_v1(text,refcursor),
    commerce.proposal_limits_v1(text,refcursor),
    commerce.proposal_prepare_v1(text,refcursor),
    commerce.proposal_lock_v1(text,refcursor),
    commerce.proposal_approve_v1(text,refcursor),
    commerce.proposal_withdraw_v1(text,refcursor),
    commerce.proposal_list_v1(text,refcursor),
    commerce.proposal_member_v1(text,refcursor),
    commerce.proposal_quote_v1(text,refcursor),
    commerce.proposal_units_v1(text,refcursor),
    commerce.proposal_pending_v1(text,refcursor),
    commerce.proposal_offer_v1(text,refcursor),
    commerce.proposal_buyer_v1(text,refcursor),
    commerce.proposal_place_v1(text,refcursor),
    commerce.proposal_contact_v1(text,refcursor),
    commerce.proposal_accept_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE commerce.registration_known_v1(text,refcursor),
    commerce.registration_issue_v1(text,refcursor),
    commerce.registration_legacy_v1(text,refcursor),
    commerce.registration_reset_v1(text,refcursor),
    commerce.registration_attempt_v1(text,refcursor),
    commerce.registration_consume_v1(text,refcursor),
    commerce.registration_legacychange_v1(text,refcursor),
    commerce.registration_lock_v1(text,refcursor),
    commerce.registration_change_v1(text,refcursor),
    commerce.registration_used_v1(text,refcursor),
    commerce.registration_reserve_v1(text,refcursor),
    commerce.registration_create_v1(text,refcursor),
    commerce.registration_marketing_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE commerce.console_overview_v1(text,refcursor),
    commerce.console_receipts_v1(text,refcursor),
    commerce.console_receipt_v1(text,refcursor),
    commerce.console_order_v1(text,refcursor),
    commerce.console_propose_v1(text,refcursor),
    commerce.console_proposal_v1(text,refcursor),
    commerce.console_refund_v1(text,refcursor),
    commerce.console_decide_v1(text,refcursor),
    commerce.console_activations_v1(text,refcursor),
    commerce.console_started_v1(text,refcursor),
    commerce.console_invoices_v1(text,refcursor),
    commerce.console_current_v1(text,refcursor),
    commerce.console_pdf_v1(text,refcursor),
    commerce.console_issue_v1(text,refcursor),
    commerce.console_notice_v1(text,refcursor),
    commerce.console_requeue_v1(text,refcursor),
    commerce.console_requests_v1(text,refcursor),
    commerce.console_step_v1(text,refcursor),
    commerce.console_books_v1(text,refcursor),
    commerce.console_later_v1(text,refcursor),
    commerce.console_verify_v1(text,refcursor),
    commerce.console_alert_v1(text,refcursor),
    commerce.console_status_v1(text,refcursor),
    commerce.console_unit_v1(text,refcursor),
    commerce.console_users_v1(text,refcursor),
    commerce.console_self_v1(text,refcursor),
    commerce.console_grantmanager_v1(text,refcursor),
    commerce.console_purchase_v1(text,refcursor),
    commerce.console_items_v1(text,refcursor),
    commerce.console_unread_v1(text,refcursor),
    commerce.console_mark_v1(text,refcursor),
    commerce.console_log_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE commerce.cashdesk_claims_v1(text,refcursor),
    commerce.cashdesk_refunds_v1(text,refcursor),
    commerce.cashdesk_accounts_v1(text,refcursor),
    commerce.cashdesk_lookup_v1(text,refcursor),
    commerce.cashdesk_prior_v1(text,refcursor),
    commerce.cashdesk_account_v1(text,refcursor),
    commerce.cashdesk_lockid_v1(text,refcursor),
    commerce.cashdesk_claim_v1(text,refcursor),
    commerce.cashdesk_duplicate_v1(text,refcursor),
    commerce.cashdesk_record_v1(text,refcursor),
    commerce.cashdesk_workspace_v1(text,refcursor),
    commerce.cashdesk_file_v1(text,refcursor),
    commerce.cashdesk_entry_v1(text,refcursor),
    commerce.cashdesk_lockspace_v1(text,refcursor),
    commerce.cashdesk_lockorder_v1(text,refcursor),
    commerce.cashdesk_sendback_v1(text,refcursor),
    commerce.cashdesk_received_v1(text,refcursor),
    commerce.cashdesk_receipt_v1(text,refcursor),
    commerce.cashdesk_active_v1(text,refcursor),
    commerce.cashdesk_reopen_v1(text,refcursor),
    commerce.cashdesk_opening_v1(text,refcursor),
    commerce.cashdesk_refund_v1(text,refcursor),
    commerce.cashdesk_fullrefund_v1(text,refcursor),
    commerce.cashdesk_used_v1(text,refcursor),
    commerce.cashdesk_approve_v1(text,refcursor),
    commerce.cashdesk_settled_v1(text,refcursor),
    commerce.cashdesk_extend_v1(text,refcursor),
    commerce.cashdesk_notice_v1(text,refcursor),
    commerce.cashdesk_report_v1(text,refcursor),
    commerce.cashdesk_proposed_v1(text,refcursor),
    commerce.cashdesk_reject_v1(text,refcursor),
    commerce.cashdesk_restore_v1(text,refcursor),
    commerce.cashdesk_alert_v1(text,refcursor),
    commerce.cashdesk_done_v1(text,refcursor),
    commerce.cashdesk_waiting_v1(text,refcursor),
    commerce.cashdesk_tasks_v1(text,refcursor),
    commerce.cashdesk_entries_v1(text,refcursor),
    commerce.cashdesk_history_v1(text,refcursor),
    commerce.cashdesk_export_v1(text,refcursor) TO :"app_role";

GRANT EXECUTE ON PROCEDURE portal_v2.partner_search_v1(text,refcursor) TO :"app_role";

-- FEAT-PARTNER-MERGE-01: one partner catalogue. The two old ones are read only for good, so a write path that was
-- missed fails loudly instead of changing data nobody reads (SPEC 4.5). Earlier runs granted the write right.
REVOKE INSERT, UPDATE, DELETE ON public.tbldmkhachhang, public.tbldmnhacungcap FROM :"app_role";
GRANT INSERT, UPDATE ON public.tblkhachhang_nhacungcap TO :"app_role";
-- Old codes are only ever added, and merge history is never removed.
REVOKE UPDATE, DELETE ON portal_v2.partner_alias FROM :"app_role";
REVOKE DELETE ON portal_v2.partner_merge FROM :"app_role";
GRANT EXECUTE ON FUNCTION portal_v2.partner_name_key(text), portal_v2.partner_lock(text), portal_v2.partner_lock_shared(text),
    portal_v2.partner_code(bigint), portal_v2.partner_last_number(text), portal_v2.partner_code_taken(text,text),
    portal_v2.partner_resolve(text,text,text), portal_v2.partner_resolve_set(text,text[],text[]),
    portal_v2.partner_source(text,boolean), 
    portal_v2.partner_add_role(text,text,text,text,text), portal_v2.partner_post_code(text,text,text,text,text),
    portal_v2.partner_add(numeric,numeric), portal_v2.partner_merge_apply(text,text,text[],jsonb,text,uuid,jsonb,jsonb),
    portal_v2.purchase_headers(text), portal_v2.partner_debt_rows(text,date,date),
    portal_v2.object_names(text,text[],text[],text[]),
    portal_v2.partner_matches(text,text,int,text,text,text), portal_v2.partner_import_code(text,text,text),
    portal_v2.partner_copy(text,text,text),
    portal_v2.partner_combine(public.tblkhachhang_nhacungcap,public.tblkhachhang_nhacungcap),
    portal_v2.partner_role_lines(text,text), portal_v2.partner_card(public.tblkhachhang_nhacungcap),
    portal_v2.partner_manager(text,text), portal_v2.partner_selection(text,jsonb) TO :"app_role";
GRANT EXECUTE ON PROCEDURE portal_v2.partner_options_v1(text,refcursor), portal_v2.partner_save_v1(text,refcursor),
    portal_v2.partner_status_v1(text,refcursor), portal_v2.partner_roles_v1(text,refcursor),
    portal_v2.partner_merge_list_v1(text,refcursor), portal_v2.partner_merge_preview_v1(text,refcursor),
    portal_v2.partner_merge_v1(text,refcursor), portal_v2.partner_merge_undo_v1(text,refcursor) TO :"app_role";

-- FEAT-BA-1712 / TASK-B4R3-BE: append-only reopen snapshots, allocations, voucher check, C133 direct-post.
REVOKE UPDATE, DELETE ON portal_v2.voucher_reopen_snapshot FROM :"app_role";
GRANT EXECUTE ON FUNCTION portal_v2.fail_issues(text,text,text,jsonb),
    portal_v2.has_allocations(jsonb),
    portal_v2.mark_cost_dirty(text,date,text,text,text,text,text,text),
    portal_v2.allocate_largest_remainder(numeric,integer,jsonb),
    portal_v2.voucher_check(text,text,date,jsonb,text,jsonb) TO :"app_role";
GRANT EXECUTE ON PROCEDURE portal_v2.allocate_largest_remainder_v1(text,refcursor),
    portal_v2.voucher_check_v1(text,refcursor),
    portal_v2.review_reopen_v1(text,refcursor),
    portal_v2.core_direct_prepare_v1(text,refcursor),
    portal_v2.core_direct_finalize_v1(text,refcursor) TO :"app_role";

-- FEAT-BA-1712 / TASK-C2-BE: multi-warehouse item catalog & unified opening balances.
REVOKE UPDATE, DELETE ON portal_v2.item_legacy_map FROM :"app_role";
GRANT EXECUTE ON FUNCTION portal_v2.item_immutable_after_movement(),
    portal_v2.invalidate_cost_previews(text,integer),
    portal_v2.item_has_movements_in_year(text,integer,text,text),
    portal_v2.year_has_closed_period(text,integer),
    portal_v2.stock_item_match(text,integer,text,text,text,text,boolean),
    portal_v2.stock_item_list(text,integer) TO :"app_role";
GRANT EXECUTE ON PROCEDURE portal_v2.item_migrate_legacy_v1(text,refcursor),
    portal_v2.item_search_v1(text,refcursor),
    portal_v2.item_groups_v1(text,refcursor),
    portal_v2.item_create_v1(text,refcursor),
    portal_v2.item_opening_save_v1(text,refcursor) TO :"app_role";

-- FEAT-BA-1712 / TASK-C3-BE: stock costing & period close check.
REVOKE UPDATE, DELETE ON portal_v2.cost_posting FROM :"app_role";
GRANT EXECUTE ON FUNCTION portal_v2.user_can_access_warehouse(text,text,text,boolean),
    portal_v2.cost_source_version(text,integer,date),
    portal_v2.compute_stock_cost(text,integer,date,date,text[],text[],text,boolean),
    portal_v2.cost_close_check(text,date),
    portal_v2.next_year_carry(text,integer,date,date,jsonb,text),
    portal_v2.inventory_rows_v2(text,date,date) TO :"app_role";
GRANT EXECUTE ON PROCEDURE portal_v2.cost_reference_v1(text,refcursor),
    portal_v2.cost_preview_v1(text,refcursor),
    portal_v2.cost_apply_v1(text,refcursor),
    portal_v2.cost_read_v1(text,refcursor),
    portal_v2.cost_close_check_v1(text,refcursor) TO :"app_role";

-- FEAT-BA-1712 / TASK-C4-BE: voucher renumbering; app_role CANNOT write renumber_active_tx directly (F-03).
REVOKE INSERT, UPDATE, DELETE ON portal_v2.renumber_active_tx FROM :"app_role";
GRANT EXECUTE ON FUNCTION portal_v2.renumber_source_version(text,integer),
    portal_v2.renumber_norm_code(text),
    portal_v2.renumber_suffix(text,text) TO :"app_role";
GRANT EXECUTE ON PROCEDURE portal_v2.renumber_list_v1(text,refcursor),
    portal_v2.renumber_preview_v1(text,refcursor),
    portal_v2.renumber_submit_v1(text,refcursor),
    portal_v2.renumber_decide_v1(text,refcursor),
    portal_v2.renumber_apply_v1(text,refcursor),
    portal_v2.renumber_read_v1(text,refcursor) TO :"app_role";

-- FEAT-BA-1712 / TASK-TRIAL-02-BE: trial lifecycle, F-01 Ops extension, F-02/P09 activation & refund.
REVOKE UPDATE, DELETE ON commerce.payment_event_log FROM :"app_role";
REVOKE DELETE ON commerce.trial_identity_claim, commerce.trial_extension_request, commerce.activation_queue FROM :"app_role";
GRANT EXECUTE ON FUNCTION commerce.plan_limits(text),
    commerce.trial_milestone_count(uuid),
    commerce.trial_status(uuid),
    commerce.assert_trial_writable(uuid),
    commerce.notice_mail_allowed(uuid,text) TO :"app_role";
GRANT EXECUTE ON PROCEDURE commerce.trial_status_v2(text,refcursor),
    commerce.trial_notices_v2(text,refcursor),
    commerce.trial_extend_v2(text,refcursor),
    commerce.trial_extension_list_v1(text,refcursor),
    commerce.trial_extension_decide_v1(text,refcursor),
    commerce.trial_plan_v2(text,refcursor),
    commerce.trial_progress_v2(text,refcursor),
    commerce.trial_sample_v2(text,refcursor),
    commerce.trial_sample_read_v1(text,refcursor),
    commerce.refund_propose_v1(text,refcursor),
    commerce.refund_approve_v1(text,refcursor),
    commerce.refund_confirm_v1(text,refcursor) TO :"app_role";
GRANT EXECUTE ON PROCEDURE commerce.refund_decide_v1(text,refcursor) TO :"app_role";
GRANT EXECUTE ON FUNCTION commerce.refund_lock(uuid), commerce.refund_check_invoice(uuid) TO :"app_role";

-- FEAT-BA-1712 / TASK-BA-1712-FIX-A: helpers used by the period locks and cost markers.
REVOKE ALL ON FUNCTION portal_v2.cost_pending_before(text,integer,date,date,text[],text[],jsonb),
    portal_v2.settle_cost_dirty(text,integer,date,text[],text[],jsonb,jsonb,text,uuid),
    portal_v2.period_write_lock(text,date[]),
    portal_v2.period_close_lock(text,date),
    portal_v2.warehouse_readable(text,text,text),
    portal_v2.opening_parent_totals(text),
    portal_v2.opening_parent_holders(text),
    portal_v2.assert_opening_parents(text,text[]) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION portal_v2.cost_pending_before(text,integer,date,date,text[],text[],jsonb),
    portal_v2.settle_cost_dirty(text,integer,date,text[],text[],jsonb,jsonb,text,uuid),
    portal_v2.period_write_lock(text,date[]),
    portal_v2.period_close_lock(text,date),
    portal_v2.warehouse_readable(text,text,text),
    portal_v2.opening_parent_totals(text),
    portal_v2.opening_parent_holders(text),
    portal_v2.assert_opening_parents(text,text[]) TO :"app_role";

-- FEAT-FISCAL-YEAR-01: working years, and the opening figures shared by every year.
GRANT EXECUTE ON FUNCTION portal_v2.vn_today(), portal_v2.unit_default_year(text,date),
    portal_v2.unit_next_year(text,date), portal_v2.unit_remind_year(text,date), portal_v2.unit_first_year(text),
    portal_v2.shared_openings_editable(text,integer), portal_v2.refuse_shared_opening(text),
    portal_v2.assert_opening_tab(text,integer,text), portal_v2.assert_shared_row(text,text,jsonb,boolean) TO :"app_role";
GRANT EXECUTE ON PROCEDURE portal_v2.opening_shared_check_v1(text,refcursor), portal_v2.unit_year_add_v1(text,refcursor),
    portal_v2.unit_year_log_v1(text,refcursor), portal_v2.asset_row_v1(text,refcursor) TO :"app_role";

-- FEAT-BA-1712 FIX-B: opening figures of asset cards. The guard runs with the caller's rights.
GRANT EXECUTE ON FUNCTION portal_v2.refuse_asset_figures(text), portal_v2.asset_opening_guard() TO :"app_role";
GRANT EXECUTE ON PROCEDURE portal_v2.asset_opening_state_v1(text,refcursor) TO :"app_role";

-- FEAT-BA-1712 CT03: purchase invoices against the entries, called by voucher_check.
GRANT EXECUTE ON FUNCTION portal_v2.invoice_money_text(numeric),
    portal_v2.invoice_entry_check(text,jsonb,text,integer) TO :"app_role";
