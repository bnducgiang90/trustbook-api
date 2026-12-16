# Đường gọi BE sau chuyển đổi

12/12/2026 · Codex · Đang đối chiếu, chưa nghiệm thu. Chạy lại bằng python tools/route_trace.py với JDK 17. Mã C nối với [tuyến gốc và FE](be-routes.md). Xem [kết quả thử](be-compatibility.md).

Phân tích cây cú pháp theo trường phụ thuộc và lời gọi trong cùng lớp. Bảng gộp các nhánh có thể chạy, kể cả overload, callback và các phương thức riêng. Cột transaction ghi phương thức có annotation trực tiếp hoặc ở cấp lớp, chưa xác nhận proxy hay thứ tự commit. Cột staff chỉ liệt kê vai trò khai báo qua ops.require, ANY gồm admin, ops, sales, legal, finance. Dấu — không có nghĩa là truy cập công khai. Cần đối chiếu interceptor, phiên, scope đơn vị, năm, mã HTTP và nhánh động riêng.

| Mã | HTTP hoặc job | Handler | Service | Repository | Procedure | Staff | Transaction |
|---|---|---|---|---|---|---|---|
| C001 | GET /api/purchases | PurchaseController.assignments | PurchaseService.assignments, require, verified | PurchaseRepository.assignments | purchase.assignments_v1 | — | PurchaseService.assignments, require, verified |
| C002 | GET /api/purchases/{mst}/{period} | PurchaseController.workspace | PurchaseService.require, verified, workspace | PurchaseRepository.workspace | purchase.workspace_v1 | — | PurchaseService.require, verified, workspace |
| C003 | POST /api/purchases/{mst}/{period}/{id} | PurchaseController.change | PurchaseService.change, draft, positive, require, scalar, string, text, verified | PurchaseRepository.change | purchase.change_v1 | — | PurchaseService.change, draft, positive, require, scalar, string, text, verified |
| C004 | POST /api/purchases/{mst}/{period}/{id}/payments | PurchaseController.pay | PurchaseService.pay, require, scalar, string, text, verified | PurchaseRepository.pay | purchase.pay_v1 | — | PurchaseService.pay, require, scalar, string, text, verified |
| C005 | DELETE /api/account/avatar | AccountProfile.removeAvatar | AccountService.avatar | AccountRepository.avatar | portal_v2.account_avatar_v1 | — | AccountService.avatar |
| C006 | PUT /api/account/avatar | AccountProfile.avatar | AccountService.avatar | AccountRepository.avatar | portal_v2.account_avatar_v1 | — | AccountService.avatar |
| C007 | GET /api/account/avatar/{uid} | AccountProfile.picture | AccountService.picture | AccountRepository.picture | portal_v2.account_picture_v1 | — | AccountService.picture |
| C008 | PUT /api/account/password | AccountProfile.password | AccountService.identity, password | AccountRepository.attempt, change, identity | portal_v2.account_attempt_v1, account_change_v1<br>public.sp_users_get_by_username | — | AccountService.identity, password |
| C009 | GET /api/account/profile | AccountProfile.profile | AccountService.profile | AccountRepository.profile | portal_v2.account_profile_v1 | — | AccountService.profile |
| C010 | PUT /api/account/profile | AccountProfile.update | AccountService.update | AccountRepository.update | portal_v2.account_update_v1 | — | AccountService.update |
| C011 | POST /api/account/sessions/end | AccountProfile.endSessions | SessionService.end | AccountRepository.end | portal_v2.account_end_v1 | — | SessionService.end |
| C012 | POST /api/auth/login | AuthController.login | AuthService.identity, login, session<br>LoginService.failed, failures, succeeded | AuthRepository.access, failed, failures, identifier, identity, latest, succeeded | portal_v2.access_unit_v1, auth_failed_v1, auth_failures_v1, auth_identifier_v1, auth_latest_v1, auth_succeeded_v1<br>public.sp_users_get_by_username | — | AuthService.identity, login, session<br>LoginService.failed, failures, succeeded |
| C013 | POST /api/auth/logout | AuthController.logout | — | — | — | — | — |
| C014 | POST /api/auth/refresh-token | AuthController.refreshToken | AuthService.identity, refreshToken, session<br>SessionService.revoked | AccountRepository.revoked<br>AuthRepository.identity | portal_v2.account_revoked_v1<br>public.sp_users_get_by_username | — | AuthService.identity, refreshToken, session<br>SessionService.revoked |
| C015 | POST /api/auth/register | PortalUserAdmin.register | PortalUserService.create | UnitRepository.createUser | portal_v2.user_create_v1 | — | PortalUserService.create |
| C016 | POST /api/auth/years | AuthController.years | AuthService.years | AuthRepository.years | public.sp_cate_search | — | AuthService.years |
| C017 | POST /api/cate/create/{tableName} | KLKTCateController.create | MetadataService.change | MetadataRepository.write | portal_v2.metadata_write_v1 | — | MetadataService.change |
| C018 | DELETE /api/cate/delete/{tableName}/{id} | KLKTCateController.delete | MetadataService.change | MetadataRepository.write | portal_v2.metadata_write_v1 | — | MetadataService.change |
| C019 | PUT /api/cate/edit/{tableName} | KLKTCateController.edit | MetadataService.change | MetadataRepository.write | portal_v2.metadata_write_v1 | — | MetadataService.change |
| C020 | GET /api/cate/get-all/{tableName} | KLKTCateController.rows | MetadataService.rows | MetadataRepository.read | portal_v2.metadata_read_v1 | — | MetadataService.rows |
| C021 | GET /api/cate/get-tables | KLKTCateController.tables | MetadataService.tables | MetadataRepository.tables | portal_v2.metadata_tables_v1 | — | MetadataService.tables |
| C022 | GET /api/cate/metadata/{tableName} | KLKTCateController.metadata | MetadataService.metadata, rows, tables | MetadataRepository.read, tables | portal_v2.metadata_read_v1, metadata_tables_v1 | — | MetadataService.metadata, rows, tables |
| C023 | DELETE /api/cate/remove/{tableName} | KLKTCateController.remove | MetadataService.change | MetadataRepository.write | portal_v2.metadata_write_v1 | — | MetadataService.change |
| C024 | POST /api/cate/search/{tableName} | KLKTCateController.search | MetadataService.rows | MetadataRepository.read | portal_v2.metadata_read_v1 | — | MetadataService.rows |
| C025 | PUT /api/cate/update/{tableName}/{id} | KLKTCateController.update | MetadataService.change | MetadataRepository.write | portal_v2.metadata_write_v1 | — | MetadataService.change |
| C026 | PUT /api/cate/update2 | KLKTCateController.update2 | — | — | — | — | — |
| C027 | GET /api/cate/user | KLKTCateController.getUser | — | — | — | — | — |
| C028 | POST /api/commerce/book-reviews/{id} | BookEnrollment.review | EnrollmentService.changed, decide, field, history, notice, open<br>OrderService.link, setup, workspace | EnrollmentRepository.decision, existing, history, lock, notice, profile, register, seed, year<br>OrderRepository.books, count, parent, scope, setup | commerce.enrollment_decision_v1, enrollment_existing_v1, enrollment_history_v1, enrollment_lock_v1, enrollment_notice_v1, enrollment_profile_v1, enrollment_register_v1, enrollment_seed_v1, enrollment_year_v1, order_books_v1, order_count_v1, order_parent_v1, order_scope_v1, order_setup_v1 | — | EnrollmentService.changed, decide, field, history, notice, open<br>OrderService.link, setup, workspace |
| C029 | POST /api/commerce/book-reviews/{id}?action=confirm-recovery | BookEnrollment.confirmRecovery | EnrollmentService.changed, field, recover | EnrollmentRepository.recover | commerce.enrollment_recover_v1 | — | EnrollmentService.changed, field, recover |
| C030 | POST /api/commerce/book-reviews/{id}?action=handover | BookEnrollment.handover | EnrollmentService.field, mode, transfer | EnrollmentRepository.cases, linked, prior, transfer, unit, usage | commerce.enrollment_cases_v1, enrollment_linked_v1, enrollment_prior_v1, enrollment_transfer_v1, enrollment_unit_v1, enrollment_usage_v1 | — | EnrollmentService.field, mode, transfer |
| C031 | GET /api/commerce/cash/{mst} | HouseholdCash.list | BookService.access, list | BookRepository.access, list | commerce.book_access_v1, book_list_v1 | — | BookService.access, list |
| C032 | POST /api/commerce/cash/{mst} | HouseholdCash.record | BookService.access, entry, field, invalid, prepare | BookRepository.access, entry, lock, remaining | commerce.book_access_v1, book_entry_v1, book_lock_v1, book_remaining_v1 | — | BookService.access, entry, field, invalid, prepare |
| C033 | GET /api/commerce/cash/{mst}/dues | HouseholdCash.dues | BookService.access, dues | BookRepository.access, dues | commerce.book_access_v1, book_dues_v1 | — | BookService.access, dues |
| C034 | GET /api/commerce/catalog | BillingController.catalog | BillingService.catalog | BillingRepository.catalog | commerce.billing_catalog_v1 | — | BillingService.catalog |
| C035 | GET /api/commerce/channels | CommercePartners.channels | SignupService.channels | — | — | — | — |
| C036 | GET /api/commerce/company | CompanyController.company | CompanyService.details | — | — | — | — |
| C037 | POST /api/commerce/consultation | CommercialOperations.consult | ProviderService.create, field, uuid | ProviderRepository.create, expired, invoice, member | commerce.provider_create_v1, provider_expired_v1, provider_invoice_v1, provider_member_v1 | — | ProviderService.create, field, uuid |
| C038 | GET /api/commerce/files/{id} | PaymentFiles.download | PaymentService.download<br>StaffService.verified | PaymentRepository.audit, download<br>StaffRepository.verified | commerce.payment_audit_v1, payment_download_v1, staff_verified_v1 | — | PaymentService.download<br>StaffService.verified |
| C039 | POST /api/commerce/invitations/{id}/accept | CommerceInvites.accept | InvitationService.accept, forbidden | InvitationRepository.accept, lock | commerce.invitation_accept_v1, invitation_lock_v1 | — | InvitationService.accept, forbidden |
| C040 | GET /api/commerce/invoice-feed | CommercialOperations.invoices | ProviderService.invoices | ProviderRepository.feed | commerce.provider_feed_v1 | — | ProviderService.invoices |
| C041 | PUT /api/commerce/invoice-feed/{id} | CommercialOperations.confirm | ProviderService.confirm, field, issued, lookup | ProviderRepository.failed, issue, lock | commerce.provider_failed_v1, provider_issue_v1, provider_lock_v1 | — | ProviderService.confirm, field, issued, lookup |
| C042 | PUT /api/commerce/invoice-feed/{id}?action=replace | CommercialOperations.replace | ProviderService.field, issued, lookup, replace, uuid | ProviderRepository.cases, prior, replace | commerce.provider_cases_v1, provider_prior_v1, provider_replace_v1 | — | ProviderService.field, issued, lookup, replace, uuid |
| C043 | GET /api/commerce/ops/activations | OpsConsole.activations | ConsoleService.activations<br>StaffService.identity, verified | ConsoleRepository.activations<br>StaffRepository.identity, verified | commerce.console_activations_v1, staff_identity_v1, staff_verified_v1 | ops | StaffService.identity, verified |
| C044 | POST /api/commerce/ops/activations/{id}/retry | OpsConsole.retry | ConsoleService.audit, node, retry<br>EnrollmentService.changed, decide, field, history, inbox, notice, open, pending<br>MailDataService.enqueue<br>OpeningService.settle<br>OrderService.link, setup, workspace<br>SettlementService.activate, activateLocked, instant<br>StaffService.identity, log, verified | ConsoleRepository.started<br>EnrollmentRepository.decision, existing, failure, history, lock, notice, paid, pending, profile, register, seed, trial, year<br>MailRepository.enqueue<br>OrderRepository.books, count, parent, recovery, scope, setup<br>SettlementRepository.activate, clock, order, workspace<br>StaffRepository.identity, log, verified | commerce.console_started_v1, enrollment_decision_v1, enrollment_existing_v1, enrollment_failure_v1, enrollment_history_v1, enrollment_lock_v1, enrollment_notice_v1, enrollment_paid_v1, enrollment_pending_v1, enrollment_profile_v1, enrollment_register_v1, enrollment_seed_v1, enrollment_trial_v1, enrollment_year_v1, mail_enqueue_v1, order_books_v1, order_count_v1, order_parent_v1, order_recovery_v1, order_scope_v1, order_setup_v1, settlement_activate_v1, settlement_clock_v1, settlement_order_v1, settlement_workspace_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | ops | EnrollmentService.changed, decide, field, history, inbox, notice, open, pending<br>MailDataService.enqueue<br>OrderService.link, setup, workspace<br>SettlementService.activate, activateLocked, instant<br>StaffService.identity, log, verified |
| C045 | GET /api/commerce/ops/bank-accounts | BankAccounts.overview | ApprovalService.banks<br>StaffService.identity, verified | ApprovalRepository.active, banks, pending<br>StaffRepository.identity, verified | commerce.approval_active_v1, approval_banks_v1, approval_pending_v1, staff_identity_v1, staff_verified_v1 | admin, ops_approver | ApprovalService.banks<br>StaffService.identity, verified |
| C046 | POST /api/commerce/ops/bank-accounts | BankAccounts.propose | ApprovalService.audit, proposeBank<br>StaffService.identity, log, verified | ApprovalRepository.lockbank, newbank<br>StaffRepository.identity, log, verified | commerce.approval_lockbank_v1, approval_newbank_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | admin | ApprovalService.audit, proposeBank<br>StaffService.identity, log, verified |
| C047 | POST /api/commerce/ops/bank-accounts/{id}/decide | BankAccounts.decide | ApprovalService.audit, decideBank, decision, own, reason<br>StaffService.identity, log, verified | ApprovalRepository.decidebank, lockbank<br>StaffRepository.identity, log, verified | commerce.approval_decidebank_v1, approval_lockbank_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | admin, ops_approver | ApprovalService.audit, decideBank, decision, own, reason<br>StaffService.identity, log, verified |
| C048 | GET /api/commerce/ops/book-reviews | OpsConsole.bookReviews | ConsoleService.bookReviews<br>StaffService.identity, verified | ConsoleRepository.books<br>StaffRepository.identity, verified | commerce.console_books_v1, staff_identity_v1, staff_verified_v1 | legal | StaffService.identity, verified |
| C049 | GET /api/commerce/ops/book-reviews/check-later | OpsConsole.checkLater | ConsoleService.checkLater<br>StaffService.identity, verified | ConsoleRepository.later<br>StaffRepository.identity, verified | commerce.console_later_v1, staff_identity_v1, staff_verified_v1 | legal | StaffService.identity, verified |
| C050 | GET /api/commerce/ops/book-reviews/reasons | OpsConsole.declineReasons | ConsoleService.declineReasons<br>StaffService.identity, verified | StaffRepository.identity, verified | commerce.staff_identity_v1, staff_verified_v1 | legal | StaffService.identity, verified |
| C051 | POST /api/commerce/ops/book-reviews/{id} | OpsConsole.decideBook | ConsoleService.audit, decideBook, evidence, field, node, optional<br>EnrollmentService.changed, decide, field, history, notice, open<br>OrderService.link, setup, workspace<br>StaffService.identity, log, verified | ConsoleRepository.status<br>EnrollmentRepository.decision, existing, history, lock, notice, profile, register, seed, year<br>OrderRepository.books, count, parent, scope, setup<br>StaffRepository.identity, log, verified | commerce.console_status_v1, enrollment_decision_v1, enrollment_existing_v1, enrollment_history_v1, enrollment_lock_v1, enrollment_notice_v1, enrollment_profile_v1, enrollment_register_v1, enrollment_seed_v1, enrollment_year_v1, order_books_v1, order_count_v1, order_parent_v1, order_scope_v1, order_setup_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | legal | ConsoleService.decideBook<br>EnrollmentService.changed, decide, field, history, notice, open<br>OrderService.link, setup, workspace<br>StaffService.identity, log, verified |
| C052 | POST /api/commerce/ops/book-reviews/{id}/checked | OpsConsole.checked | ConsoleService.audit, checked, node<br>StaffService.identity, log, verified | ConsoleRepository.alert, verify<br>StaffRepository.identity, log, verified | commerce.console_alert_v1, console_verify_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | legal | ConsoleService.checked<br>StaffService.identity, log, verified |
| C053 | POST /api/commerce/ops/book-reviews/{id}/need-info | OpsConsole.needInfo | ConsoleService.audit, needInfo, node<br>EnrollmentService.history, needInfo, notice<br>StaffService.identity, log, verified | EnrollmentRepository.history, info, notice<br>StaffRepository.identity, log, verified | commerce.enrollment_history_v1, enrollment_info_v1, enrollment_notice_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | legal | ConsoleService.needInfo<br>EnrollmentService.history, needInfo, notice<br>StaffService.identity, log, verified |
| C054 | POST /api/commerce/ops/book-reviews/{id}/take | OpsConsole.takeBook | ConsoleService.audit, node, takeBook<br>EnrollmentService.changed, history, take<br>StaffService.identity, log, verified | EnrollmentRepository.history, take<br>StaffRepository.identity, log, verified | commerce.enrollment_history_v1, enrollment_take_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | legal | ConsoleService.takeBook<br>EnrollmentService.changed, history, take<br>StaffService.identity, log, verified |
| C055 | GET /api/commerce/ops/customers | StaffDesk.customers | StaffService.customers, identity, verified | StaffRepository.customers, identity, orders, requests, units, verified | commerce.staff_customers_v1, staff_identity_v1, staff_orders_v1, staff_requests_v1, staff_units_v1, staff_verified_v1 | admin, finance, legal, ops, sales | StaffService.customers, identity, verified |
| C056 | GET /api/commerce/ops/invoices | OpsConsole.invoices | ConsoleService.invoices<br>StaffService.identity, verified | ConsoleRepository.invoices<br>StaffRepository.identity, verified | commerce.console_invoices_v1, staff_identity_v1, staff_verified_v1 | finance, ops | StaffService.identity, verified |
| C057 | POST /api/commerce/ops/invoices/{id}/issue | OpsConsole.issueInvoice | ConsoleService.audit, field, issueInvoice, node, optional<br>StaffService.identity, log, verified | ConsoleRepository.current, issue, notice, pdf<br>StaffRepository.identity, log, verified | commerce.console_current_v1, console_issue_v1, console_notice_v1, console_pdf_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | finance, ops | ConsoleService.issueInvoice<br>StaffService.identity, log, verified |
| C058 | POST /api/commerce/ops/invoices/{id}/requeue | OpsConsole.requeue | ConsoleService.audit, changed, node, requeue<br>StaffService.identity, log, verified | ConsoleRepository.requeue<br>StaffRepository.identity, log, verified | commerce.console_requeue_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | finance, ops | ConsoleService.requeue<br>StaffService.identity, log, verified |
| C059 | GET /api/commerce/ops/log | OpsConsole.log | ConsoleService.log<br>StaffService.identity, verified | ConsoleRepository.log<br>StaffRepository.identity, verified | commerce.console_log_v1, staff_identity_v1, staff_verified_v1 | ANY | StaffService.identity, verified |
| C060 | GET /api/commerce/ops/mail/orders/{orderId} | OpsMail.history | OperationsMailService.history<br>StaffService.identity, verified | OperationsMailRepository.history<br>StaffRepository.identity, verified | commerce.opsmail_history_v1, staff_identity_v1, staff_verified_v1 | admin, finance, ops | StaffService.identity, verified |
| C061 | POST /api/commerce/ops/mail/orders/{orderId}/resend | OpsMail.resend | MailDataService.enqueue<br>OperationsMailService.audit, resend, template<br>StaffService.identity, log, verified | MailRepository.enqueue<br>OperationsMailRepository.count, originals<br>StaffRepository.identity, log, verified | commerce.mail_enqueue_v1, opsmail_count_v1, opsmail_originals_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | admin, finance, ops | MailDataService.enqueue<br>OperationsMailService.resend<br>StaffService.identity, log, verified |
| C062 | POST /api/commerce/ops/mail/preview | OpsMail.preview | CompanyService.details<br>OperationsMailService.preview, template<br>StaffService.identity, verified | StaffRepository.identity, verified | commerce.staff_identity_v1, staff_verified_v1 | admin, finance, ops | StaffService.identity, verified |
| C063 | GET /api/commerce/ops/mail/status | OpsMail.status | OperationsMailService.status<br>StaffService.identity, verified | OperationsMailRepository.last, status<br>StaffRepository.identity, verified | commerce.opsmail_last_v1, opsmail_status_v1, staff_identity_v1, staff_verified_v1 | admin, finance, ops | StaffService.identity, verified |
| C064 | GET /api/commerce/ops/mail/templates | OpsMail.list | OperationsMailService.list<br>StaffService.identity, verified | StaffRepository.identity, verified | commerce.staff_identity_v1, staff_verified_v1 | admin, finance, ops | StaffService.identity, verified |
| C065 | POST /api/commerce/ops/mail/test | OpsMail.test | MailDataService.enqueue<br>OperationsMailService.audit, template, test<br>StaffService.identity, log, verified | MailRepository.enqueue<br>OperationsMailRepository.email<br>StaffRepository.identity, log, verified | commerce.mail_enqueue_v1, opsmail_email_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | admin, finance, ops | MailDataService.enqueue<br>OperationsMailService.test<br>StaffService.identity, log, verified |
| C066 | GET /api/commerce/ops/me | StaffDesk.me | StaffService.identity, verified | StaffRepository.identity, verified | commerce.staff_identity_v1, staff_verified_v1 | — | StaffService.identity, verified |
| C067 | GET /api/commerce/ops/notices | OpsConsole.notices | ConsoleService.node, notices<br>StaffService.identity, verified | ConsoleRepository.items, unread<br>StaffRepository.identity, verified | commerce.console_items_v1, console_unread_v1, staff_identity_v1, staff_verified_v1 | ANY | StaffService.identity, verified |
| C068 | POST /api/commerce/ops/notices/read | OpsConsole.readNotices | ConsoleService.node, readNotices<br>StaffService.identity, verified | ConsoleRepository.mark<br>StaffRepository.identity, verified | commerce.console_mark_v1, staff_identity_v1, staff_verified_v1 | ANY | ConsoleService.readNotices<br>StaffService.identity, verified |
| C069 | GET /api/commerce/ops/overview | OpsConsole.overview | ConsoleService.node, overview<br>StaffService.identity, verified | ConsoleRepository.overview<br>StaffRepository.identity, verified | commerce.console_overview_v1, staff_identity_v1, staff_verified_v1 | ANY | StaffService.identity, verified |
| C070 | GET /api/commerce/ops/payments | OpsPayments.queues | CashDeskService.node, queues, range<br>ConsoleService.receipts<br>StaffService.identity, verified | CashDeskRepository.accounts, claims, entries, history, refunds<br>ConsoleRepository.receipts<br>StaffRepository.identity, verified | commerce.cashdesk_accounts_v1, cashdesk_claims_v1, cashdesk_entries_v1, cashdesk_history_v1, cashdesk_refunds_v1, console_receipts_v1, staff_identity_v1, staff_verified_v1 | ops | StaffService.identity, verified |
| C071 | POST /api/commerce/ops/payments | OpsPayments.record | CashDeskService.audit, changed, node, order, record, text<br>PaymentService.store<br>StaffService.identity, log, verified | CashDeskRepository.account, claim, duplicate, file, lockid, lookup, prior, record, workspace<br>PaymentRepository.store<br>StaffRepository.identity, log, verified | commerce.cashdesk_account_v1, cashdesk_claim_v1, cashdesk_duplicate_v1, cashdesk_file_v1, cashdesk_lockid_v1, cashdesk_lookup_v1, cashdesk_prior_v1, cashdesk_record_v1, cashdesk_workspace_v1, payment_store_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | ops | CashDeskService.record<br>PaymentService.store<br>StaffService.identity, log, verified |
| C072 | POST /api/commerce/ops/payments/claims/{claimId}/reject | OpsPayments.reject | CashDeskService.audit, changed, node, reject, text<br>StaffService.identity, log, verified | CashDeskRepository.alert, proposed, reject, report, restore<br>StaffRepository.identity, log, verified | commerce.cashdesk_alert_v1, cashdesk_proposed_v1, cashdesk_reject_v1, cashdesk_report_v1, cashdesk_restore_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | ops | CashDeskService.reject<br>StaffService.identity, log, verified |
| C073 | GET /api/commerce/ops/payments/export | OpsPayments.export | CashDeskService.audit, export, node, range<br>StaffService.identity, log, verified | CashDeskRepository.export<br>StaffRepository.identity, log, verified | commerce.cashdesk_export_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | finance, ops | CashDeskService.export<br>StaffService.identity, log, verified |
| C074 | GET /api/commerce/ops/payments/orders | OpsPayments.order | CashDeskService.node, order<br>StaffService.identity, verified | CashDeskRepository.lookup<br>StaffRepository.identity, verified | commerce.cashdesk_lookup_v1, staff_identity_v1, staff_verified_v1 | ops | StaffService.identity, verified |
| C075 | POST /api/commerce/ops/payments/refunds/{id}/done | OpsPayments.refunded | CashDeskService.audit, changed, node, refunded, text<br>StaffService.identity, log, verified | CashDeskRepository.done<br>StaffRepository.identity, log, verified | commerce.cashdesk_done_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | ops_approver | CashDeskService.refunded<br>StaffService.identity, log, verified |
| C076 | POST /api/commerce/ops/payments/{entryId}/decide | OpsPayments.decide | CashDeskService.audit, decide, node, order, text<br>EnrollmentService.changed, decide, field, history, inbox, notice, open, pending<br>MailDataService.enqueue<br>OpeningService.settle<br>OrderService.link, setup, workspace<br>ProvisioningService.afterReceipt, tryActivate<br>SettlementService.activate, activateLocked, allocate, allocated, apply, instant, review<br>StaffService.identity, log, verified | BillingRepository.expire<br>CashDeskRepository.active, approve, entry, extend, fullrefund, lockorder, lockspace, lookup, notice, opening, receipt, received, refund, reopen, sendback, settled, used, workspace<br>EnrollmentRepository.decision, existing, failure, history, lock, notice, paid, pending, profile, register, seed, trial, year<br>MailRepository.enqueue<br>OrderRepository.books, count, parent, recovery, scope, setup<br>SettlementRepository.activate, allocated, apply, clock, held, order, review, workspace<br>StaffRepository.identity, log, verified | commerce.billing_expire_v1, cashdesk_active_v1, cashdesk_approve_v1, cashdesk_entry_v1, cashdesk_extend_v1, cashdesk_fullrefund_v1, cashdesk_lockorder_v1, cashdesk_lockspace_v1, cashdesk_lookup_v1, cashdesk_notice_v1, cashdesk_opening_v1, cashdesk_receipt_v1, cashdesk_received_v1, cashdesk_refund_v1, cashdesk_reopen_v1, cashdesk_sendback_v1, cashdesk_settled_v1, cashdesk_used_v1, cashdesk_workspace_v1, enrollment_decision_v1, enrollment_existing_v1, enrollment_failure_v1, enrollment_history_v1, enrollment_lock_v1, enrollment_notice_v1, enrollment_paid_v1, enrollment_pending_v1, enrollment_profile_v1, enrollment_register_v1, enrollment_seed_v1, enrollment_trial_v1, enrollment_year_v1, mail_enqueue_v1, order_books_v1, order_count_v1, order_parent_v1, order_recovery_v1, order_scope_v1, order_setup_v1, settlement_activate_v1, settlement_allocated_v1, settlement_apply_v1, settlement_clock_v1, settlement_held_v1, settlement_order_v1, settlement_review_v1, settlement_workspace_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | ops_approver | CashDeskService.decide<br>EnrollmentService.changed, decide, field, history, inbox, notice, open, pending<br>MailDataService.enqueue<br>OrderService.link, setup, workspace<br>ProvisioningService.afterReceipt<br>SettlementService.activate, activateLocked, allocate, allocated, apply, instant, review<br>StaffService.identity, log, verified |
| C077 | GET /api/commerce/ops/plan-copy | PlanCopy.overview | ApprovalService.plans<br>StaffService.identity, verified | ApprovalRepository.current, proposed, versions<br>StaffRepository.identity, verified | commerce.approval_current_v1, approval_proposed_v1, approval_versions_v1, staff_identity_v1, staff_verified_v1 | admin, sales | ApprovalService.plans<br>StaffService.identity, verified |
| C078 | POST /api/commerce/ops/plan-copy | PlanCopy.propose | ApprovalService.audit, proposePlan, published<br>StaffService.identity, log, verified | ApprovalRepository.lockplan, newplan, published<br>StaffRepository.identity, log, verified | commerce.approval_lockplan_v1, approval_newplan_v1, approval_published_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | admin, sales | ApprovalService.audit, proposePlan, published<br>StaffService.identity, log, verified |
| C079 | POST /api/commerce/ops/plan-copy/{version}/decide | PlanCopy.decide | ApprovalService.audit, decidePlan, decision, own, reason<br>StaffService.identity, log, verified | ApprovalRepository.decideplan, lockplan<br>StaffRepository.identity, log, verified | commerce.approval_decideplan_v1, approval_lockplan_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | admin, sales | ApprovalService.audit, decidePlan, decision, own, reason<br>StaffService.identity, log, verified |
| C080 | GET /api/commerce/ops/quotes | Quotes.list | ProposalService.list<br>StaffService.identity, verified | ProposalRepository.list<br>StaffRepository.identity, verified | commerce.proposal_list_v1, staff_identity_v1, staff_verified_v1 | admin, sales | ProposalService.list<br>StaffService.identity, verified |
| C081 | POST /api/commerce/ops/quotes | Quotes.prepare | ProposalService.audit, history, integer, prepare, price, uuid<br>StaffService.identity, log, verified | ProposalRepository.limits, prepare, space, ticket<br>StaffRepository.identity, log, verified | commerce.proposal_limits_v1, proposal_prepare_v1, proposal_space_v1, proposal_ticket_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | sales | ProposalService.audit, history, integer, prepare, price, uuid<br>StaffService.identity, log, verified |
| C082 | POST /api/commerce/ops/quotes/{id}/approve | Quotes.approve | ProposalService.approve, audit, history<br>StaffService.identity, log, verified | ProposalRepository.approve, lock<br>StaffRepository.identity, log, verified | commerce.proposal_approve_v1, proposal_lock_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | sales_approver | ProposalService.approve, audit, history<br>StaffService.identity, log, verified |
| C083 | POST /api/commerce/ops/quotes/{id}/withdraw | Quotes.withdraw | ProposalService.audit, history, withdraw<br>StaffService.identity, log, verified | ProposalRepository.withdraw<br>StaffRepository.identity, log, verified | commerce.proposal_withdraw_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | sales | ProposalService.audit, history, withdraw<br>StaffService.identity, log, verified |
| C084 | GET /api/commerce/ops/receipts | OpsConsole.receipts | ConsoleService.receipts<br>StaffService.identity, verified | ConsoleRepository.receipts<br>StaffRepository.identity, verified | commerce.console_receipts_v1, staff_identity_v1, staff_verified_v1 | ops | StaffService.identity, verified |
| C085 | POST /api/commerce/ops/receipts/cases/{id} | OpsConsole.decideReceipt | ConsoleService.audit, changed, decideReceipt, field, node, optional<br>SettlementService.allocate, apply, review<br>StaffService.identity, log, verified | BillingRepository.expire<br>ConsoleRepository.decide, proposal, refund<br>SettlementRepository.apply, held, order, review, workspace<br>StaffRepository.identity, log, verified | commerce.billing_expire_v1, console_decide_v1, console_proposal_v1, console_refund_v1, settlement_apply_v1, settlement_held_v1, settlement_order_v1, settlement_review_v1, settlement_workspace_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | ops_approver | ConsoleService.decideReceipt<br>SettlementService.allocate, apply, review<br>StaffService.identity, log, verified |
| C086 | POST /api/commerce/ops/receipts/propose | OpsConsole.propose | ConsoleService.audit, changed, evidence, field, node, optional, propose<br>StaffService.identity, log, verified | ConsoleRepository.order, propose, receipt<br>StaffRepository.identity, log, verified | commerce.console_order_v1, console_propose_v1, console_receipt_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | ops | ConsoleService.propose<br>StaffService.identity, log, verified |
| C087 | GET /api/commerce/ops/requests | OpsConsole.requests | ConsoleService.requests<br>StaffService.identity, verified | ConsoleRepository.requests<br>StaffRepository.identity, verified | commerce.console_requests_v1, staff_identity_v1, staff_verified_v1 | legal, ops, sales | StaffService.identity, verified |
| C088 | POST /api/commerce/ops/requests/{id} | OpsConsole.step | ConsoleService.audit, changed, field, node, optional, step<br>StaffService.identity, log, verified | ConsoleRepository.step<br>StaffRepository.identity, log, verified | commerce.console_step_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | legal, ops, sales | ConsoleService.step<br>StaffService.identity, log, verified |
| C089 | POST /api/commerce/ops/requests/{id}/handover | OpsConsole.handover | ConsoleService.audit, evidence, field, handover, node, optional<br>EnrollmentService.field, mode, transfer<br>StaffService.identity, log, verified | EnrollmentRepository.cases, linked, prior, transfer, unit, usage<br>StaffRepository.identity, log, verified | commerce.enrollment_cases_v1, enrollment_linked_v1, enrollment_prior_v1, enrollment_transfer_v1, enrollment_unit_v1, enrollment_usage_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | legal | ConsoleService.handover<br>EnrollmentService.field, mode, transfer<br>StaffService.identity, log, verified |
| C090 | POST /api/commerce/ops/requests/{id}/recover | OpsConsole.recover | ConsoleService.audit, evidence, field, node, optional, recover<br>EnrollmentService.changed, field, recover<br>StaffService.identity, log, verified | EnrollmentRepository.recover<br>StaffRepository.identity, log, verified | commerce.enrollment_recover_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | legal | ConsoleService.recover<br>EnrollmentService.changed, field, recover<br>StaffService.identity, log, verified |
| C091 | GET /api/commerce/ops/staff | StaffDesk.staff | StaffService.identity, list, verified | StaffRepository.identity, list, verified | commerce.staff_identity_v1, staff_list_v1, staff_verified_v1 | admin | StaffService.identity, list, verified |
| C092 | PUT /api/commerce/ops/staff | StaffDesk.save | MailDataService.enqueue<br>StaffService.asSet, changes, identity, log, message, names, save, verified | MailRepository.enqueue<br>StaffRepository.actor, identity, log, others, people, prior, save, verified | commerce.mail_enqueue_v1, staff_actor_v1, staff_identity_v1, staff_log_v1, staff_others_v1, staff_people_v1, staff_prior_v1, staff_save_v1, staff_verified_v1 | admin | MailDataService.enqueue<br>StaffService.asSet, changes, identity, log, message, names, save, verified |
| C093 | DELETE /api/commerce/ops/staff/{target} | StaffDesk.remove | MailDataService.enqueue<br>StaffService.asSet, changes, identity, log, message, names, remove, verified | MailRepository.enqueue<br>StaffRepository.actor, identity, log, prior, remove, verified | commerce.mail_enqueue_v1, staff_actor_v1, staff_identity_v1, staff_log_v1, staff_prior_v1, staff_remove_v1, staff_verified_v1 | admin | MailDataService.enqueue<br>StaffService.asSet, changes, identity, log, message, names, remove, verified |
| C094 | GET /api/commerce/ops/unit-admins | OpsConsole.unitAdmins | ConsoleService.node, unitAdmins, unitCode<br>StaffService.identity, verified | ConsoleRepository.unit, users<br>StaffRepository.identity, verified | commerce.console_unit_v1, console_users_v1, staff_identity_v1, staff_verified_v1 | legal | StaffService.identity, verified |
| C095 | POST /api/commerce/ops/unit-admins | OpsConsole.grantUnitAdmin | ConsoleService.audit, changed, evidence, field, grantUnitAdmin, node, optional, unitCode<br>StaffService.identity, log, verified | ConsoleRepository.grantmanager, purchase, self<br>StaffRepository.identity, log, verified | commerce.console_grantmanager_v1, console_purchase_v1, console_self_v1, staff_identity_v1, staff_log_v1, staff_verified_v1 | legal | ConsoleService.grantUnitAdmin<br>StaffService.identity, log, verified |
| C096 | POST /api/commerce/ops/verify | StaffDesk.verify | StaffService.attempt, enter, identity | StaffRepository.attempt, clear, enter, identity | commerce.staff_attempt_v1, staff_clear_v1, staff_enter_v1, staff_identity_v1 | — | StaffService.attempt, enter, identity |
| C097 | POST /api/commerce/ops/verify/code | StaffDesk.sendCode | MailDataService.enqueue<br>RateService.hit<br>StaffService.identity, issue, log, message | MailRepository.enqueue<br>RateRepository.hit<br>StaffRepository.identity, issue, log | commerce.mail_enqueue_v1, rate_hit_v1, staff_identity_v1, staff_issue_v1, staff_log_v1 | — | MailDataService.enqueue<br>RateService.hit<br>StaffService.identity, issue, log, message |
| C098 | GET /api/commerce/pending | BillingController.pending | BillingService.pending | BillingRepository.pending | commerce.billing_pending_v1 | — | BillingService.pending |
| C099 | GET /api/commerce/plan-copy | PlanCopy.published | ApprovalService.published | ApprovalRepository.published | commerce.approval_published_v1 | — | ApprovalService.published |
| C100 | GET /api/commerce/registration | Registration.availability | RegistrationService.availability, available | — | — | — | — |
| C101 | POST /api/commerce/registration/code | Registration.start | MailDataService.enqueue<br>RateService.hit<br>RegistrationService.available, start<br>RegistrationTransactions.enqueue, fingerprint, issue, limit, throttle | MailRepository.enqueue<br>RateRepository.hit<br>RegistrationRepository.issue, known, legacy | commerce.mail_enqueue_v1, rate_hit_v1, registration_issue_v1, registration_known_v1, registration_legacy_v1 | — | MailDataService.enqueue<br>RateService.hit<br>RegistrationTransactions.enqueue, fingerprint, issue, limit, throttle |
| C102 | POST /api/commerce/registration/confirm | Registration.confirm | MailDataService.enqueue<br>RegistrationService.confirm<br>RegistrationTransactions.enqueue, fingerprint, save, verify<br>SessionService.end | AccountRepository.end<br>MailRepository.enqueue<br>RegistrationRepository.attempt, change, consume, create, known, legacy, legacychange, lock, marketing, reserve, reset, used | commerce.mail_enqueue_v1, registration_attempt_v1, registration_change_v1, registration_consume_v1, registration_create_v1, registration_known_v1, registration_legacy_v1, registration_legacychange_v1, registration_lock_v1, registration_marketing_v1, registration_reserve_v1, registration_reset_v1, registration_used_v1<br>portal_v2.account_end_v1 | — | MailDataService.enqueue<br>RegistrationTransactions.enqueue, fingerprint, save, verify<br>SessionService.end |
| C103 | POST /api/commerce/settlements | CommerceController.settled | EnrollmentService.changed, decide, field, history, inbox, notice, open, pending<br>MailDataService.enqueue<br>OpeningService.settle<br>OrderService.link, setup, workspace<br>ProvisioningService.afterReceipt, tryActivate<br>SettlementService.activate, activateLocked, allocated, apply, field, instant, receive, review | BillingRepository.expire<br>EnrollmentRepository.decision, existing, failure, history, lock, notice, paid, pending, profile, register, seed, trial, year<br>MailRepository.enqueue<br>OrderRepository.books, count, parent, recovery, scope, setup<br>SettlementRepository.activate, allocated, apply, clock, link, order, register, review, workspace | commerce.billing_expire_v1, enrollment_decision_v1, enrollment_existing_v1, enrollment_failure_v1, enrollment_history_v1, enrollment_lock_v1, enrollment_notice_v1, enrollment_paid_v1, enrollment_pending_v1, enrollment_profile_v1, enrollment_register_v1, enrollment_seed_v1, enrollment_trial_v1, enrollment_year_v1, mail_enqueue_v1, order_books_v1, order_count_v1, order_parent_v1, order_recovery_v1, order_scope_v1, order_setup_v1, settlement_activate_v1, settlement_allocated_v1, settlement_apply_v1, settlement_clock_v1, settlement_link_v1, settlement_order_v1, settlement_register_v1, settlement_review_v1, settlement_workspace_v1 | — | EnrollmentService.changed, decide, field, history, inbox, notice, open, pending<br>MailDataService.enqueue<br>OrderService.link, setup, workspace<br>ProvisioningService.afterReceipt<br>SettlementService.activate, activateLocked, allocated, apply, field, instant, receive, review |
| C104 | POST /api/commerce/signup/orders | CommercePartners.place | BillingService.checked, create<br>OrderService.buyer, checkout, field, legacyTotal, matches, phone, place, quote, stamp, workspace<br>SignupService.checkDigit, checkLater, create, inspect, join, mst, openBlockers, prepare | BillingRepository.create, expire<br>OrderRepository.finish, insertorder, offer, pending, prior, recovery, scope, stamp<br>SignupRepository.checks, email, lock, notice, offer, pending, savepaid, savetrial, spaces, trial | commerce.billing_create_v1, billing_expire_v1, order_finish_v1, order_insertorder_v1, order_offer_v1, order_pending_v1, order_prior_v1, order_recovery_v1, order_scope_v1, order_stamp_v1, signup_checks_v1, signup_email_v1, signup_lock_v1, signup_notice_v1, signup_offer_v1, signup_pending_v1, signup_savepaid_v1, signup_savetrial_v1, signup_spaces_v1, signup_trial_v1 | — | BillingService.checked, create<br>OrderService.buyer, checkout, field, legacyTotal, matches, phone, place, quote, stamp, workspace<br>SignupService.create |
| C105 | POST /api/commerce/signup/trial | BookEnrollment.trial | BillingService.checked, create<br>EnrollmentService.changed, decide, field, history, inbox, notice, open, pending<br>MailDataService.enqueue<br>OpeningService.settle<br>OrderService.buyer, checkout, field, legacyTotal, link, matches, phone, place, quote, setup, stamp, workspace<br>SignupService.checkDigit, checkLater, create, inspect, join, mst, openBlockers, prepare, status | BillingRepository.create, expire<br>EnrollmentRepository.decision, existing, failure, history, lock, notice, paid, pending, profile, register, seed, trial, year<br>MailRepository.enqueue<br>OrderRepository.books, count, finish, insertorder, offer, parent, pending, prior, recovery, scope, setup, stamp<br>SignupRepository.checks, email, lock, notice, offer, pending, savepaid, savetrial, spaces, status, trial | commerce.billing_create_v1, billing_expire_v1, enrollment_decision_v1, enrollment_existing_v1, enrollment_failure_v1, enrollment_history_v1, enrollment_lock_v1, enrollment_notice_v1, enrollment_paid_v1, enrollment_pending_v1, enrollment_profile_v1, enrollment_register_v1, enrollment_seed_v1, enrollment_trial_v1, enrollment_year_v1, mail_enqueue_v1, order_books_v1, order_count_v1, order_finish_v1, order_insertorder_v1, order_offer_v1, order_parent_v1, order_pending_v1, order_prior_v1, order_recovery_v1, order_scope_v1, order_setup_v1, order_stamp_v1, signup_checks_v1, signup_email_v1, signup_lock_v1, signup_notice_v1, signup_offer_v1, signup_pending_v1, signup_savepaid_v1, signup_savetrial_v1, signup_spaces_v1, signup_status_v1, signup_trial_v1 | — | BillingService.checked, create<br>EnrollmentService.changed, decide, field, history, inbox, notice, open, pending<br>MailDataService.enqueue<br>OrderService.buyer, checkout, field, legacyTotal, link, matches, phone, place, quote, setup, stamp, workspace<br>SignupService.create |
| C106 | GET /api/commerce/tax/{tax} | CommercePartners.lookup | SignupService.find | — | — | — | — |
| C107 | GET /api/commerce/terms/{version} | BillingController.terms | BillingService.checked, terms | BillingRepository.terms | commerce.billing_terms_v1 | — | BillingService.checked, terms |
| C108 | GET /api/commerce/unit-status | BillingController.unitStatus | BillingService.checked, status | BillingRepository.status | commerce.billing_status_v1 | — | BillingService.checked, status |
| C109 | GET /api/commerce/workspaces | BillingController.spaces | BillingService.spaces | BillingRepository.spaces | commerce.billing_spaces_v1 | — | BillingService.spaces |
| C110 | POST /api/commerce/workspaces | BillingController.create | BillingService.checked, create | BillingRepository.create | commerce.billing_create_v1 | — | BillingService.checked, create |
| C111 | GET /api/commerce/workspaces/{wid} | BillingController.billing | BillingService.billing | BillingRepository.amendments, cases, claims, expire, mails, member, notices, orders, payments, profile, quotes, requests, seen, units, usage | commerce.billing_amendments_v1, billing_cases_v1, billing_claims_v1, billing_expire_v1, billing_mails_v1, billing_member_v1, billing_notices_v1, billing_orders_v1, billing_payments_v1, billing_profile_v1, billing_quotes_v1, billing_requests_v1, billing_seen_v1, billing_units_v1, billing_usage_v1 | — | BillingService.billing |
| C112 | POST /api/commerce/workspaces/{wid}/book-requests | BookEnrollment.apply | EnrollmentService.apply, field, history, inbox, mode, notice, owner, partial<br>MailDataService.enqueue | EnrollmentRepository.apply, clear, draft, history, notice, owner<br>MailRepository.enqueue | commerce.enrollment_apply_v1, enrollment_clear_v1, enrollment_draft_v1, enrollment_history_v1, enrollment_notice_v1, enrollment_owner_v1, mail_enqueue_v1 | — | EnrollmentService.apply, field, history, inbox, mode, notice, owner, partial<br>MailDataService.enqueue |
| C113 | POST /api/commerce/workspaces/{wid}/book-requests/{id}/files | BookEnrollment.attach | EnrollmentService.attach, history<br>PaymentService.store | EnrollmentRepository.access, attach, files, history, lock<br>PaymentRepository.store | commerce.enrollment_access_v1, enrollment_attach_v1, enrollment_files_v1, enrollment_history_v1, enrollment_lock_v1, payment_store_v1 | — | EnrollmentService.attach, history<br>PaymentService.store |
| C114 | POST /api/commerce/workspaces/{wid}/book-requests/{id}/reply | BookEnrollment.reply | EnrollmentService.history, reply | EnrollmentRepository.access, alert, history, reply | commerce.enrollment_access_v1, enrollment_alert_v1, enrollment_history_v1, enrollment_reply_v1 | — | EnrollmentService.history, reply |
| C115 | POST /api/commerce/workspaces/{wid}/invitations | CommerceInvites.invite | InvitationService.forbidden, invite<br>MailDataService.enqueue | InvitationRepository.create, manager, member, owner, prior, usage<br>MailRepository.enqueue | commerce.invitation_create_v1, invitation_manager_v1, invitation_member_v1, invitation_owner_v1, invitation_prior_v1, invitation_usage_v1, mail_enqueue_v1 | — | InvitationService.forbidden, invite<br>MailDataService.enqueue |
| C116 | POST /api/commerce/workspaces/{wid}/notices/read | BillingController.read | BillingService.authorize, mark | BillingRepository.mark<br>PaymentRepository.scope | commerce.billing_mark_v1, payment_scope_v1 | — | BillingService.authorize, mark |
| C117 | POST /api/commerce/workspaces/{wid}/orders | BillingController.place | OrderService.buyer, checkout, field, legacyTotal, matches, phone, place, quote, stamp, workspace | BillingRepository.expire<br>OrderRepository.finish, insertorder, offer, pending, prior, recovery, scope, stamp | commerce.billing_expire_v1, order_finish_v1, order_insertorder_v1, order_offer_v1, order_pending_v1, order_prior_v1, order_recovery_v1, order_scope_v1, order_stamp_v1 | — | OrderService.buyer, checkout, field, legacyTotal, matches, phone, place, quote, stamp, workspace |
| C118 | DELETE /api/commerce/workspaces/{wid}/orders/{id} | BillingController.cancel | BillingService.authorize, cancel | BillingRepository.cancel, expire<br>PaymentRepository.scope | commerce.billing_cancel_v1, billing_expire_v1, payment_scope_v1 | — | BillingService.authorize, cancel |
| C119 | POST /api/commerce/workspaces/{wid}/orders/{id}/claims | Payments.claim | PaymentService.claim, order, remaining, scope, store<br>RateService.hit | PaymentRepository.claim, order, scope, store<br>RateRepository.hit | commerce.payment_claim_v1, payment_order_v1, payment_scope_v1, payment_store_v1, rate_hit_v1 | — | PaymentService.claim, order, remaining, scope, store<br>RateService.hit |
| C120 | POST /api/commerce/workspaces/{wid}/orders/{id}/gateway | CommercePartners.checkout | SignupService.checkout | SignupRepository.gateway | commerce.signup_gateway_v1 | — | — |
| C121 | GET /api/commerce/workspaces/{wid}/orders/{id}/print | Payments.print | CompanyService.details<br>PaymentService.order, print, scope | PaymentRepository.buyer, order, receipts, scope | commerce.payment_buyer_v1, payment_order_v1, payment_receipts_v1, payment_scope_v1 | — | PaymentService.order, print, scope |
| C122 | GET /api/commerce/workspaces/{wid}/orders/{id}/qr.png | Payments.qr | PaymentService.order, qr, remaining, scope | PaymentRepository.order, scope | commerce.payment_order_v1, payment_scope_v1 | — | PaymentService.order, qr, remaining, scope |
| C123 | POST /api/commerce/workspaces/{wid}/quotes/{id}/accept | Quotes.accept | OrderService.stamp<br>ProposalService.accept, history | OrderRepository.stamp<br>ProposalRepository.accept, buyer, contact, member, offer, pending, place, quote, space, units | commerce.order_stamp_v1, proposal_accept_v1, proposal_buyer_v1, proposal_contact_v1, proposal_member_v1, proposal_offer_v1, proposal_pending_v1, proposal_place_v1, proposal_quote_v1, proposal_space_v1, proposal_units_v1 | — | OrderService.stamp<br>ProposalService.accept, history |
| C124 | POST /api/commerce/workspaces/{wid}/requests | CommercialOperations.request | ProviderService.create, field, uuid | ProviderRepository.create, expired, invoice, member | commerce.provider_create_v1, provider_expired_v1, provider_invoice_v1, provider_member_v1 | — | ProviderService.create, field, uuid |
| C125 | POST /api/commerce/workspaces/{wid}/requests/{id} | CommercialOperations.updateCase | ProviderService.field, transition | ProviderRepository.lockmember, transition | commerce.provider_lockmember_v1, provider_transition_v1 | — | ProviderService.field, transition |
| C126 | GET /api/commerce/workspaces/{wid}/setup-draft | BookEnrollment.readDraft | EnrollmentService.draft, owner | EnrollmentRepository.draft, owner | commerce.enrollment_draft_v1, enrollment_owner_v1 | — | EnrollmentService.draft, owner |
| C127 | PUT /api/commerce/workspaces/{wid}/setup-draft | BookEnrollment.saveDraft | EnrollmentService.draft, owner, partial, save | EnrollmentRepository.draft, owner, save | commerce.enrollment_draft_v1, enrollment_owner_v1, enrollment_save_v1 | — | EnrollmentService.draft, owner, partial, save |
| C128 | POST /api/commerce/workspaces/{wid}/units | BillingController.unit | OrderService.link, setup, workspace | OrderRepository.books, count, parent, scope, setup | commerce.order_books_v1, order_count_v1, order_parent_v1, order_scope_v1, order_setup_v1 | — | OrderService.link, setup, workspace |
| C129 | PUT /api/commerce/workspaces/{wid}/units/{mst}/assignment | BookAssignments.assign | BookService.assign, field, managed | BookRepository.assign, manage, target | commerce.book_assign_v1, book_manage_v1, book_target_v1 | — | BookService.assign, field, managed |
| C130 | GET /api/commerce/workspaces/{wid}/units/{mst}/export | BookExport.export | BookAccessService.book<br>ExportService.authorize, export | BookAccessRepository.book<br>BookRepository.export, manager | commerce.book_export_v1, book_manager_v1<br>portal_v2.access_book_v1 | — | BookAccessService.book<br>ExportService.authorize, export |
| C131 | PUT /api/commerce/workspaces/{wid}/units/{mst}/period | BookAssignments.period | BookService.managed, period | BookRepository.manage, period | commerce.book_manage_v1, book_period_v1 | — | BookService.managed, period |
| C132 | POST /api/core/get-list-data | CoreController.list | CoreService.list | CoreRepository.list, partnerOptions | portal_v2.partner_options_v1<br>public.sp_core_get_list_data_by_user | — | CoreService.list |
| C133 | POST /api/core/upsert-tax-doc | CoreController.upsert | CoreService.upsert<br>VoucherService.bad, date, enabled, legacy, scalar, scope, stockNumber, submit, validate, validateHeader, validateStock | CoreRepository.upsert<br>VoucherRepository.enabled, submit | portal_v2.review_enabled_v1, review_submit_v1<br>public.sp_core_insert_tax_docs_by_user_output | — | CoreService.upsert<br>VoucherService.bad, date, enabled, legacy, scalar, scope, stockNumber, submit, validate, validateHeader, validateStock |
| C134 | GET /api/dm/accounts | AccountLookupController.catalog | CateService.accounts | CateRepository.accounts | portal_v2.lookup_accounts_v1 | — | CateService.accounts |
| C135 | GET /api/dm/accounts/details | AccountLookupController.details | CateService.details | CateRepository.details | portal_v2.lookup_details_v1 | — | CateService.details |
| C136 | GET /api/dm/accounts/template-new | CatalogTransfer.template | CatalogGuard.mayEditChart<br>TransferService.template | CatalogAccessRepository.chart<br>TransferRepository.missing, template | portal_v2.catalog_missing_v1, catalog_template_v1, chart_access_v1 | — | CatalogGuard.mayEditChart<br>TransferService.template |
| C137 | POST /api/dm/accounts/template-new | CatalogTransfer.add | CatalogGuard.mayEditChart<br>TransferService.add, error | CatalogAccessRepository.chart<br>TransferRepository.add, template | portal_v2.catalog_add_v1, catalog_template_v1, chart_access_v1 | — | CatalogGuard.mayEditChart<br>TransferService.add, error |
| C138 | POST /api/dm/copy | CatalogTransfer.copy | BookAccessService.unit<br>CatalogGuard.mayEditChart<br>TransferService.copy, error | BookAccessRepository.unit<br>CatalogAccessRepository.chart<br>TransferRepository.copy | portal_v2.access_unit_v1, catalog_copy_v1, chart_access_v1 | — | BookAccessService.unit<br>CatalogGuard.mayEditChart<br>TransferService.copy, error |
| C139 | GET /api/dm/copy-sources | CatalogTransfer.sources | TransferService.sources | TransferRepository.sources | portal_v2.catalog_sources_v1 | — | TransferService.sources |
| C140 | POST /api/dm/get-list | CateController.list | CateService.bounded, read, scoped | CateRepository.balance, employeeSearch, list, partnerSearch, search | portal_v2.employee_search_v1, partner_search_v1<br>public.sp_cate_get_list_data, sp_cate_search, sp_tbldmtaikhoan_chitiet_get_balance | — | CateService.bounded, read, scoped |
| C141 | POST /api/dm/search | CateController.search | CateService.bounded, read, scoped | CateRepository.balance, employeeSearch, list, partnerSearch, search | portal_v2.employee_search_v1, partner_search_v1<br>public.sp_cate_get_list_data, sp_cate_search, sp_tbldmtaikhoan_chitiet_get_balance | — | CateService.bounded, read, scoped |
| C142 | POST /api/dm/taikhoan-chitiet/get-balance | CateController.balance | CateService.bounded, read, scoped | CateRepository.balance, employeeSearch, list, partnerSearch, search | portal_v2.employee_search_v1, partner_search_v1<br>public.sp_cate_get_list_data, sp_cate_search, sp_tbldmtaikhoan_chitiet_get_balance | — | CateService.bounded, read, scoped |
| C143 | POST /api/dm/taikhoan/update-balance | CateController.opening | CatalogGuard.assetCodeTaken, mayEditChart<br>CateService.badRequest, partnerAnswer, partnerRefusal, saveEmployee, scoped, upsertPartner, write | CatalogAccessRepository.asset, chart<br>CateRepository.employeeSave, opening, partnerRoles, partnerSave, partnerStatus, status, syncPartnerProfile, update, upsert | portal_v2.asset_taken_v1, chart_access_v1, employee_save_v1, partner_profile_sync_v1, partner_roles_v1, partner_save_v1, partner_status_v1<br>public.sp_cate_update, sp_cate_update_status, sp_cate_upsert, sp_tbldmtaikhoan_update_balance | — | CatalogGuard.assetCodeTaken, mayEditChart<br>CateService.badRequest, partnerAnswer, partnerRefusal, saveEmployee, scoped, upsertPartner, write |
| C144 | POST /api/dm/update | CateController.update | CatalogGuard.assetCodeTaken, mayEditChart<br>CateService.badRequest, partnerAnswer, partnerRefusal, saveEmployee, scoped, upsertPartner, write | CatalogAccessRepository.asset, chart<br>CateRepository.employeeSave, opening, partnerRoles, partnerSave, partnerStatus, status, syncPartnerProfile, update, upsert | portal_v2.asset_taken_v1, chart_access_v1, employee_save_v1, partner_profile_sync_v1, partner_roles_v1, partner_save_v1, partner_status_v1<br>public.sp_cate_update, sp_cate_update_status, sp_cate_upsert, sp_tbldmtaikhoan_update_balance | — | CatalogGuard.assetCodeTaken, mayEditChart<br>CateService.badRequest, partnerAnswer, partnerRefusal, saveEmployee, scoped, upsertPartner, write |
| C145 | POST /api/dm/update-status | CateController.status | CatalogGuard.assetCodeTaken, mayEditChart<br>CateService.badRequest, partnerAnswer, partnerRefusal, saveEmployee, scoped, upsertPartner, write | CatalogAccessRepository.asset, chart<br>CateRepository.employeeSave, opening, partnerRoles, partnerSave, partnerStatus, status, syncPartnerProfile, update, upsert | portal_v2.asset_taken_v1, chart_access_v1, employee_save_v1, partner_profile_sync_v1, partner_roles_v1, partner_save_v1, partner_status_v1<br>public.sp_cate_update, sp_cate_update_status, sp_cate_upsert, sp_tbldmtaikhoan_update_balance | — | CatalogGuard.assetCodeTaken, mayEditChart<br>CateService.badRequest, partnerAnswer, partnerRefusal, saveEmployee, scoped, upsertPartner, write |
| C146 | POST /api/dm/upsert | CateController.upsert | CatalogGuard.assetCodeTaken, mayEditChart<br>CateService.badRequest, partnerAnswer, partnerRefusal, saveEmployee, scoped, upsertPartner, write | CatalogAccessRepository.asset, chart<br>CateRepository.employeeSave, opening, partnerRoles, partnerSave, partnerStatus, status, syncPartnerProfile, update, upsert | portal_v2.asset_taken_v1, chart_access_v1, employee_save_v1, partner_profile_sync_v1, partner_roles_v1, partner_save_v1, partner_status_v1<br>public.sp_cate_update, sp_cate_update_status, sp_cate_upsert, sp_tbldmtaikhoan_update_balance | — | CatalogGuard.assetCodeTaken, mayEditChart<br>CateService.badRequest, partnerAnswer, partnerRefusal, saveEmployee, scoped, upsertPartner, write |
| C147 | GET /api/dm/{catalog}/columns | CatalogTransfer.columns | TransferService.columns, error | — | — | — | TransferService.columns, error |
| C148 | GET /api/dm/{catalog}/export | CatalogTransfer.export | TransferService.columns, error, export | TransferRepository.export | portal_v2.catalog_export_v1 | — | TransferService.columns, error, export |
| C149 | POST /api/dm/{catalog}/import | CatalogTransfer.save | CatalogGuard.assetCodeTaken, mayEditChart<br>TransferService.error, issue, key, label, parse, roles, save | CatalogAccessRepository.asset, chart<br>TransferRepository.existing, references, write | portal_v2.asset_taken_v1, catalog_existing_v1, catalog_references_v1, catalog_write_v1, chart_access_v1 | — | CatalogGuard.assetCodeTaken, mayEditChart<br>TransferService.error, issue, key, label, parse, roles, save |
| C150 | POST /api/integrations/invoices | InvoiceConnections.receiveExternal | BookAccessService.book<br>InvoiceReceiptService.digest, error, invalid, receive, receiveFromConnection, scoped | BookAccessRepository.book<br>InvoiceReceiptRepository.count, lock, receive | portal_v2.access_book_v1, connection_count_v1, connection_lock_v1, invoice_receive_v1 | — | BookAccessService.book<br>InvoiceReceiptService.digest, error, invalid, receive, receiveFromConnection, scoped |
| C151 | GET /api/portal/access/history | UnitAccessChanges.history | MembershipService.error, history | MembershipRepository.history, scope | portal_v2.membership_history_v1, membership_scope_v1 | — | MembershipService.error, history |
| C152 | POST /api/portal/access/leave | UnitAccessChanges.leave | MembershipService.error, leave | MembershipRepository.leave, scope | portal_v2.membership_leave_v1, membership_scope_v1 | — | MembershipService.error, leave |
| C153 | DELETE /api/portal/access/people | UnitController.revoke | UnitService.error, revoke, scoped | UnitRepository.role | portal_v2.unit_role_v1 | — | UnitService.error, revoke, scoped |
| C154 | GET /api/portal/access/people | PortalActionController.people | PortalActionService.allowed, error, people | PortalActionRepository.people | portal_v2.people_v1 | — | PortalActionService.allowed, error, people |
| C155 | PUT /api/portal/access/people | UnitController.grant | UnitService.error, grant, scoped | UnitRepository.role | portal_v2.unit_role_v1 | — | UnitService.error, grant, scoped |
| C156 | GET /api/portal/access/periods | PortalActionController.periods | PortalActionService.allowed, error, periods | PortalActionRepository.periods | portal_v2.periods_v1 | — | PortalActionService.allowed, error, periods |
| C157 | PUT /api/portal/access/profile | UnitController.profile | UnitService.error, profile, scoped | UnitRepository.profile | portal_v2.unit_profile_v1 | — | UnitService.error, profile, scoped |
| C158 | POST /api/portal/access/transfer | UnitAccessChanges.transfer | MembershipService.digest, error, target, transfer | MembershipRepository.attempt, scope, transfer | portal_v2.membership_attempt_v1, membership_scope_v1, membership_transfer_v1 | — | MembershipService.digest, error, target, transfer |
| C159 | POST /api/portal/access/transfer/code | UnitAccessChanges.issue | MembershipService.digest, error, issue, target | MembershipRepository.issue, scope | portal_v2.membership_issue_v1, membership_scope_v1 | — | MembershipService.digest, error, issue, target |
| C160 | GET /api/portal/access/units | PortalActionController.units | PortalActionService.units | PortalActionRepository.units | portal_v2.units_v1 | — | PortalActionService.units |
| C161 | POST /api/portal/access/units | UnitController.create | UnitService.create, error, scoped | UnitRepository.create | portal_v2.unit_create_v1 | — | UnitService.create, error, scoped |
| C162 | POST /api/portal/access/users | PortalUserAdmin.create | PortalUserService.create | UnitRepository.createUser | portal_v2.user_create_v1 | — | PortalUserService.create |
| C163 | GET /api/portal/access/workload | PortalController.workload | PortalReadService.error, workload | PortalReadRepository.workload | portal_v2.workload_v1 | — | PortalReadService.error, workload |
| C164 | POST /api/portal/connections/keys | InvoiceConnections.create | InvoiceReceiptService.create, digest, error, invalid, scoped | InvoiceReceiptRepository.create | portal_v2.connection_create_v1 | — | InvoiceReceiptService.create, digest, error, invalid, scoped |
| C165 | DELETE /api/portal/connections/keys/{id} | InvoiceConnections.revoke | InvoiceReceiptService.error, revoke, scoped | InvoiceReceiptRepository.revoke | portal_v2.connection_revoke_v1 | — | InvoiceReceiptService.error, revoke, scoped |
| C166 | GET /api/portal/connections/list | InvoiceConnections.list | InvoiceReceiptService.error, list, scoped | InvoiceReceiptRepository.list | portal_v2.connection_list_v1 | — | InvoiceReceiptService.error, list, scoped |
| C167 | POST /api/portal/inbox/draft | PortalActionController.draft | PortalActionService.allowed, draft, error, first | PortalActionRepository.draft | portal_v2.invoice_draft_v1 | — | PortalActionService.allowed, draft, error, first |
| C168 | POST /api/portal/inbox/import | InvoiceConnections.receive | InvoiceReceiptService.error, invalid, receive, scoped | InvoiceReceiptRepository.receive | portal_v2.invoice_receive_v1 | — | InvoiceReceiptService.error, invalid, receive, scoped |
| C169 | GET /api/portal/notices | CustomerNotices.list | NoticeService.groups, list | NoticeRepository.list | portal_v2.notice_list_v1 | — | NoticeService.groups, list |
| C170 | PUT /api/portal/notices/muted | CustomerNotices.mute | NoticeService.groups, mute | NoticeRepository.mute | portal_v2.notice_mute_v1 | — | NoticeService.groups, mute |
| C171 | POST /api/portal/notices/read | CustomerNotices.read | NoticeService.read | NoticeRepository.read | portal_v2.notice_read_v1 | — | NoticeService.read |
| C172 | GET /api/portal/onboarding | PortalOnboarding.state | OnboardingService.checklist, state | OnboardingRepository.state | portal_v2.onboarding_state_v1 | — | OnboardingService.checklist, state |
| C173 | POST /api/portal/onboarding/seed-catalog | PortalOnboarding.seed | OnboardingService.checklist, seed | OnboardingRepository.seed, state | portal_v2.onboarding_seed_v1, onboarding_state_v1 | — | OnboardingService.checklist, seed |
| C174 | POST /api/portal/onboarding/steps/{step} | PortalOnboarding.mark | OnboardingService.checklist, mark | OnboardingRepository.mark | portal_v2.onboarding_mark_v1 | — | OnboardingService.checklist, mark |
| C175 | GET /api/portal/opening | OpeningBalances.state | OpeningService.checks, dec, info, money, rows, state | OpeningRepository.rows, state | portal_v2.opening_rows_v1, opening_state_v1 | — | OpeningService.checks, dec, info, money, rows, state |
| C176 | POST /api/portal/opening/lock | OpeningBalances.lock | OpeningService.change, checks, dec, error, info, money, rows, text | OpeningRepository.change, rollup, rows, state | portal_v2.opening_change_v1, opening_rollup_v1, opening_rows_v1, opening_state_v1 | — | OpeningService.change, checks, dec, error, info, money, rows, text |
| C177 | POST /api/portal/opening/unlock | OpeningBalances.unlock | OpeningService.change, checks, dec, error, info, money, rows, text | OpeningRepository.change, rollup, rows, state | portal_v2.opening_change_v1, opening_rollup_v1, opening_rows_v1, opening_state_v1 | — | OpeningService.change, checks, dec, error, info, money, rows, text |
| C178 | GET /api/portal/opening/{tab}/columns | OpeningBalances.columns | — | — | — | — | — |
| C179 | GET /api/portal/opening/{tab}/export | OpeningBalances.export | OpeningService.export, info | OpeningRepository.rows, state | portal_v2.opening_rows_v1, opening_state_v1 | — | OpeningService.export, info |
| C180 | POST /api/portal/opening/{tab}/import | OpeningBalances.save | OpeningService.amount, error, info, rows, save, text | OpeningRepository.counts, rollup, rows, save, state | portal_v2.opening_counts_v1, opening_rollup_v1, opening_rows_v1, opening_save_v1, opening_state_v1 | — | OpeningService.amount, error, info, rows, save, text |
| C181 | GET /api/portal/periods | BookPeriods.list | BookAccessService.unit<br>PeriodService.list, manager | BookAccessRepository.unit<br>PeriodRepository.log, months | portal_v2.access_unit_v1, period_log_v1, period_months_v1 | — | BookAccessService.unit<br>PeriodService.list, manager |
| C182 | POST /api/portal/periods/lock | BookPeriods.lock | BookAccessService.unit<br>PeriodService.change, manager | BookAccessRepository.unit<br>PeriodRepository.change | portal_v2.access_unit_v1, period_change_v1 | — | BookAccessService.unit<br>PeriodService.change, manager |
| C183 | POST /api/portal/periods/unlock | BookPeriods.unlock | BookAccessService.unit<br>PeriodService.change, manager | BookAccessRepository.unit<br>PeriodRepository.change | portal_v2.access_unit_v1, period_change_v1 | — | BookAccessService.unit<br>PeriodService.change, manager |
| C184 | POST /api/portal/shares | PortalActionController.share | PortalActionService.allowed, error, first, share | PortalActionRepository.share | portal_v2.share_create_v1 | — | PortalActionService.allowed, error, first, share |
| C185 | GET /api/portal/shares/mine | PortalActionController.mine | PortalActionService.allowed, error, mine | PortalActionRepository.mine | portal_v2.share_list_v1 | — | PortalActionService.allowed, error, mine |
| C186 | DELETE /api/portal/shares/{id} | PortalActionController.revoke | PortalActionService.allowed, error, revoke | PortalActionRepository.revoke | portal_v2.share_revoke_v1 | — | PortalActionService.allowed, error, revoke |
| C187 | GET /api/portal/shares/{id} | PortalActionController.shared | PortalActionService.allowed, error, first, shared | PortalActionRepository.shared | portal_v2.share_read_v1 | — | PortalActionService.allowed, error, first, shared |
| C188 | GET /api/portal/voucher-reviews | VoucherReview.queue | VoucherService.queue, scope | VoucherRepository.queue | portal_v2.review_queue_v1 | — | VoucherService.queue, scope |
| C189 | POST /api/portal/voucher-reviews | VoucherReview.submit | VoucherService.bad, scalar, scope, stockNumber, submit, validate, validateHeader, validateStock | VoucherRepository.submit | portal_v2.review_submit_v1 | — | VoucherService.bad, scalar, scope, stockNumber, submit, validate, validateHeader, validateStock |
| C190 | PUT /api/portal/voucher-reviews/assignment | VoucherReview.assign | VoucherService.assign, bad, scalar, scope | VoucherRepository.assign | portal_v2.review_assign_v1 | — | VoucherService.assign, bad, scalar, scope |
| C191 | PUT /api/portal/voucher-reviews/period | VoucherReview.period | VoucherService.bad, period, scalar, scope | VoucherRepository.period | portal_v2.review_period_v1 | — | VoucherService.bad, period, scalar, scope |
| C192 | POST /api/portal/voucher-reviews/{id} | VoucherReview.decide | VoucherService.bad, decide, scalar, scope | VoucherRepository.decide | portal_v2.review_decide_v1 | — | VoucherService.bad, decide, scalar, scope |
| C193 | GET /api/portal/vouchers/{id}/history | BookPeriods.history | PeriodService.history | PeriodRepository.history | portal_v2.voucher_history_v1 | — | PeriodService.history |
| C194 | GET /api/portal/work/{category} | WorkspaceController.list | WorkspaceService.error, list, scope | WorkspaceRepository.list | portal_v2.work_list_v1 | — | WorkspaceService.error, list, scope |
| C195 | DELETE /api/portal/work/{category}/{id} | WorkspaceController.remove | WorkspaceService.error, remove, scope | WorkspaceRepository.remove | portal_v2.work_remove_v1 | — | WorkspaceService.error, remove, scope |
| C196 | PUT /api/portal/work/{category}/{id} | WorkspaceController.save | WorkspaceService.error, save, scope | WorkspaceRepository.save | portal_v2.work_save_v1 | — | WorkspaceService.error, save, scope |
| C197 | GET /api/portal/{view} | PortalController.read | PortalReadService.complete, error, read | PortalReadRepository.read, taxableGoods, voucherCounts, voucherKinds, voucherList | portal_v2.read_view_v1, taxable_goods_v1, voucher_counts_v1, voucher_kinds_v1, voucher_list_v1 | — | PortalReadService.complete, error, read |
| C198 | SCHEDULED digest | OperationsDigest.digest | CashDeskService.digest, node<br>MailDataService.enqueue | CashDeskRepository.tasks, waiting<br>MailRepository.enqueue | commerce.cashdesk_tasks_v1, cashdesk_waiting_v1, mail_enqueue_v1 | — | CashDeskService.digest<br>MailDataService.enqueue |
| C199 | SCHEDULED retry | Provisioning.retry | EnrollmentService.changed, decide, field, history, inbox, notice, open, pending<br>MailDataService.enqueue<br>OpeningService.settle<br>OrderService.link, setup, workspace<br>ProvisioningService.retry, tryActivate<br>SettlementService.activate, activateLocked, books, instant, reminders | EnrollmentRepository.decision, existing, failure, history, lock, notice, paid, pending, profile, register, seed, trial, year<br>MailRepository.enqueue<br>OrderRepository.books, count, parent, recovery, scope, setup<br>SettlementRepository.activate, books, clock, notices, order, pending, workspace | commerce.enrollment_decision_v1, enrollment_existing_v1, enrollment_failure_v1, enrollment_history_v1, enrollment_lock_v1, enrollment_notice_v1, enrollment_paid_v1, enrollment_pending_v1, enrollment_profile_v1, enrollment_register_v1, enrollment_seed_v1, enrollment_trial_v1, enrollment_year_v1, mail_enqueue_v1, order_books_v1, order_count_v1, order_parent_v1, order_recovery_v1, order_scope_v1, order_setup_v1, settlement_activate_v1, settlement_books_v1, settlement_clock_v1, settlement_notices_v1, settlement_order_v1, settlement_pending_v1, settlement_workspace_v1 | — | EnrollmentService.changed, decide, field, history, inbox, notice, open, pending<br>MailDataService.enqueue<br>OrderService.link, setup, workspace<br>SettlementService.activate, activateLocked, books, instant, reminders |
| C200 | SCHEDULED urgent | MailQueueJob.urgent | CompanyService.details<br>MailDataService.lookup<br>QueueService.deliver, quota | MailRepository.lookup<br>QueueRepository.finish, next, quota | commerce.mail_applicant_v1, mail_books_v1, mail_claim_v1, mail_claimed_v1, mail_entry_v1, mail_invite_v1, mail_invoice_v1, mail_order_v1, mail_organization_v1, mail_quote_v1, mail_ready_v1, mail_receipt_v1, mail_recipient_v1, mail_rejection_v1, mail_request_v1, mail_unit_v1, mail_workspace_v1, queue_finish_v1, queue_next_v1, queue_quota_v1 | — | MailDataService.lookup<br>QueueService.deliver, quota |
| C201 | SCHEDULED rest | MailQueueJob.rest | CompanyService.details<br>MailDataService.lookup<br>QueueService.cleanup, deliver, quota | MailRepository.lookup<br>QueueRepository.cleanup, finish, next, quota | commerce.mail_applicant_v1, mail_books_v1, mail_claim_v1, mail_claimed_v1, mail_entry_v1, mail_invite_v1, mail_invoice_v1, mail_order_v1, mail_organization_v1, mail_quote_v1, mail_ready_v1, mail_receipt_v1, mail_recipient_v1, mail_rejection_v1, mail_request_v1, mail_unit_v1, mail_workspace_v1, queue_cleanup_v1, queue_finish_v1, queue_next_v1, queue_quota_v1 | — | MailDataService.lookup<br>QueueService.cleanup, deliver, quota |
| C202 | POST /api/commerce/cash/{mst}/dues | HouseholdCash.due | BookService.access, due, field, invalid, prepare | BookRepository.access, due, lock | commerce.book_access_v1, book_due_v1, book_lock_v1 | — | BookService.access, due, field, invalid, prepare |
| C203 | GET /api/portal/settings/vouchers | VoucherSettingController.get | VoucherSettingService.get, scope | VoucherSettingRepository.get | portal_v2.voucher_setting_get_v1 | — | VoucherSettingService.get, scope |
| C204 | PUT /api/portal/settings/vouchers | VoucherSettingController.save | VoucherSettingService.save, scope | VoucherSettingRepository.save | portal_v2.voucher_setting_save_v1 | — | VoucherSettingService.save, scope |
| C205 | POST /api/portal/voucher-reviews/{id}/invoice | VoucherReview.invoice | VoucherService.bad, invoice, scope | VoucherRepository.invoice | portal_v2.review_invoice_v1 | — | VoucherService.bad, invoice, scope |
| C206 | GET /api/portal/partner-merges | PartnerMergeController.list | PartnerMergeService.list, params | PartnerMergeRepository.list | portal_v2.partner_merge_list_v1 | — | PartnerMergeService.list, params |
| C207 | POST /api/portal/partner-merges | PartnerMergeController.merge | PartnerMergeService.merge, params | PartnerMergeRepository.merge | portal_v2.partner_merge_v1 | — | PartnerMergeService.merge, params |
| C208 | POST /api/portal/partner-merges/preview | PartnerMergeController.preview | PartnerMergeService.params, preview | PartnerMergeRepository.preview | portal_v2.partner_merge_preview_v1 | — | PartnerMergeService.params, preview |
| C209 | POST /api/portal/partner-merges/{id}/undo | PartnerMergeController.undo | PartnerMergeService.params, undo | PartnerMergeRepository.undo | portal_v2.partner_merge_undo_v1 | — | PartnerMergeService.params, undo |

