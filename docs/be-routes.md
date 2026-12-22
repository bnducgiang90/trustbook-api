# BE-00 · Kiểm kê tĩnh tại 63ff61a

12/12/2026 · Codex · Đang đối chiếu. Tạo bằng tools/routes.py. Số dòng theo bản gốc. FE a63d80b chỉ khớp tiền tố URL, có thể thừa hoặc thiếu bên gọi động. Dấu ? cần truy vết. Xem [kết quả chạy](be-compatibility.md).

| Mã | Method | Đường dẫn | Handler và dòng | FE có tiền tố tương ứng |
|---|---|---|---|---|
| C001 | GET | /api/purchases | PurchaseController.assignments L34 | router/index.js, views/purchases/index.vue |
| C002 | GET | /api/purchases/{mst}/{period} | PurchaseController.workspace L39 | router/index.js, views/purchases/index.vue |
| C003 | POST | /api/purchases/{mst}/{period}/{id} | PurchaseController.change L45 | router/index.js, views/purchases/index.vue |
| C004 | POST | /api/purchases/{mst}/{period}/{id}/payments | PurchaseController.pay L60 | router/index.js, views/purchases/index.vue |
| C005 | DELETE | /api/account/avatar | AccountProfile.removeAvatar L195 | utils/profile.js, views/profile/index.vue |
| C006 | PUT | /api/account/avatar | AccountProfile.avatar L183 | utils/profile.js, views/profile/index.vue |
| C007 | GET | /api/account/avatar/{uid} | AccountProfile.picture L202 | utils/profile.js, views/profile/index.vue |
| C008 | PUT | /api/account/password | AccountProfile.password L147 | views/profile/index.vue |
| C009 | GET | /api/account/profile | AccountProfile.profile L69 | utils/profile.js, views/profile/index.vue |
| C010 | PUT | /api/account/profile | AccountProfile.update L110 | utils/profile.js, views/profile/index.vue |
| C011 | POST | /api/account/sessions/end | AccountProfile.endSessions L177 | views/profile/index.vue |
| C012 | POST | /api/auth/login | AuthController.login L46 | api/user.js |
| C013 | POST | /api/auth/logout | AuthController.logout L143 | api/user.js |
| C014 | POST | /api/auth/refresh-token | AuthController.refreshToken L132 | ? |
| C015 | POST | /api/auth/register | AuthController.register L156 | ? |
| C016 | POST | /api/auth/years | AuthController.get_fiscal_year L85 | api/user.js |
| C017 | POST | /api/cate/create/{tableName} | KLKTCateController.create L30 | views/categories/index.vue |
| C018 | DELETE | /api/cate/delete/{tableName}/{id} | KLKTCateController.delete L56 | ? |
| C019 | PUT | /api/cate/edit/{tableName} | KLKTCateController.edit L51 | views/categories/index.vue |
| C020 | GET | /api/cate/get-all/{tableName} | KLKTCateController.rows L41 | ? |
| C021 | GET | /api/cate/get-tables | KLKTCateController.tables L27 | views/categories/index.vue |
| C022 | GET | /api/cate/metadata/{tableName} | KLKTCateController.metadata L21 | views/categories/index.vue |
| C023 | DELETE | /api/cate/remove/{tableName} | KLKTCateController.remove L61 | views/categories/index.vue |
| C024 | POST | /api/cate/search/{tableName} | KLKTCateController.search L36 | views/categories/index.vue |
| C025 | PUT | /api/cate/update/{tableName}/{id} | KLKTCateController.update L46 | ? |
| C026 | PUT | /api/cate/update2 | KLKTCateController.update2 L66 | ? |
| C027 | GET | /api/cate/user | KLKTCateController.getUser L18 | ? |
| C028 | POST | /api/commerce/book-reviews/{id} | BookEnrollment.review L222 | ? |
| C029 | POST | /api/commerce/book-reviews/{id}?action=confirm-recovery | BookEnrollment.confirmRecovery L145 | ? |
| C030 | POST | /api/commerce/book-reviews/{id}?action=handover | BookEnrollment.handover L163 | ? |
| C031 | GET | /api/commerce/cash/{mst} | HouseholdCash.list L31 | views/commerce/CashBook.vue, views/portal/Reports.vue |
| C032 | POST | /api/commerce/cash/{mst} | HouseholdCash.record L41 | views/commerce/CashBook.vue, views/portal/Reports.vue |
| C033 | GET | /api/commerce/cash/{mst}/dues | HouseholdCash.dues L71 | views/commerce/CashBook.vue, views/portal/Reports.vue |
| C034 | GET | /api/commerce/catalog | CommerceController.catalog L35 | views/commerce/Service.vue, views/commerce/site/catalog.js |
| C035 | GET | /api/commerce/channels | CommercePartners.channels L48 | views/commerce/Service.vue |
| C036 | GET | /api/commerce/company | CompanyController.company L18 | views/commerce/Service.vue |
| C037 | POST | /api/commerce/consultation | CommercialOperations.consult L27 | views/commerce/site/ConsultForm.vue |
| C038 | GET | /api/commerce/files/{id} | PaymentFiles.download L88 | views/commerce/ops/files.js |
| C039 | POST | /api/commerce/invitations/{id}/accept | CommerceInvites.accept L59 | views/commerce/Service.vue |
| C040 | GET | /api/commerce/invoice-feed | CommercialOperations.invoices L80 | ? |
| C041 | PUT | /api/commerce/invoice-feed/{id} | CommercialOperations.confirm L131 | ? |
| C042 | PUT | /api/commerce/invoice-feed/{id}?action=replace | CommercialOperations.replace L93 | ? |
| C043 | GET | /api/commerce/ops/activations | OpsConsole.activations L151 | views/commerce/ops/OpsConsole.vue |
| C044 | POST | /api/commerce/ops/activations/{id}/retry | OpsConsole.retry L161 | views/commerce/ops/OpsConsole.vue |
| C045 | GET | /api/commerce/ops/bank-accounts | BankAccounts.overview L53 | views/commerce/ops/BankAccounts.vue |
| C046 | POST | /api/commerce/ops/bank-accounts | BankAccounts.propose L79 | views/commerce/ops/BankAccounts.vue |
| C047 | POST | /api/commerce/ops/bank-accounts/{id}/decide | BankAccounts.decide L95 | views/commerce/ops/BankAccounts.vue |
| C048 | GET | /api/commerce/ops/book-reviews | OpsConsole.bookReviews L324 | views/commerce/ops/BookQueue.vue, views/commerce/ops/OpsConsole.vue |
| C049 | GET | /api/commerce/ops/book-reviews/check-later | OpsConsole.checkLater L341 | views/commerce/ops/BookQueue.vue |
| C050 | GET | /api/commerce/ops/book-reviews/reasons | OpsConsole.declineReasons L372 | views/commerce/ops/OpsConsole.vue |
| C051 | POST | /api/commerce/ops/book-reviews/{id} | OpsConsole.decideBook L384 | views/commerce/ops/BookQueue.vue, views/commerce/ops/OpsConsole.vue |
| C052 | POST | /api/commerce/ops/book-reviews/{id}/checked | OpsConsole.checked L353 | views/commerce/ops/BookQueue.vue, views/commerce/ops/OpsConsole.vue |
| C053 | POST | /api/commerce/ops/book-reviews/{id}/need-info | OpsConsole.needInfo L410 | views/commerce/ops/BookQueue.vue, views/commerce/ops/OpsConsole.vue |
| C054 | POST | /api/commerce/ops/book-reviews/{id}/take | OpsConsole.takeBook L401 | views/commerce/ops/BookQueue.vue, views/commerce/ops/OpsConsole.vue |
| C055 | GET | /api/commerce/ops/customers | StaffDesk.customers L287 | views/commerce/ops/CustomerLookup.vue |
| C056 | GET | /api/commerce/ops/invoices | OpsConsole.invoices L179 | views/commerce/ops/IssueInvoiceDialog.vue, views/commerce/ops/OpsConsole.vue |
| C057 | POST | /api/commerce/ops/invoices/{id}/issue | OpsConsole.issueInvoice L200 | views/commerce/ops/IssueInvoiceDialog.vue, views/commerce/ops/OpsConsole.vue |
| C058 | POST | /api/commerce/ops/invoices/{id}/requeue | OpsConsole.requeue L259 | views/commerce/ops/IssueInvoiceDialog.vue, views/commerce/ops/OpsConsole.vue |
| C059 | GET | /api/commerce/ops/log | OpsConsole.log L487 | ? |
| C060 | GET | /api/commerce/ops/mail/orders/{orderId} | OpsMail.history L122 | views/commerce/ops/OrderMailLog.vue |
| C061 | POST | /api/commerce/ops/mail/orders/{orderId}/resend | OpsMail.resend L132 | views/commerce/ops/OrderMailLog.vue |
| C062 | POST | /api/commerce/ops/mail/preview | OpsMail.preview L65 | views/commerce/ops/MailTemplates.vue |
| C063 | GET | /api/commerce/ops/mail/status | OpsMail.status L101 | views/commerce/ops/MailTemplates.vue |
| C064 | GET | /api/commerce/ops/mail/templates | OpsMail.list L59 | views/commerce/ops/MailTemplates.vue |
| C065 | POST | /api/commerce/ops/mail/test | OpsMail.test L82 | views/commerce/ops/MailTemplates.vue |
| C066 | GET | /api/commerce/ops/me | StaffDesk.me L67 | views/commerce/ops/OpsConsole.vue, views/commerce/ops/StaffArea.vue, layout/components/Navbar.vue |
| C067 | GET | /api/commerce/ops/notices | OpsConsole.notices L461 | views/commerce/ops/StaffBell.vue |
| C068 | POST | /api/commerce/ops/notices/read | OpsConsole.readNotices L477 | views/commerce/ops/StaffBell.vue |
| C069 | GET | /api/commerce/ops/overview | OpsConsole.overview L59 | views/commerce/ops/OpsConsole.vue, layout/components/Navbar.vue |
| C070 | GET | /api/commerce/ops/payments | OpsPayments.queues L95 | views/commerce/ops/PaymentsTab.vue, views/commerce/ops/RecordPaymentDialog.vue, views/commerce/ops/ReviewPaymentDialog.vue |
| C071 | POST | /api/commerce/ops/payments | OpsPayments.record L162 | views/commerce/ops/PaymentsTab.vue, views/commerce/ops/RecordPaymentDialog.vue, views/commerce/ops/ReviewPaymentDialog.vue |
| C072 | POST | /api/commerce/ops/payments/claims/{claimId}/reject | OpsPayments.reject L318 | views/commerce/ops/PaymentsTab.vue |
| C073 | GET | /api/commerce/ops/payments/export | OpsPayments.export L365 | views/commerce/ops/PaymentsTab.vue |
| C074 | GET | /api/commerce/ops/payments/orders | OpsPayments.order L141 | views/commerce/ops/RecordPaymentDialog.vue |
| C075 | POST | /api/commerce/ops/payments/refunds/{id}/done | OpsPayments.refunded L347 | views/commerce/ops/PaymentsTab.vue |
| C076 | POST | /api/commerce/ops/payments/{entryId}/decide | OpsPayments.decide L243 | views/commerce/ops/PaymentsTab.vue, views/commerce/ops/RecordPaymentDialog.vue, views/commerce/ops/ReviewPaymentDialog.vue |
| C077 | GET | /api/commerce/ops/plan-copy | PlanCopy.overview L64 | views/commerce/ops/PlanCopyEditor.vue |
| C078 | POST | /api/commerce/ops/plan-copy | PlanCopy.propose L88 | views/commerce/ops/PlanCopyEditor.vue |
| C079 | POST | /api/commerce/ops/plan-copy/{version}/decide | PlanCopy.decide L110 | views/commerce/ops/PlanCopyEditor.vue |
| C080 | GET | /api/commerce/ops/quotes | Quotes.list L131 | views/commerce/ops/OpsConsole.vue |
| C081 | POST | /api/commerce/ops/quotes | Quotes.prepare L49 | views/commerce/ops/OpsConsole.vue |
| C082 | POST | /api/commerce/ops/quotes/{id}/approve | Quotes.approve L102 | views/commerce/ops/OpsConsole.vue |
| C083 | POST | /api/commerce/ops/quotes/{id}/withdraw | Quotes.withdraw L121 | views/commerce/ops/OpsConsole.vue |
| C084 | GET | /api/commerce/ops/receipts | OpsConsole.receipts L85 | views/commerce/ops/OpsConsole.vue |
| C085 | POST | /api/commerce/ops/receipts/cases/{id} | OpsConsole.decideReceipt L129 | views/commerce/ops/OpsConsole.vue |
| C086 | POST | /api/commerce/ops/receipts/propose | OpsConsole.propose L101 | ? |
| C087 | GET | /api/commerce/ops/requests | OpsConsole.requests L269 | views/commerce/ops/OpsConsole.vue |
| C088 | POST | /api/commerce/ops/requests/{id} | OpsConsole.step L281 | views/commerce/ops/OpsConsole.vue |
| C089 | POST | /api/commerce/ops/requests/{id}/handover | OpsConsole.handover L312 | views/commerce/ops/OpsConsole.vue |
| C090 | POST | /api/commerce/ops/requests/{id}/recover | OpsConsole.recover L302 | views/commerce/ops/OpsConsole.vue |
| C091 | GET | /api/commerce/ops/staff | StaffDesk.staff L188 | views/commerce/ops/StaffMembers.vue |
| C092 | PUT | /api/commerce/ops/staff | StaffDesk.save L218 | views/commerce/ops/StaffMembers.vue |
| C093 | DELETE | /api/commerce/ops/staff/{target} | StaffDesk.remove L245 | views/commerce/ops/StaffMembers.vue |
| C094 | GET | /api/commerce/ops/unit-admins | OpsConsole.unitAdmins L424 | views/commerce/ops/UnitAdmins.vue |
| C095 | POST | /api/commerce/ops/unit-admins | OpsConsole.grantUnitAdmin L441 | views/commerce/ops/UnitAdmins.vue |
| C096 | POST | /api/commerce/ops/verify | StaffDesk.verify L140 | views/commerce/ops/StaffArea.vue |
| C097 | POST | /api/commerce/ops/verify/code | StaffDesk.sendCode L99 | views/commerce/ops/StaffArea.vue |
| C098 | GET | /api/commerce/pending | CommerceController.pending L25 | views/commerce/Landing.vue |
| C099 | GET | /api/commerce/plan-copy | PlanCopy.published L57 | views/commerce/site/planCopy.js |
| C100 | GET | /api/commerce/registration | Registration.availability L93 | views/commerce/Account.vue |
| C101 | POST | /api/commerce/registration/code | Registration.start L95 | views/commerce/Account.vue |
| C102 | POST | /api/commerce/registration/confirm | Registration.confirm L138 | views/commerce/Account.vue |
| C103 | POST | /api/commerce/settlements | CommerceController.settled L66 | ? |
| C104 | POST | /api/commerce/signup/orders | SignupOrders.place L78 | views/commerce/Service.vue |
| C105 | POST | /api/commerce/signup/trial | SignupOrders.trial L144 | views/commerce/Service.vue |
| C106 | GET | /api/commerce/tax/{tax} | CommercePartners.lookup L32 | views/commerce/Service.vue, views/commerce/ops/BookQueue.vue, views/commerce/service/CheckoutForm.vue |
| C107 | GET | /api/commerce/terms/{version} | CommerceController.terms L29 | views/commerce/Contract.vue |
| C108 | GET | /api/commerce/unit-status | CommerceController.unitStatus L27 | layout/components/SubscriptionBanner.vue |
| C109 | GET | /api/commerce/workspaces | CommerceController.spaces L37 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C110 | POST | /api/commerce/workspaces | CommerceController.create L40 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C111 | GET | /api/commerce/workspaces/{wid} | CommerceController.billing L44 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C112 | POST | /api/commerce/workspaces/{wid}/book-requests | BookEnrollment.apply L109 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C113 | POST | /api/commerce/workspaces/{wid}/book-requests/{id}/files | BookEnrollment.attach L315 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C114 | POST | /api/commerce/workspaces/{wid}/book-requests/{id}/reply | BookEnrollment.reply L295 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C115 | POST | /api/commerce/workspaces/{wid}/invitations | CommerceInvites.invite L20 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C116 | POST | /api/commerce/workspaces/{wid}/notices/read | CommerceController.read L49 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C117 | POST | /api/commerce/workspaces/{wid}/orders | CommerceController.place L53 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C118 | DELETE | /api/commerce/workspaces/{wid}/orders/{id} | CommerceController.cancel L57 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C119 | POST | /api/commerce/workspaces/{wid}/orders/{id}/claims | Payments.claim L116 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C120 | POST | /api/commerce/workspaces/{wid}/orders/{id}/gateway | CommercePartners.checkout L50 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C121 | GET | /api/commerce/workspaces/{wid}/orders/{id}/print | Payments.print L65 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C122 | GET | /api/commerce/workspaces/{wid}/orders/{id}/qr.png | Payments.qr L48 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C123 | POST | /api/commerce/workspaces/{wid}/quotes/{id}/accept | Quotes.accept L143 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C124 | POST | /api/commerce/workspaces/{wid}/requests | CommercialOperations.request L32 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C125 | POST | /api/commerce/workspaces/{wid}/requests/{id} | CommercialOperations.updateCase L50 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C126 | GET | /api/commerce/workspaces/{wid}/setup-draft | BookEnrollment.readDraft L78 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C127 | PUT | /api/commerce/workspaces/{wid}/setup-draft | BookEnrollment.saveDraft L90 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C128 | POST | /api/commerce/workspaces/{wid}/units | CommerceController.unit L61 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C129 | PUT | /api/commerce/workspaces/{wid}/units/{mst}/assignment | BookAssignments.assign L32 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C130 | GET | /api/commerce/workspaces/{wid}/units/{mst}/export | BookExport.export L30 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C131 | PUT | /api/commerce/workspaces/{wid}/units/{mst}/period | BookAssignments.period L47 | views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/service/ClaimDialog.vue, views/commerce/service/PendingPayment.vue |
| C132 | POST | /api/core/get-list-data | CoreController.get_list_data_by_user L27 | store/modules/nhapchungtu.js |
| C133 | POST | /api/core/upsert-tax-doc | CoreController.upsert_tax_doc L44 | store/modules/nhapchungtu.js |
| C134 | GET | /api/dm/accounts | AccountLookupController.catalog L25 | components/AccountSelect.vue, views/portal/Drafts.vue, views/danhmucchung/dm-taikhoan/AccountLookup.vue, views/danhmucchung/dm-taikhoan/TemplateAccounts.vue |
| C135 | GET | /api/dm/accounts/details | AccountLookupController.details L31 | views/danhmucchung/dm-taikhoan/AccountLookup.vue |
| C136 | GET | /api/dm/accounts/template-new | CatalogTransfer.templateNew L501 | views/danhmucchung/dm-taikhoan/TemplateAccounts.vue |
| C137 | POST | /api/dm/accounts/template-new | CatalogTransfer.addFromTemplate L515 | views/danhmucchung/dm-taikhoan/TemplateAccounts.vue |
| C138 | POST | /api/dm/copy | CatalogTransfer.copy L422 | ? |
| C139 | GET | /api/dm/copy-sources | CatalogTransfer.copySources L412 | ? |
| C140 | POST | /api/dm/get-list | CateController.get_list_cate_data L75 | views/danhmucchung/dm-vattu-hanghoa/components/MaterialForm.vue, views/danhmucchung/dm-chiphi-tratruoc/components/ChiphiTratruocForm.vue |
| C141 | POST | /api/dm/search | CateController.get_list_cate_search L28 | views/login/index.vue, views/danhmucchung/dm-chiphi-tratruoc/index.vue, views/danhmucchung/dm-khachhang/index.vue, views/danhmucchung/dm-khohang/KhoHangList.vue, views/danhmucchung/dm-khohang/NhomHangList.vue, views/danhmucchung/dm-nha-cungcap/index.vue, views/danhmucchung/dm-taikhoan/index.vue, views/danhmucchung/dm-taikhoan-chitiet/index.vue, views/danhmucchung/dm-taisan/index.vue, views/danhmucchung/dm-vattu-hanghoa/index.vue |
| C142 | POST | /api/dm/taikhoan-chitiet/get-balance | CateController.dmtaikhoan_chitiet_get_balance L211 | views/danhmucchung/dm-taikhoan/index.vue |
| C143 | POST | /api/dm/taikhoan/update-balance | CateController.dmtaikhoan_update_balance L188 | views/danhmucchung/dm-taikhoan/index.vue |
| C144 | POST | /api/dm/update | CateController.update L256 | views/danhmucchung/dm-chiphi-tratruoc/index.vue, views/danhmucchung/dm-khachhang/index.vue, views/danhmucchung/dm-khohang/KhoHangList.vue, views/danhmucchung/dm-khohang/NhomHangList.vue, views/danhmucchung/dm-nha-cungcap/index.vue, views/danhmucchung/dm-taikhoan/index.vue, views/danhmucchung/dm-taikhoan-chitiet/index.vue, views/danhmucchung/dm-taisan/index.vue, views/danhmucchung/dm-vattu-hanghoa/index.vue |
| C145 | POST | /api/dm/update-status | CateController.update_status L164 | views/danhmucchung/dm-chiphi-tratruoc/index.vue, views/danhmucchung/dm-khachhang/index.vue, views/danhmucchung/dm-khohang/KhoHangList.vue, views/danhmucchung/dm-khohang/NhomHangList.vue, views/danhmucchung/dm-nha-cungcap/index.vue, views/danhmucchung/dm-taikhoan/index.vue, views/danhmucchung/dm-taikhoan-chitiet/index.vue, views/danhmucchung/dm-taisan/index.vue, views/danhmucchung/dm-vattu-hanghoa/index.vue |
| C146 | POST | /api/dm/upsert | CateController.upsert_cate L132 | views/danhmucchung/dm-khohang/KhoHangForm.vue, views/danhmucchung/dm-khohang/KhoHangList.vue, views/danhmucchung/dm-khohang/NhomHangList.vue, views/danhmucchung/dm-taikhoan/index.vue, views/danhmucchung/dm-vattu-hanghoa/components/MaterialForm.vue, views/danhmucchung/dm-taisan/components/AssetForm.vue, views/danhmucchung/dm-taikhoan-chitiet/components/TaiKhoanChiTietForm.vue, views/danhmucchung/dm-taikhoan/components/AccountForm.vue, views/danhmucchung/dm-nha-cungcap/components/SupplierForm.vue, views/danhmucchung/dm-khachhang/components/CustomerForm.vue, views/danhmucchung/dm-chiphi-tratruoc/components/ChiphiTratruocForm.vue |
| C147 | GET | /api/dm/{catalog}/columns | CatalogTransfer.columns L151 | components/AccountSelect.vue, components/CatalogTransfer.vue, router/index.js, utils/request.js, utils/work-unit.js, views/help/topics.js, views/login/index.vue, views/portal/catalog.js, views/portal/Drafts.vue, views/portal/OnboardingChecklist.vue, views/danhmucchung/dm-chiphi-tratruoc/index.vue, views/danhmucchung/dm-khachhang/index.vue, views/danhmucchung/dm-khohang/KhoHangForm.vue, views/danhmucchung/dm-khohang/KhoHangList.vue, views/danhmucchung/dm-khohang/NhomHangList.vue, views/danhmucchung/dm-nha-cungcap/index.vue, views/danhmucchung/dm-taikhoan/AccountLookup.vue, views/danhmucchung/dm-taikhoan/index.vue, views/danhmucchung/dm-taikhoan/TemplateAccounts.vue, views/danhmucchung/dm-taikhoan-chitiet/index.vue, views/danhmucchung/dm-taisan/index.vue, views/danhmucchung/dm-vattu-hanghoa/index.vue, views/danhmucchung/dm-vattu-hanghoa/components/MaterialForm.vue, views/danhmucchung/dm-taisan/components/AssetForm.vue, views/danhmucchung/dm-taikhoan-chitiet/components/TaiKhoanChiTietForm.vue, views/danhmucchung/dm-taikhoan/components/AccountForm.vue, views/danhmucchung/dm-nha-cungcap/components/SupplierForm.vue, views/danhmucchung/dm-khachhang/components/CustomerForm.vue, views/danhmucchung/dm-chiphi-tratruoc/components/ChiphiTratruocForm.vue, layout/components/Sidebar/navigation.js |
| C148 | GET | /api/dm/{catalog}/export | CatalogTransfer.export L162 | components/AccountSelect.vue, components/CatalogTransfer.vue, router/index.js, utils/request.js, utils/work-unit.js, views/help/topics.js, views/login/index.vue, views/portal/catalog.js, views/portal/Drafts.vue, views/portal/OnboardingChecklist.vue, views/danhmucchung/dm-chiphi-tratruoc/index.vue, views/danhmucchung/dm-khachhang/index.vue, views/danhmucchung/dm-khohang/KhoHangForm.vue, views/danhmucchung/dm-khohang/KhoHangList.vue, views/danhmucchung/dm-khohang/NhomHangList.vue, views/danhmucchung/dm-nha-cungcap/index.vue, views/danhmucchung/dm-taikhoan/AccountLookup.vue, views/danhmucchung/dm-taikhoan/index.vue, views/danhmucchung/dm-taikhoan/TemplateAccounts.vue, views/danhmucchung/dm-taikhoan-chitiet/index.vue, views/danhmucchung/dm-taisan/index.vue, views/danhmucchung/dm-vattu-hanghoa/index.vue, views/danhmucchung/dm-vattu-hanghoa/components/MaterialForm.vue, views/danhmucchung/dm-taisan/components/AssetForm.vue, views/danhmucchung/dm-taikhoan-chitiet/components/TaiKhoanChiTietForm.vue, views/danhmucchung/dm-taikhoan/components/AccountForm.vue, views/danhmucchung/dm-nha-cungcap/components/SupplierForm.vue, views/danhmucchung/dm-khachhang/components/CustomerForm.vue, views/danhmucchung/dm-chiphi-tratruoc/components/ChiphiTratruocForm.vue, layout/components/Sidebar/navigation.js |
| C149 | POST | /api/dm/{catalog}/import | CatalogTransfer.importRows L327 | components/AccountSelect.vue, components/CatalogTransfer.vue, router/index.js, utils/request.js, utils/work-unit.js, views/help/topics.js, views/login/index.vue, views/portal/catalog.js, views/portal/Drafts.vue, views/portal/OnboardingChecklist.vue, views/danhmucchung/dm-chiphi-tratruoc/index.vue, views/danhmucchung/dm-khachhang/index.vue, views/danhmucchung/dm-khohang/KhoHangForm.vue, views/danhmucchung/dm-khohang/KhoHangList.vue, views/danhmucchung/dm-khohang/NhomHangList.vue, views/danhmucchung/dm-nha-cungcap/index.vue, views/danhmucchung/dm-taikhoan/AccountLookup.vue, views/danhmucchung/dm-taikhoan/index.vue, views/danhmucchung/dm-taikhoan/TemplateAccounts.vue, views/danhmucchung/dm-taikhoan-chitiet/index.vue, views/danhmucchung/dm-taisan/index.vue, views/danhmucchung/dm-vattu-hanghoa/index.vue, views/danhmucchung/dm-vattu-hanghoa/components/MaterialForm.vue, views/danhmucchung/dm-taisan/components/AssetForm.vue, views/danhmucchung/dm-taikhoan-chitiet/components/TaiKhoanChiTietForm.vue, views/danhmucchung/dm-taikhoan/components/AccountForm.vue, views/danhmucchung/dm-nha-cungcap/components/SupplierForm.vue, views/danhmucchung/dm-khachhang/components/CustomerForm.vue, views/danhmucchung/dm-chiphi-tratruoc/components/ChiphiTratruocForm.vue, layout/components/Sidebar/navigation.js |
| C150 | POST | /api/integrations/invoices | InvoiceConnections.receive L73 | views/portal/Connections.vue |
| C151 | GET | /api/portal/access/history | UnitAccessChanges.history L123 | views/portal/AccessChanges.vue |
| C152 | POST | /api/portal/access/leave | UnitAccessChanges.leave L256 | views/portal/AccessChanges.vue |
| C153 | DELETE | /api/portal/access/people | PortalUnits.revoke L162 | views/portal/Units.vue |
| C154 | GET | /api/portal/access/people | PortalUnits.people L61 | views/portal/Units.vue |
| C155 | PUT | /api/portal/access/people | PortalUnits.grant L143 | views/portal/Units.vue |
| C156 | GET | /api/portal/access/periods | PortalUnits.periods L84 | views/portal/Units.vue |
| C157 | PUT | /api/portal/access/profile | PortalUnits.setProfile L129 | views/portal/Units.vue |
| C158 | POST | /api/portal/access/transfer | UnitAccessChanges.transfer L194 | views/portal/AccessChanges.vue |
| C159 | POST | /api/portal/access/transfer/code | UnitAccessChanges.transferCode L158 | views/portal/AccessChanges.vue |
| C160 | GET | /api/portal/access/units | PortalUnits.units L18 | permission.js, utils/request.js, views/commerce/Service.vue, views/portal/Connections.vue, views/portal/Dashboard.vue, views/portal/Drafts.vue, views/portal/EnterBook.vue, views/portal/Units.vue, views/profile/index.vue, layout/components/Navbar.vue |
| C161 | POST | /api/portal/access/units | PortalUnits.create L185 | permission.js, utils/request.js, views/commerce/Service.vue, views/portal/Connections.vue, views/portal/Dashboard.vue, views/portal/Drafts.vue, views/portal/EnterBook.vue, views/portal/Units.vue, views/profile/index.vue, layout/components/Navbar.vue |
| C162 | POST | /api/portal/access/users | PortalUserAdmin.create L16 | views/portal/Units.vue |
| C163 | GET | /api/portal/access/workload | PortalUnits.workload L35 | utils/request.js, views/portal/UnitWorkload.vue |
| C164 | POST | /api/portal/connections/keys | InvoiceConnections.create L43 | views/portal/Connections.vue |
| C165 | DELETE | /api/portal/connections/keys/{id} | InvoiceConnections.revoke L62 | views/portal/Connections.vue |
| C166 | GET | /api/portal/connections/list | InvoiceConnections.list L32 | views/portal/Connections.vue |
| C167 | POST | /api/portal/inbox/draft | PortalOperations.prepareVoucher L34 | views/portal/PortalTable.vue |
| C168 | POST | /api/portal/inbox/import | PortalOperations.receive L25 | views/portal/InvoiceImport.vue |
| C169 | GET | /api/portal/notices | CustomerNotices.list L96 | layout/components/CustomerBell.vue |
| C170 | PUT | /api/portal/notices/muted | CustomerNotices.mute L137 | layout/components/CustomerBell.vue |
| C171 | POST | /api/portal/notices/read | CustomerNotices.read L126 | layout/components/CustomerBell.vue |
| C172 | GET | /api/portal/onboarding | PortalOnboarding.state L30 | views/portal/OnboardingChecklist.vue, views/danhmucchung/dm-taikhoan/AccountLookup.vue |
| C173 | POST | /api/portal/onboarding/seed-catalog | PortalOnboarding.seed L75 | views/danhmucchung/dm-taikhoan/AccountLookup.vue |
| C174 | POST | /api/portal/onboarding/steps/{step} | PortalOnboarding.mark L65 | views/portal/OnboardingChecklist.vue |
| C175 | GET | /api/portal/opening | OpeningBalances.state L180 | views/help/topics.js, views/portal/catalog.js, views/portal/OpeningBalances.vue, views/portal/OpeningWarning.vue |
| C176 | POST | /api/portal/opening/lock | OpeningBalances.lock L361 | views/portal/OpeningBalances.vue |
| C177 | POST | /api/portal/opening/unlock | OpeningBalances.unlock L376 | views/portal/OpeningBalances.vue |
| C178 | GET | /api/portal/opening/{tab}/columns | OpeningBalances.columns L207 | views/help/topics.js, views/portal/catalog.js, views/portal/OpeningBalances.vue, views/portal/OpeningWarning.vue |
| C179 | GET | /api/portal/opening/{tab}/export | OpeningBalances.export L212 | views/help/topics.js, views/portal/catalog.js, views/portal/OpeningBalances.vue, views/portal/OpeningWarning.vue |
| C180 | POST | /api/portal/opening/{tab}/import | OpeningBalances.importRows L240 | views/help/topics.js, views/portal/catalog.js, views/portal/OpeningBalances.vue, views/portal/OpeningWarning.vue |
| C181 | GET | /api/portal/periods | BookPeriods.list L50 | views/help/topics.js, views/portal/BookPeriods.vue |
| C182 | POST | /api/portal/periods/lock | BookPeriods.lock L83 | views/portal/BookPeriods.vue |
| C183 | POST | /api/portal/periods/unlock | BookPeriods.unlock L96 | views/portal/BookPeriods.vue |
| C184 | POST | /api/portal/shares | PortalOperations.share L62 | views/portal/Share.vue |
| C185 | GET | /api/portal/shares/mine | PortalOperations.shares L86 | views/portal/Share.vue |
| C186 | DELETE | /api/portal/shares/{id} | PortalOperations.revoke L101 | views/portal/Share.vue |
| C187 | GET | /api/portal/shares/{id} | PortalOperations.shared L91 | views/portal/Share.vue |
| C188 | GET | /api/portal/voucher-reviews | VoucherReview.queue L118 | views/help/topics.js, views/nhapchungtu/index.vue, views/portal/Drafts.vue, views/portal/PortalTable.vue, views/portal/Units.vue, views/portal/VoucherReviews.vue |
| C189 | POST | /api/portal/voucher-reviews | VoucherReview.submit L86 | views/help/topics.js, views/nhapchungtu/index.vue, views/portal/Drafts.vue, views/portal/PortalTable.vue, views/portal/Units.vue, views/portal/VoucherReviews.vue |
| C190 | PUT | /api/portal/voucher-reviews/assignment | VoucherReview.assign L138 | ? |
| C191 | PUT | /api/portal/voucher-reviews/period | VoucherReview.period L163 | ? |
| C192 | POST | /api/portal/voucher-reviews/{id} | VoucherReview.decide L181 | views/help/topics.js, views/nhapchungtu/index.vue, views/portal/Drafts.vue, views/portal/PortalTable.vue, views/portal/Units.vue, views/portal/VoucherReviews.vue |
| C193 | GET | /api/portal/vouchers/{id}/history | BookPeriods.history L110 | views/nhapchungtu/VoucherHistory.vue |
| C194 | GET | /api/portal/work/{category} | WorkspaceController.list L37 | views/portal/work.js |
| C195 | DELETE | /api/portal/work/{category}/{id} | WorkspaceController.remove L73 | views/portal/work.js |
| C196 | PUT | /api/portal/work/{category}/{id} | WorkspaceController.save L42 | views/portal/work.js |
| C197 | GET | /api/portal/{view} | PortalController.read L23 | main.js, permission.js, components/AccountSelect.vue, router/index.js, utils/request.js, utils/work-unit.js, views/commerce/Account.vue, views/commerce/CashBook.vue, views/commerce/Landing.vue, views/commerce/OrderPrint.vue, views/commerce/Service.vue, views/commerce/Solutions.vue, views/error-page/401.vue, views/help/SampleUnit.vue, views/help/topics.js, views/login/index.vue, views/nhapchungtu/index.vue, views/nhapchungtu/VoucherHistory.vue, views/portal/AccessChanges.vue, views/portal/BookPeriods.vue, views/portal/catalog.js, views/portal/Connections.vue, views/portal/Dashboard.vue, views/portal/DocumentFilter.vue, views/portal/Drafts.vue, views/portal/EnterBook.vue, views/portal/InvoiceImport.vue, views/portal/OnboardingChecklist.vue, views/portal/OpeningBalances.vue, views/portal/OpeningWarning.vue, views/portal/PortalTable.vue, views/portal/Reports.vue, views/portal/Share.vue, views/portal/Units.vue, views/portal/UnitWorkload.vue, views/portal/VoucherReviews.vue, views/portal/work.js, views/profile/index.vue, views/danhmucchung/dm-chiphi-tratruoc/index.vue, views/danhmucchung/dm-khachhang/index.vue, views/danhmucchung/dm-nha-cungcap/index.vue, views/danhmucchung/dm-taikhoan/AccountLookup.vue, views/danhmucchung/dm-taisan/index.vue, views/danhmucchung/dm-vattu-hanghoa/index.vue, views/commerce/ops/OpsConsole.vue, views/commerce/service/StartSteps.vue, views/commerce/service/UnitsTab.vue, views/commerce/site/PlanCard.vue, layout/components/CustomerBell.vue, layout/components/Navbar.vue, layout/components/SubscriptionBanner.vue, layout/components/Sidebar/index.vue, layout/components/Sidebar/navigation.js |
| C198 | SCHEDULED | Spring | OpsPayments.digest L406 | scheduler |
| C199 | SCHEDULED | Spring | Provisioning.retry L24 | scheduler |
| C200 | SCHEDULED | Spring | MailSender.urgent L82 | scheduler |
| C201 | SCHEDULED | Spring | MailSender.rest L87 | scheduler |
| C202 | POST | /api/commerce/cash/{mst}/dues | HouseholdCash.due L80 | views/commerce/CashBook.vue, views/portal/Reports.vue |
| C203 | GET | /api/portal/settings/vouchers | VoucherSettingController.get L26 | chưa có, FE của FEAT-VOUCHER-ENTRY-01 sẽ gọi |
| C204 | PUT | /api/portal/settings/vouchers | VoucherSettingController.save L31 | chưa có, FE của FEAT-VOUCHER-ENTRY-01 sẽ gọi |
| C205 | POST | /api/portal/voucher-reviews/{id}/invoice | VoucherReview.invoice L56 | chưa có, FE của FEAT-VOUCHER-ENTRY-01 sẽ gọi |
| C206 | GET | /api/portal/partner-merges | PartnerMergeController.list L26 | chưa có, FE của FEAT-PARTNER-MERGE-01 sẽ gọi |
| C207 | POST | /api/portal/partner-merges | PartnerMergeController.merge L42 | chưa có, FE của FEAT-PARTNER-MERGE-01 sẽ gọi |
| C208 | POST | /api/portal/partner-merges/preview | PartnerMergeController.preview L36 | chưa có, FE của FEAT-PARTNER-MERGE-01 sẽ gọi |
| C209 | POST | /api/portal/partner-merges/{id}/undo | PartnerMergeController.undo L48 | chưa có, FE của FEAT-PARTNER-MERGE-01 sẽ gọi |