## Thủ tục và quan hệ được nhắc trực tiếp

Chỉ liệt kê quan hệ có schema trong câu lệnh tĩnh. Function lồng, SQL động, trigger, thủ tục cũ ngoài repo và tác động gián tiếp cần xem thêm trong DB thử. Dùng tên đầy đủ ghép schema với từng tên sau dấu chấm ở bảng trên.

| Procedure | Migration | Quan hệ |
|---|---|---|
| commerce.approval_active_v1 | commerce-approval-v1.sql | commerce.bank_account, staff |
| commerce.approval_banks_v1 | commerce-approval-v1.sql | commerce.bank_account, staff |
| commerce.approval_current_v1 | commerce-approval-v1.sql | commerce.plan_copy, staff |
| commerce.approval_decidebank_v1 | commerce-approval-v1.sql | commerce.bank_account |
| commerce.approval_decideplan_v1 | commerce-approval-v1.sql | commerce.plan_copy |
| commerce.approval_lockbank_v1 | commerce-approval-v1.sql | commerce.bank_account |
| commerce.approval_lockplan_v1 | commerce-approval-v1.sql | commerce.plan_copy |
| commerce.approval_newbank_v1 | commerce-approval-v1.sql | commerce.bank_account |
| commerce.approval_newplan_v1 | commerce-approval-v1.sql | commerce.plan_copy |
| commerce.approval_pending_v1 | commerce-approval-v1.sql | commerce.bank_account, staff |
| commerce.approval_proposed_v1 | commerce-approval-v1.sql | commerce.plan_copy, staff |
| commerce.approval_published_v1 | commerce-approval-v1.sql | commerce.plan_copy |
| commerce.approval_versions_v1 | commerce-approval-v1.sql | commerce.plan_copy, staff |
| commerce.billing_amendments_v1 | commerce-billing-v1.sql | commerce.invoice_amendment, orders |
| commerce.billing_cancel_v1 | commerce-billing-v1.sql | commerce.orders |
| commerce.billing_cases_v1 | commerce-billing-v1.sql | commerce.service_request |
| commerce.billing_catalog_v1 | commerce-billing-v1.sql | commerce.offer |
| commerce.billing_claims_v1 | commerce-billing-v1.sql | commerce.orders, payment_claim |
| commerce.billing_create_v1 | commerce-billing-v1.sql | commerce.membership, workspace |
| commerce.billing_expire_v1 | commerce-billing-v1.sql | commerce.notice, orders |
| commerce.billing_mails_v1 | commerce-billing-v1.sql | commerce.mail_outbox |
| commerce.billing_mark_v1 | commerce-billing-v1.sql | commerce.notice_read |
| commerce.billing_member_v1 | commerce-billing-v1.sql | commerce.membership |
| commerce.billing_notices_v1 | commerce-billing-v1.sql | commerce.notice, workspace |
| commerce.billing_orders_v1 | commerce-billing-v1.sql | commerce.invoice_request, orders |
| commerce.billing_payments_v1 | commerce-billing-v1.sql | commerce.orders, receipt |
| commerce.billing_pending_v1 | commerce-billing-v1.sql | commerce.membership, orders, workspace |
| commerce.billing_profile_v1 | commerce-billing-v1.sql | commerce.billing_profile |
| commerce.billing_quotes_v1 | commerce-billing-v1.sql | commerce.quote |
| commerce.billing_requests_v1 | commerce-billing-v1.sql | commerce.orders, payment_file, unit_request, unit_request_file |
| commerce.billing_seen_v1 | commerce-billing-v1.sql | commerce.notice_read |
| commerce.billing_spaces_v1 | commerce-billing-v1.sql | commerce.membership, trial, workspace |
| commerce.billing_status_v1 | commerce-billing-v1.sql | commerce.membership, unit, workspace<br>portal_v2.unit_access |
| commerce.billing_terms_v1 | commerce-billing-v1.sql | commerce.offer, orders |
| commerce.billing_units_v1 | commerce-billing-v1.sql | commerce.unit<br>portal_v2.unit_access<br>purchase.receipt |
| commerce.billing_usage_v1 | commerce-billing-v1.sql | commerce.invitation, membership, unit, workspace |
| commerce.book_access_v1 | commerce-book-v1.sql | commerce.unit, workspace<br>portal_v2.unit_access |
| commerce.book_assign_v1 | commerce-book-v1.sql | purchase.member, period, unit |
| commerce.book_due_v1 | commerce-book-v1.sql | commerce.household_due |
| commerce.book_dues_v1 | commerce-book-v1.sql | commerce.cash_entry, household_due |
| commerce.book_entry_v1 | commerce-book-v1.sql | commerce.cash_entry |
| commerce.book_export_v1 | commerce-book-v1.sql | portal_v2.work_item<br>purchase.payment, receipt |
| commerce.book_list_v1 | commerce-book-v1.sql | commerce.cash_entry |
| commerce.book_lock_v1 | commerce-book-v1.sql | commerce.cash_period<br>public.tbldmnamtaichinh |
| commerce.book_manage_v1 | commerce-book-v1.sql | commerce.unit, workspace<br>portal_v2.unit_access<br>public.tbldmnamtaichinh |
| commerce.book_manager_v1 | commerce-book-v1.sql | commerce.unit<br>portal_v2.unit_access |
| commerce.book_period_v1 | commerce-book-v1.sql | commerce.cash_period<br>purchase.period |
| commerce.book_remaining_v1 | commerce-book-v1.sql | commerce.cash_entry, household_due |
| commerce.book_target_v1 | commerce-book-v1.sql | portal_v2.unit_access<br>public.k_users |
| commerce.cashdesk_account_v1 | commerce-cashdesk-v1.sql | commerce.bank_account |
| commerce.cashdesk_accounts_v1 | commerce-cashdesk-v1.sql | commerce.bank_account |
| commerce.cashdesk_active_v1 | commerce-cashdesk-v1.sql | commerce.orders |
| commerce.cashdesk_alert_v1 | commerce-cashdesk-v1.sql | commerce.notice |
| commerce.cashdesk_approve_v1 | commerce-cashdesk-v1.sql | commerce.payment_entry |
| commerce.cashdesk_claim_v1 | commerce-cashdesk-v1.sql | commerce.payment_claim |
| commerce.cashdesk_claims_v1 | commerce-cashdesk-v1.sql | commerce.orders, payment_claim, payment_entry<br>public.k_users |
| commerce.cashdesk_done_v1 | commerce-cashdesk-v1.sql | commerce.refund |
| commerce.cashdesk_duplicate_v1 | commerce-cashdesk-v1.sql | commerce.payment_entry_file, payment_file |
| commerce.cashdesk_entries_v1 | commerce-cashdesk-v1.sql | commerce.bank_account, orders, payment_claim, payment_entry, payment_entry_file, payment_file, staff, unit_request<br>public.k_orgs |
| commerce.cashdesk_entry_v1 | commerce-cashdesk-v1.sql | commerce.payment_entry |
| commerce.cashdesk_export_v1 | commerce-cashdesk-v1.sql | commerce.bank_account, orders, payment_claim, payment_entry, payment_entry_file, payment_file, staff, unit_request<br>public.k_orgs |
| commerce.cashdesk_extend_v1 | commerce-cashdesk-v1.sql | commerce.orders |
| commerce.cashdesk_file_v1 | commerce-cashdesk-v1.sql | commerce.payment_entry_file |
| commerce.cashdesk_fullrefund_v1 | commerce-cashdesk-v1.sql | commerce.receipt |
| commerce.cashdesk_history_v1 | commerce-cashdesk-v1.sql | commerce.bank_account, orders, payment_claim, payment_entry, payment_entry_file, payment_file, staff, unit_request<br>public.k_orgs |
| commerce.cashdesk_lockid_v1 | commerce-cashdesk-v1.sql | commerce.orders |
| commerce.cashdesk_lockorder_v1 | commerce-cashdesk-v1.sql | commerce.orders |
| commerce.cashdesk_lockspace_v1 | commerce-cashdesk-v1.sql | commerce.workspace |
| commerce.cashdesk_lookup_v1 | commerce-cashdesk-v1.sql | commerce.offer, orders, workspace |
| commerce.cashdesk_notice_v1 | commerce-cashdesk-v1.sql | commerce.notice |
| commerce.cashdesk_opening_v1 | commerce-cashdesk-v1.sql | commerce.unit_request |
| commerce.cashdesk_prior_v1 | commerce-cashdesk-v1.sql | commerce.payment_entry, receipt, staff |
| commerce.cashdesk_proposed_v1 | commerce-cashdesk-v1.sql | commerce.payment_entry |
| commerce.cashdesk_receipt_v1 | commerce-cashdesk-v1.sql | commerce.receipt |
| commerce.cashdesk_received_v1 | commerce-cashdesk-v1.sql | commerce.receipt |
| commerce.cashdesk_record_v1 | commerce-cashdesk-v1.sql | commerce.payment_entry |
| commerce.cashdesk_refund_v1 | commerce-cashdesk-v1.sql | commerce.refund |
| commerce.cashdesk_refunds_v1 | commerce-cashdesk-v1.sql | commerce.orders, refund |
| commerce.cashdesk_reject_v1 | commerce-cashdesk-v1.sql | commerce.payment_claim |
| commerce.cashdesk_reopen_v1 | commerce-cashdesk-v1.sql | commerce.orders |
| commerce.cashdesk_report_v1 | commerce-cashdesk-v1.sql | commerce.orders, payment_claim |
| commerce.cashdesk_restore_v1 | commerce-cashdesk-v1.sql | commerce.orders, payment_claim |
| commerce.cashdesk_sendback_v1 | commerce-cashdesk-v1.sql | commerce.payment_entry |
| commerce.cashdesk_settled_v1 | commerce-cashdesk-v1.sql | commerce.payment_claim |
| commerce.cashdesk_tasks_v1 | commerce-cashdesk-v1.sql | commerce.service_request, unit_request |
| commerce.cashdesk_used_v1 | commerce-cashdesk-v1.sql | commerce.payment_claim |
| commerce.cashdesk_waiting_v1 | commerce-cashdesk-v1.sql | commerce.orders, payment_claim, payment_entry |
| commerce.cashdesk_workspace_v1 | commerce-cashdesk-v1.sql | commerce.orders |
| commerce.console_activations_v1 | commerce-console-v1.sql | commerce.orders, service_request, workspace |
| commerce.console_alert_v1 | commerce-console-v1.sql | commerce.notice |
| commerce.console_books_v1 | commerce-console-v1.sql | commerce.orders, payment_file, staff, unit_request, unit_request_file, workspace<br>public.k_orgs |
| commerce.console_current_v1 | commerce-console-v1.sql | commerce.invoice_request, orders |
| commerce.console_decide_v1 | commerce-console-v1.sql | commerce.receipt_case |
| commerce.console_grantmanager_v1 | commerce-console-v1.sql | portal_v2.unit_access<br>public.k_orgs, k_users |
| commerce.console_invoices_v1 | commerce-console-v1.sql | commerce.invoice_request, orders, staff, workspace |
| commerce.console_issue_v1 | commerce-console-v1.sql | commerce.invoice_request |
| commerce.console_items_v1 | commerce-console-v1.sql | commerce.staff_notice, staff_notice_read |
| commerce.console_later_v1 | commerce-console-v1.sql | commerce.orders, trial, unit_request, workspace |
| commerce.console_log_v1 | commerce-console-v1.sql | commerce.ops_log, staff |
| commerce.console_mark_v1 | commerce-console-v1.sql | commerce.staff_notice_read |
| commerce.console_notice_v1 | commerce-console-v1.sql | commerce.notice, orders |
| commerce.console_order_v1 | commerce-console-v1.sql | commerce.orders |
| commerce.console_overview_v1 | commerce-console-v1.sql | commerce.invoice_request, orders, payment_claim, payment_entry, receipt, service_request, unit_request |
| commerce.console_pdf_v1 | commerce-console-v1.sql | commerce.invoice_file |
| commerce.console_proposal_v1 | commerce-console-v1.sql | commerce.receipt_case |
| commerce.console_propose_v1 | commerce-console-v1.sql | commerce.receipt_case |
| commerce.console_purchase_v1 | commerce-console-v1.sql | public.k_orgs<br>purchase.unit |
| commerce.console_receipt_v1 | commerce-console-v1.sql | commerce.receipt |
| commerce.console_receipts_v1 | commerce-console-v1.sql | commerce.orders, receipt, receipt_case, workspace |
| commerce.console_refund_v1 | commerce-console-v1.sql | commerce.receipt |
| commerce.console_requests_v1 | commerce-console-v1.sql | commerce.service_request, workspace |
| commerce.console_requeue_v1 | commerce-console-v1.sql | commerce.invoice_request |
| commerce.console_self_v1 | commerce-console-v1.sql | public.k_users |
| commerce.console_started_v1 | commerce-console-v1.sql | commerce.orders |
| commerce.console_status_v1 | commerce-console-v1.sql | commerce.unit_request |
| commerce.console_step_v1 | commerce-console-v1.sql | commerce.service_request |
| commerce.console_unit_v1 | commerce-console-v1.sql | public.k_orgs |
| commerce.console_unread_v1 | commerce-console-v1.sql | commerce.staff_notice, staff_notice_read |
| commerce.console_users_v1 | commerce-console-v1.sql | portal_v2.unit_access<br>public.k_orgs, k_users |
| commerce.console_verify_v1 | commerce-console-v1.sql | commerce.unit_request |
| commerce.enrollment_access_v1 | commerce-enrollment-v1.sql | commerce.membership, unit_request |
| commerce.enrollment_alert_v1 | commerce-enrollment-v1.sql | commerce.staff_notice |
| commerce.enrollment_apply_v1 | commerce-enrollment-v1.sql | commerce.unit_request |
| commerce.enrollment_attach_v1 | commerce-enrollment-v1.sql | commerce.unit_request_file |
| commerce.enrollment_cases_v1 | commerce-enrollment-v1.sql | commerce.membership, service_request, workspace |
| commerce.enrollment_clear_v1 | commerce-enrollment-v1.sql | commerce.setup_draft |
| commerce.enrollment_decision_v1 | commerce-enrollment-v1.sql | commerce.unit_request |
| commerce.enrollment_draft_v1 | commerce-enrollment-v1.sql | commerce.setup_draft |
| commerce.enrollment_existing_v1 | commerce-enrollment-v1.sql | public.k_orgs |
| commerce.enrollment_failure_v1 | commerce-enrollment-v1.sql | commerce.unit_request |
| commerce.enrollment_files_v1 | commerce-enrollment-v1.sql | commerce.unit_request_file |
| commerce.enrollment_history_v1 | commerce-enrollment-v1.sql | commerce.unit_request |
| commerce.enrollment_info_v1 | commerce-enrollment-v1.sql | commerce.unit_request |
| commerce.enrollment_linked_v1 | commerce-enrollment-v1.sql | commerce.membership<br>public.k_orgs, k_users |
| commerce.enrollment_lock_v1 | commerce-enrollment-v1.sql | commerce.unit_request |
| commerce.enrollment_notice_v1 | commerce-enrollment-v1.sql | commerce.notice |
| commerce.enrollment_owner_v1 | commerce-enrollment-v1.sql | commerce.membership, workspace |
| commerce.enrollment_paid_v1 | commerce-enrollment-v1.sql | commerce.orders, unit_request |
| commerce.enrollment_pending_v1 | commerce-enrollment-v1.sql | commerce.unit_request |
| commerce.enrollment_prior_v1 | commerce-enrollment-v1.sql | commerce.handover |
| commerce.enrollment_profile_v1 | commerce-enrollment-v1.sql | portal_v2.unit_profile |
| commerce.enrollment_recover_v1 | commerce-enrollment-v1.sql | commerce.service_request |
| commerce.enrollment_register_v1 | commerce-enrollment-v1.sql | public.k_orgs |
| commerce.enrollment_reply_v1 | commerce-enrollment-v1.sql | commerce.unit_request |
| commerce.enrollment_save_v1 | commerce-enrollment-v1.sql | commerce.setup_draft |
| commerce.enrollment_seed_v1 | commerce-enrollment-v1.sql | public.dm_template |
| commerce.enrollment_take_v1 | commerce-enrollment-v1.sql | commerce.unit_request |
| commerce.enrollment_transfer_v1 | commerce-enrollment-v1.sql | commerce.handover, invitation, service_request, unit<br>portal_v2.invoice_connection, report_share, unit_access<br>purchase.member, unit |
| commerce.enrollment_trial_v1 | commerce-enrollment-v1.sql | commerce.unit_request |
| commerce.enrollment_unit_v1 | commerce-enrollment-v1.sql | commerce.unit |
| commerce.enrollment_usage_v1 | commerce-enrollment-v1.sql | commerce.unit |
| commerce.enrollment_year_v1 | commerce-enrollment-v1.sql | portal_v2.unit_access<br>public.tbldmnamtaichinh |
| commerce.invitation_accept_v1 | commerce-invitation-v1.sql | commerce.invitation, membership<br>portal_v2.unit_access |
| commerce.invitation_create_v1 | commerce-invitation-v1.sql | commerce.invitation |
| commerce.invitation_lock_v1 | commerce-invitation-v1.sql | commerce.invitation, membership, workspace<br>public.k_users |
| commerce.invitation_manager_v1 | commerce-invitation-v1.sql | commerce.unit<br>portal_v2.unit_access |
| commerce.invitation_member_v1 | commerce-invitation-v1.sql | commerce.membership<br>public.k_users |
| commerce.invitation_owner_v1 | commerce-invitation-v1.sql | commerce.membership, workspace |
| commerce.invitation_prior_v1 | commerce-invitation-v1.sql | commerce.invitation |
| commerce.invitation_usage_v1 | commerce-invitation-v1.sql | commerce.invitation, membership |
| commerce.mail_applicant_v1 | commerce-mail-v1.sql | commerce.unit_request, workspace<br>public.k_users |
| commerce.mail_books_v1 | commerce-mail-v1.sql | commerce.unit |
| commerce.mail_claim_v1 | commerce-mail-v1.sql | commerce.payment_claim |
| commerce.mail_claimed_v1 | commerce-mail-v1.sql | commerce.payment_claim |
| commerce.mail_enqueue_v1 | commerce-mail-v1.sql | commerce.mail_bounce, mail_outbox |
| commerce.mail_entry_v1 | commerce-mail-v1.sql | commerce.payment_entry |
| commerce.mail_invite_v1 | commerce-mail-v1.sql | commerce.invitation, unit, workspace<br>public.k_users |
| commerce.mail_invoice_v1 | commerce-mail-v1.sql | commerce.invoice_file, invoice_request |
| commerce.mail_order_v1 | commerce-mail-v1.sql | commerce.orders, workspace |
| commerce.mail_organization_v1 | commerce-mail-v1.sql | public.k_orgs |
| commerce.mail_quote_v1 | commerce-mail-v1.sql | commerce.quote |
| commerce.mail_ready_v1 | commerce-mail-v1.sql | commerce.notice |
| commerce.mail_receipt_v1 | commerce-mail-v1.sql | commerce.receipt |
| commerce.mail_recipient_v1 | commerce-mail-v1.sql | public.k_users |
| commerce.mail_rejection_v1 | commerce-mail-v1.sql | commerce.payment_claim |
| commerce.mail_request_v1 | commerce-mail-v1.sql | commerce.unit_request |
| commerce.mail_unit_v1 | commerce-mail-v1.sql | commerce.unit_request |
| commerce.mail_workspace_v1 | commerce-mail-v1.sql | commerce.workspace |
| commerce.opsmail_count_v1 | commerce-opsmail-v1.sql | commerce.mail_outbox |
| commerce.opsmail_email_v1 | commerce-opsmail-v1.sql | public.k_users |
| commerce.opsmail_history_v1 | commerce-opsmail-v1.sql | commerce.mail_outbox |
| commerce.opsmail_last_v1 | commerce-opsmail-v1.sql | commerce.mail_outbox |
| commerce.opsmail_originals_v1 | commerce-opsmail-v1.sql | commerce.mail_outbox |
| commerce.opsmail_status_v1 | commerce-opsmail-v1.sql | commerce.mail_outbox |
| commerce.order_books_v1 | commerce-order-v1.sql | portal_v2.unit_access<br>public.k_orgs, tbldmnamtaichinh |
| commerce.order_count_v1 | commerce-order-v1.sql | commerce.unit |
| commerce.order_finish_v1 | commerce-order-v1.sql | commerce.billing_profile, notice, orders |
| commerce.order_insertorder_v1 | commerce-order-v1.sql | commerce.offer, orders |
| commerce.order_offer_v1 | commerce-order-v1.sql | commerce.offer |
| commerce.order_parent_v1 | commerce-order-v1.sql | commerce.unit |
| commerce.order_pending_v1 | commerce-order-v1.sql | commerce.orders |
| commerce.order_prior_v1 | commerce-order-v1.sql | commerce.orders |
| commerce.order_recovery_v1 | commerce-order-v1.sql | commerce.service_request |
| commerce.order_scope_v1 | commerce-order-v1.sql | commerce.membership, workspace |
| commerce.order_setup_v1 | commerce-order-v1.sql | commerce.unit<br>purchase.member, period, unit |
| commerce.order_stamp_v1 | commerce-order-v1.sql | commerce.bank_account, orders |
| commerce.payment_audit_v1 | commerce-payment-v1.sql | commerce.ops_log |
| commerce.payment_buyer_v1 | commerce-payment-v1.sql | public.k_users |
| commerce.payment_claim_v1 | commerce-payment-v1.sql | commerce.notice, orders, payment_claim |
| commerce.payment_download_v1 | commerce-payment-v1.sql | commerce.membership, payment_file, staff |
| commerce.payment_order_v1 | commerce-payment-v1.sql | commerce.orders |
| commerce.payment_receipts_v1 | commerce-payment-v1.sql | commerce.receipt |
| commerce.payment_scope_v1 | commerce-payment-v1.sql | commerce.membership, workspace |
| commerce.payment_store_v1 | commerce-payment-v1.sql | commerce.payment_file |
| commerce.proposal_accept_v1 | commerce-proposal-v1.sql | commerce.notice, orders, quote |
| commerce.proposal_approve_v1 | commerce-proposal-v1.sql | commerce.notice, quote |
| commerce.proposal_buyer_v1 | commerce-proposal-v1.sql | commerce.orders |
| commerce.proposal_contact_v1 | commerce-proposal-v1.sql | commerce.orders |
| commerce.proposal_limits_v1 | commerce-proposal-v1.sql | commerce.offer |
| commerce.proposal_list_v1 | commerce-proposal-v1.sql | commerce.quote, workspace |
| commerce.proposal_lock_v1 | commerce-proposal-v1.sql | commerce.quote |
| commerce.proposal_member_v1 | commerce-proposal-v1.sql | commerce.membership |
| commerce.proposal_offer_v1 | commerce-proposal-v1.sql | commerce.offer |
| commerce.proposal_pending_v1 | commerce-proposal-v1.sql | commerce.orders |
| commerce.proposal_place_v1 | commerce-proposal-v1.sql | commerce.orders |
| commerce.proposal_prepare_v1 | commerce-proposal-v1.sql | commerce.quote |
| commerce.proposal_quote_v1 | commerce-proposal-v1.sql | commerce.quote |
| commerce.proposal_space_v1 | commerce-proposal-v1.sql | commerce.workspace |
| commerce.proposal_ticket_v1 | commerce-proposal-v1.sql | commerce.service_request |
| commerce.proposal_units_v1 | commerce-proposal-v1.sql | commerce.unit |
| commerce.proposal_withdraw_v1 | commerce-proposal-v1.sql | commerce.quote |
| commerce.provider_cases_v1 | commerce-provider-v1.sql | commerce.invoice_request, service_request |
| commerce.provider_create_v1 | commerce-provider-v1.sql | commerce.service_request |
| commerce.provider_expired_v1 | commerce-provider-v1.sql | commerce.membership, workspace |
| commerce.provider_failed_v1 | commerce-provider-v1.sql | commerce.invoice_request |
| commerce.provider_feed_v1 | commerce-provider-v1.sql | commerce.invoice_request, orders, receipt |
| commerce.provider_invoice_v1 | commerce-provider-v1.sql | commerce.invoice_request, orders |
| commerce.provider_issue_v1 | commerce-provider-v1.sql | commerce.invoice_request, notice, orders |
| commerce.provider_lock_v1 | commerce-provider-v1.sql | commerce.invoice_request |
| commerce.provider_lockmember_v1 | commerce-provider-v1.sql | commerce.membership |
| commerce.provider_member_v1 | commerce-provider-v1.sql | commerce.membership |
| commerce.provider_prior_v1 | commerce-provider-v1.sql | commerce.invoice_amendment |
| commerce.provider_replace_v1 | commerce-provider-v1.sql | commerce.invoice_amendment, service_request |
| commerce.provider_transition_v1 | commerce-provider-v1.sql | commerce.service_request |
| commerce.queue_cleanup_v1 | commerce-queue-v1.sql | commerce.rate_event<br>portal_v2.action_code, login_failure |
| commerce.queue_finish_v1 | commerce-queue-v1.sql | commerce.mail_bounce, mail_outbox |
| commerce.queue_next_v1 | commerce-queue-v1.sql | commerce.mail_bounce, mail_outbox |
| commerce.queue_quota_v1 | commerce-queue-v1.sql | commerce.mail_outbox, ops_log |
| commerce.rate_hit_v1 | commerce-mail-v1.sql | commerce.rate_event |
| commerce.registration_attempt_v1 | commerce-registration-v1.sql | commerce.email_challenge |
| commerce.registration_change_v1 | commerce-registration-v1.sql | public.k_users |
| commerce.registration_consume_v1 | commerce-registration-v1.sql | commerce.email_challenge |
| commerce.registration_create_v1 | commerce-registration-v1.sql | commerce.identity<br>public.k_orgs, k_users |
| commerce.registration_issue_v1 | commerce-registration-v1.sql | commerce.email_challenge |
| commerce.registration_known_v1 | commerce-registration-v1.sql | commerce.identity |
| commerce.registration_legacy_v1 | commerce-registration-v1.sql | commerce.identity<br>public.k_users |
| commerce.registration_legacychange_v1 | commerce-registration-v1.sql | public.k_users |
| commerce.registration_lock_v1 | commerce-registration-v1.sql | commerce.identity |
| commerce.registration_marketing_v1 | commerce-registration-v1.sql | commerce.identity |
| commerce.registration_reserve_v1 | commerce-registration-v1.sql | portal_v2.provisioned_login |
| commerce.registration_reset_v1 | commerce-registration-v1.sql | commerce.email_challenge |
| commerce.registration_used_v1 | commerce-registration-v1.sql | public.k_users |
| commerce.settlement_activate_v1 | commerce-settlement-v1.sql | commerce.notice, orders, quote, unit, workspace |
| commerce.settlement_allocated_v1 | commerce-settlement-v1.sql | commerce.receipt |
| commerce.settlement_apply_v1 | commerce-settlement-v1.sql | commerce.invoice_request, notice, orders, receipt |
| commerce.settlement_books_v1 | commerce-settlement-v1.sql | commerce.orders, unit_request |
| commerce.settlement_clock_v1 | commerce-settlement-v1.sql | — |
| commerce.settlement_held_v1 | commerce-settlement-v1.sql | commerce.receipt |
| commerce.settlement_link_v1 | commerce-settlement-v1.sql | commerce.orders |
| commerce.settlement_notices_v1 | commerce-settlement-v1.sql | commerce.notice, orders, payment_claim, workspace |
| commerce.settlement_order_v1 | commerce-settlement-v1.sql | commerce.orders |
| commerce.settlement_pending_v1 | commerce-settlement-v1.sql | commerce.orders |
| commerce.settlement_register_v1 | commerce-settlement-v1.sql | commerce.receipt |
| commerce.settlement_review_v1 | commerce-settlement-v1.sql | commerce.notice, orders, receipt |
| commerce.settlement_workspace_v1 | commerce-settlement-v1.sql | commerce.orders, workspace |
| commerce.signup_checks_v1 | commerce-signup-v1.sql | commerce.trial<br>public.k_orgs |
| commerce.signup_email_v1 | commerce-signup-v1.sql | public.k_users |
| commerce.signup_gateway_v1 | commerce-signup-v1.sql | commerce.membership, orders |
| commerce.signup_lock_v1 | commerce-signup-v1.sql | commerce.orders |
| commerce.signup_notice_v1 | commerce-signup-v1.sql | commerce.notice |
| commerce.signup_offer_v1 | commerce-signup-v1.sql | commerce.offer |
| commerce.signup_pending_v1 | commerce-signup-v1.sql | commerce.membership, orders |
| commerce.signup_savepaid_v1 | commerce-signup-v1.sql | commerce.unit_request |
| commerce.signup_savetrial_v1 | commerce-signup-v1.sql | commerce.unit_request |
| commerce.signup_spaces_v1 | commerce-signup-v1.sql | commerce.membership, workspace |
| commerce.signup_status_v1 | commerce-signup-v1.sql | commerce.unit_request |
| commerce.signup_trial_v1 | commerce-signup-v1.sql | commerce.trial, workspace |
| commerce.staff_actor_v1 | commerce-staff-v1.sql | public.k_users |
| commerce.staff_attempt_v1 | commerce-staff-v1.sql | portal_v2.action_code |
| commerce.staff_clear_v1 | commerce-staff-v1.sql | portal_v2.action_code |
| commerce.staff_customers_v1 | commerce-staff-v1.sql | commerce.membership, orders, unit, unit_request, workspace<br>public.k_users |
| commerce.staff_enter_v1 | commerce-staff-v1.sql | commerce.ops_log, staff_pass |
| commerce.staff_identity_v1 | commerce-staff-v1.sql | commerce.staff<br>public.k_users |
| commerce.staff_issue_v1 | commerce-staff-v1.sql | portal_v2.action_code |
| commerce.staff_list_v1 | commerce-staff-v1.sql | commerce.staff<br>public.k_users |
| commerce.staff_log_v1 | commerce-staff-v1.sql | commerce.ops_log |
| commerce.staff_orders_v1 | commerce-staff-v1.sql | commerce.orders |
| commerce.staff_others_v1 | commerce-staff-v1.sql | commerce.staff |
| commerce.staff_people_v1 | commerce-staff-v1.sql | public.k_users |
| commerce.staff_prior_v1 | commerce-staff-v1.sql | commerce.staff<br>public.k_users |
| commerce.staff_remove_v1 | commerce-staff-v1.sql | commerce.operator, staff, staff_pass |
| commerce.staff_requests_v1 | commerce-staff-v1.sql | commerce.unit_request |
| commerce.staff_save_v1 | commerce-staff-v1.sql | commerce.staff |
| commerce.staff_units_v1 | commerce-staff-v1.sql | commerce.unit |
| commerce.staff_verified_v1 | commerce-staff-v1.sql | commerce.staff_pass |
| portal_v2.access_book_v1 | portal-access-v1.sql | commerce.unit, workspace |
| portal_v2.access_unit_v1 | portal-access-v1.sql | portal_v2.unit_access |
| portal_v2.account_attempt_v1 | portal-account-v1.sql | commerce.rate_event<br>public.k_users |
| portal_v2.account_avatar_v1 | portal-account-v1.sql | portal_v2.user_avatar |
| portal_v2.account_change_v1 | portal-account-v1.sql | commerce.mail_bounce, mail_outbox<br>portal_v2.user_session<br>public.k_users |
| portal_v2.account_end_v1 | portal-account-v1.sql | portal_v2.user_session |
| portal_v2.account_picture_v1 | portal-account-v1.sql | portal_v2.user_avatar |
| portal_v2.account_profile_v1 | portal-account-v1.sql | commerce.identity<br>portal_v2.user_avatar, user_profile<br>public.k_users |
| portal_v2.account_revoked_v1 | portal-account-v1.sql | portal_v2.user_session |
| portal_v2.account_update_v1 | portal-account-v1.sql | commerce.identity<br>portal_v2.user_profile<br>public.k_users |
| portal_v2.asset_taken_v1 | portal-catalog-access-v1.sql | public.tbldmtaisan |
| portal_v2.auth_failed_v1 | portal-auth-v1.sql | portal_v2.login_failure |
| portal_v2.auth_failures_v1 | portal-auth-v1.sql | portal_v2.login_failure |
| portal_v2.auth_identifier_v1 | portal-auth-v1.sql | public.k_users |
| portal_v2.auth_latest_v1 | portal-auth-v1.sql | public.tbldmnamtaichinh |
| portal_v2.auth_succeeded_v1 | portal-auth-v1.sql | portal_v2.login_failure |
| portal_v2.catalog_add_v1 | portal-catalog-v1.sql | public.dm_template_account, tbldmtaikhoan |
| portal_v2.catalog_copy_v1 | portal-catalog-v1.sql | public.tbldmkhohang, tbldmnhomhang, tbldmtaikhoan, tbldmtaikhoan_chitiet, tbldmvattu_hanghoa |
| portal_v2.catalog_existing_v1 | portal-catalog-v1.sql | portal_v2.partner_alias<br>public.tbldmkhohang, tbldmtaikhoan, tbldmtaikhoan_chitiet, tbldmtaisan, tbldmvattu_hanghoa, tblkhachhang_nhacungcap |
| portal_v2.catalog_export_v1 | portal-catalog-v1.sql | public.tbldmkhohang, tbldmtaikhoan, tbldmtaikhoan_chitiet, tbldmtaisan, tbldmvattu_hanghoa, tblkhachhang_nhacungcap |
| portal_v2.catalog_missing_v1 | portal-catalog-v1.sql | public.dm_template_account, tbldmtaikhoan |
| portal_v2.catalog_references_v1 | portal-catalog-v1.sql | public.tbldmkhohang, tbldmtaikhoan |
| portal_v2.catalog_sources_v1 | portal-catalog-v1.sql | portal_v2.unit_access<br>public.k_orgs |
| portal_v2.catalog_template_v1 | portal-catalog-v1.sql | portal_v2.unit_profile |
| portal_v2.catalog_write_v1 | portal-catalog-v1.sql | public.tbldmkhohang, tbldmnhomhang, tbldmtaikhoan, tbldmtaikhoan_chitiet, tbldmtaisan, tbldmvattu_hanghoa, tblkhachhang_nhacungcap |
| portal_v2.chart_access_v1 | portal-catalog-access-v1.sql | portal_v2.unit_access |
| portal_v2.connection_count_v1 | portal-invoice-v1.sql | portal_v2.invoice_connection |
| portal_v2.connection_create_v1 | portal-invoice-v1.sql | portal_v2.invoice_connection, unit_access |
| portal_v2.connection_list_v1 | portal-invoice-v1.sql | portal_v2.invoice_connection |
| portal_v2.connection_lock_v1 | portal-invoice-v1.sql | portal_v2.invoice_connection |
| portal_v2.connection_revoke_v1 | portal-invoice-v1.sql | portal_v2.invoice_connection, unit_access |
| portal_v2.employee_save_v1 | portal-voucher-entry-v1.sql | public.tbldmcanbo_141 |
| portal_v2.employee_search_v1 | portal-voucher-entry-v1.sql | public.tbldmcanbo_141 |
| portal_v2.invoice_draft_v1 | portal-actions-v1.sql | portal_v2.invoice_inbox, work_item |
| portal_v2.invoice_receive_v1 | portal-invoice-v1.sql | portal_v2.invoice_inbox |
| portal_v2.lookup_accounts_v1 | portal-lookup-v1.sql | public.tbldmtaikhoan |
| portal_v2.lookup_details_v1 | portal-lookup-v1.sql | public.tbldmcanbo_141, tbldmtaikhoan_chitiet |
| portal_v2.membership_attempt_v1 | portal-membership-v1.sql | portal_v2.action_code |
| portal_v2.membership_history_v1 | portal-membership-v1.sql | portal_v2.access_log<br>public.k_users |
| portal_v2.membership_issue_v1 | portal-membership-v1.sql | commerce.mail_bounce, mail_outbox, rate_event<br>portal_v2.action_code<br>public.k_orgs, k_users |
| portal_v2.membership_leave_v1 | portal-membership-v1.sql | portal_v2.access_log, unit_access, voucher_signer<br>purchase.member |
| portal_v2.membership_scope_v1 | portal-membership-v1.sql | commerce.membership, unit<br>portal_v2.unit_access<br>public.k_orgs, k_users |
| portal_v2.membership_transfer_v1 | portal-membership-v1.sql | commerce.mail_bounce, mail_outbox<br>portal_v2.access_log, action_code, unit_access, voucher_signer<br>public.k_users<br>purchase.member |
| portal_v2.metadata_read_v1 | portal-metadata-v1.sql | public.k_metadata |
| portal_v2.metadata_tables_v1 | portal-metadata-v1.sql | public.k_metadata |
| portal_v2.metadata_write_v1 | portal-metadata-v1.sql | public.k_metadata |
| portal_v2.notice_list_v1 | portal-notices-v1.sql | commerce.membership, notice<br>portal_v2.access_log, notice_state, voucher_review<br>public.k_orgs<br>purchase.member |
| portal_v2.notice_mute_v1 | portal-notices-v1.sql | portal_v2.notice_state |
| portal_v2.notice_read_v1 | portal-notices-v1.sql | portal_v2.notice_state |
| portal_v2.onboarding_mark_v1 | portal-onboarding-v1.sql | portal_v2.unit_onboarding |
| portal_v2.onboarding_seed_v1 | portal-onboarding-v1.sql | portal_v2.unit_access, unit_profile<br>public.dm_template, tbldmtaikhoan |
| portal_v2.onboarding_state_v1 | portal-onboarding-v1.sql | portal_v2.unit_access, unit_onboarding, unit_profile<br>public.tblchungtu_hdr, tbldmtaikhoan, tbldmtaikhoan_chitiet, tblkhachhang_nhacungcap |
| portal_v2.opening_change_v1 | portal-opening-v1.sql | portal_v2.opening_lock, opening_log, unit_access |
| portal_v2.opening_counts_v1 | portal-opening-v1.sql | public.tbldmtaisan, tbldmvattu_hanghoa |
| portal_v2.opening_rollup_v1 | portal-opening-v1.sql | public.tbldmtaikhoan |
| portal_v2.opening_rows_v1 | portal-opening-v1.sql | portal_v2.opening_log<br>public.k_users, tbldmtaikhoan, tbldmtaikhoan_chitiet, tbldmtaisan, tbldmvattu_hanghoa |
| portal_v2.opening_save_v1 | portal-opening-v1.sql | portal_v2.opening_lock<br>public.tbldmtaikhoan, tbldmtaikhoan_chitiet, tbldmtaisan, tbldmvattu_hanghoa |
| portal_v2.opening_state_v1 | portal-opening-v1.sql | portal_v2.opening_lock, unit_access<br>public.k_users, tbldmnamtaichinh, tblthongtindoanhnghiep |
| portal_v2.partner_merge_list_v1 | portal-partner-v1.sql | portal_v2.partner_alias, partner_merge<br>public.tblkhachhang_nhacungcap |
| portal_v2.partner_merge_preview_v1 | portal-partner-v1.sql | portal_v2.partner_debt_rows<br>public.tblkhachhang_nhacungcap |
| portal_v2.partner_merge_undo_v1 | portal-partner-v1.sql | portal_v2.partner_merge<br>public.tblkhachhang_nhacungcap |
| portal_v2.partner_merge_v1 | portal-partner-v1.sql | portal_v2.partner_merge<br>public.tblkhachhang_nhacungcap |
| portal_v2.partner_options_v1 | portal-partner-v1.sql | public.tblkhachhang_nhacungcap |
| portal_v2.partner_profile_sync_v1 | portal-voucher-data-v1.sql | portal_v2.partner_bank_account<br>public.tblkhachhang_nhacungcap |
| portal_v2.partner_roles_v1 | portal-partner-v1.sql | public.tblkhachhang_nhacungcap |
| portal_v2.partner_save_v1 | portal-partner-v1.sql | public.tblkhachhang_nhacungcap |
| portal_v2.partner_search_v1 | portal-partner-search-v1.sql | portal_v2.partner_matches |
| portal_v2.partner_status_v1 | portal-partner-v1.sql | public.tblkhachhang_nhacungcap |
| portal_v2.people_v1 | portal-actions-v1.sql | commerce.membership, unit<br>portal_v2.unit_access, voucher_signer<br>public.k_orgs, k_users<br>purchase.member |
| portal_v2.period_change_v1 | portal-period-v1.sql | portal_v2.period_lock, period_log, unit_access |
| portal_v2.period_log_v1 | portal-period-v1.sql | portal_v2.period_log<br>public.k_users |
| portal_v2.period_months_v1 | portal-period-v1.sql | portal_v2.period_lock<br>public.k_users, tblchungtu_hdr |
| portal_v2.periods_v1 | portal-actions-v1.sql | purchase.period |
| portal_v2.read_view_v1 | portal-read-v1.sql | portal_v2.invoice_inbox, partner_alias, partner_bank_account<br>public.k_orgs, tblchungtu_dtl_giamtaisan, tblchungtu_dtl_hachtoan, tblchungtu_dtl_hoadon, tblchungtu_dtl_hoadon_banra, tblchungtu_dtl_khaohao, tblchungtu_dtl_tangtaisan, tblchungtu_hdr, tbldm_taikhoan_nganhang_donvi_sudung, tbldmchiphi_tratruoc, tbldmhinhthuctt, tbldmkhohang, tbldmngoaite, tbldmnguoi_giaodich, tbldmtaikhoan, tbldmtaisan, tbldmvattu_hanghoa, tblgiaodich_ngoaite, tblgiaodich_taikhoan, tblgiaodich_vattu, tblkhachhang_nhacungcap, tblthongtindoanhnghiep |
| portal_v2.review_assign_v1 | portal-review-v1.sql | commerce.unit, workspace<br>portal_v2.unit_access, voucher_signer<br>public.k_orgs, k_users<br>purchase.member, unit |
| portal_v2.review_decide_v1 | portal-review-v1.sql | commerce.unit<br>portal_v2.period_lock, voucher_review, voucher_signer<br>public.tblchungtu_hdr<br>purchase.member, period |
| portal_v2.review_enabled_v1 | portal-review-v1.sql | commerce.unit<br>purchase.unit |
| portal_v2.review_invoice_v1 | portal-review-v1.sql | portal_v2.period_lock, voucher_review<br>public.tblchungtu_dtl_hoadon_banra<br>purchase.member, period |
| portal_v2.review_period_v1 | portal-review-v1.sql | portal_v2.period_lock, period_log, unit_access<br>public.k_orgs, tbldmnamtaichinh<br>purchase.period, unit |
| portal_v2.review_queue_v1 | portal-review-v1.sql | portal_v2.voucher_review, voucher_signer<br>public.tblchungtu_hdr<br>purchase.member |
| portal_v2.review_submit_v1 | portal-review-v1.sql | commerce.unit<br>portal_v2.period_lock, unit_access, voucher_day, voucher_number_registry, voucher_review, voucher_signer<br>public.k_orgs, k_users, tblchungtu_dtl_hoadon, tblchungtu_dtl_hoadon_banra, tbldmkhohang, tbldmtaikhoan, tbldmvattu_hanghoa<br>purchase.member, period |
| portal_v2.share_create_v1 | portal-actions-v1.sql | commerce.unit, workspace<br>portal_v2.report_share, unit_access, work_item<br>public.k_orgs, k_users |
| portal_v2.share_list_v1 | portal-actions-v1.sql | portal_v2.report_share |
| portal_v2.share_read_v1 | portal-actions-v1.sql | portal_v2.report_share |
| portal_v2.share_revoke_v1 | portal-actions-v1.sql | portal_v2.report_share |
| portal_v2.taxable_goods_v1 | portal-voucher-entry-v1.sql | public.tbldmthue_suat_banra |
| portal_v2.unit_create_v1 | portal-units-v1.sql | portal_v2.unit_access, unit_profile<br>public.dm_template, k_orgs, tbldmnamtaichinh |
| portal_v2.unit_profile_v1 | portal-units-v1.sql | commerce.unit<br>portal_v2.unit_access, unit_profile |
| portal_v2.unit_role_v1 | portal-units-v1.sql | commerce.mail_bounce, mail_outbox, membership, unit<br>portal_v2.access_log, unit_access, voucher_signer<br>public.k_orgs, k_users<br>purchase.member |
| portal_v2.units_v1 | portal-actions-v1.sql | commerce.unit, workspace<br>portal_v2.unit_access, unit_profile<br>public.k_orgs, tbldmnamtaichinh<br>purchase.unit |
| portal_v2.user_create_v1 | portal-user-v1.sql | portal_v2.provisioned_login, unit_access<br>public.k_orgs, k_users |
| portal_v2.voucher_counts_v1 | portal-voucher-entry-v1.sql | portal_v2.voucher_kind, voucher_rows |
| portal_v2.voucher_history_v1 | portal-period-v1.sql | portal_v2.voucher_history<br>public.k_users, tblchungtu_dtl_hachtoan, tblchungtu_hdr |
| portal_v2.voucher_kinds_v1 | portal-voucher-entry-v1.sql | portal_v2.voucher_kind |
| portal_v2.voucher_list_v1 | portal-voucher-entry-v1.sql | portal_v2.voucher_rows |
| portal_v2.voucher_setting_get_v1 | portal-voucher-entry-v1.sql | portal_v2.unit_access, unit_setting |
| portal_v2.voucher_setting_save_v1 | portal-voucher-entry-v1.sql | portal_v2.unit_access, voucher_setting |
| portal_v2.work_list_v1 | portal-work-v1.sql | portal_v2.voucher_number_registry, work_item |
| portal_v2.work_remove_v1 | portal-work-v1.sql | portal_v2.work_item |
| portal_v2.work_save_v1 | portal-work-v1.sql | portal_v2.voucher_number_registry, work_item |
| portal_v2.workload_v1 | portal-read-v1.sql | portal_v2.invoice_inbox, unit_access, work_item<br>public.k_orgs, tblchungtu_dtl_hachtoan, tblchungtu_dtl_hoadon, tblchungtu_dtl_hoadon_banra, tbldmnamtaichinh, tblgiaodich_taikhoan |
| public.sp_cate_get_list_data | DDL ngoài danh sách | — |
| public.sp_cate_search | DDL ngoài danh sách | — |
| public.sp_cate_update | DDL ngoài danh sách | — |
| public.sp_cate_update_status | DDL ngoài danh sách | — |
| public.sp_cate_upsert | DDL ngoài danh sách | — |
| public.sp_core_get_list_data_by_user | DDL ngoài danh sách | — |
| public.sp_core_insert_tax_docs_by_user_output | DDL ngoài danh sách | — |
| public.sp_tbldmtaikhoan_chitiet_get_balance | DDL ngoài danh sách | — |
| public.sp_tbldmtaikhoan_update_balance | DDL ngoài danh sách | — |
| public.sp_users_get_by_username | DDL ngoài danh sách | — |
| purchase.assignments_v1 | purchase-api-v1.sql | commerce.unit<br>portal_v2.unit_access<br>public.k_orgs, k_users<br>purchase.member, period, unit |
| purchase.change_v1 | purchase-api-v1.sql | — |
| purchase.pay_v1 | purchase-api-v1.sql | — |
| purchase.workspace_v1 | purchase-api-v1.sql | public.tblchungtu_hdr<br>purchase.member, payment, receipt |
