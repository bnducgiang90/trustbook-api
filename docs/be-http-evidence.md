# BE-04b · Phản hồi HTTP trên v38r

12/12/2026 · Codex · Đang kiểm thử. Đã quan sát 51 trong 198 tuyến bằng fetch của Node. Mỗi ô ghi tên test và HTTP status. B3 chỉ chạy tập quay lui. Dấu — là chưa có dấu vết trong tập này. Trình duyệt, JUnit và job được kiểm riêng. Tên tuyến lấy từ bản gốc. Tiếp tục đối chiếu quyền và nội dung phản hồi theo [đường gọi](be-call-paths.md).

| Mã | Tuyến | B2 | B3 |
|---|---|---|---|
| C001 | GET /api/purchases | purchase-contract.mjs 200 | purchase-contract.mjs 200 |
| C002 | GET /api/purchases/{mst}/{period} | purchase-contract.mjs 200<br>purchase-contract.mjs 403<br>purchase-workflow.mjs 200<br>purchase-workflow.mjs 403 | purchase-contract.mjs 200<br>purchase-contract.mjs 403 |
| C003 | POST /api/purchases/{mst}/{period}/{id} | purchase-contract.mjs 200<br>purchase-contract.mjs 400<br>purchase-contract.mjs 409<br>purchase-workflow.mjs 200<br>purchase-workflow.mjs 400<br>purchase-workflow.mjs 403<br>purchase-workflow.mjs 404<br>purchase-workflow.mjs 409 | purchase-contract.mjs 200<br>purchase-contract.mjs 400<br>purchase-contract.mjs 409 |
| C004 | POST /api/purchases/{mst}/{period}/{id}/payments | purchase-contract.mjs 200<br>purchase-contract.mjs 403<br>purchase-contract.mjs 409 | — |
| C005 | DELETE /api/account/avatar | — | — |
| C006 | PUT /api/account/avatar | — | — |
| C007 | GET /api/account/avatar/{uid} | — | — |
| C008 | PUT /api/account/password | — | — |
| C009 | GET /api/account/profile | — | — |
| C010 | PUT /api/account/profile | — | — |
| C011 | POST /api/account/sessions/end | — | — |
| C012 | POST /api/auth/login | catalog-contract.mjs 200<br>core-contract.mjs 200<br>invoice-contract.mjs 200<br>notices-contract.mjs 200<br>onboarding-contract.mjs 200<br>period-contract.mjs 200<br>portal-actions.mjs 200<br>portal-contract.mjs 200<br>purchase-contract.mjs 200<br>purchase-workflow.mjs 200<br>review-contract.mjs 200<br>unit-contract.mjs 200<br>user-contract.mjs 200<br>workspace-contract.mjs 200 | period-contract.mjs 200<br>portal-contract.mjs 200<br>purchase-contract.mjs 200 |
| C013 | POST /api/auth/logout | — | — |
| C014 | POST /api/auth/refresh-token | — | — |
| C015 | POST /api/auth/register | user-contract.mjs 201<br>user-contract.mjs 400<br>user-contract.mjs 409 | — |
| C016 | POST /api/auth/years | — | — |
| C017 | POST /api/cate/create/{tableName} | — | — |
| C018 | DELETE /api/cate/delete/{tableName}/{id} | — | — |
| C019 | PUT /api/cate/edit/{tableName} | — | — |
| C020 | GET /api/cate/get-all/{tableName} | — | — |
| C021 | GET /api/cate/get-tables | — | — |
| C022 | GET /api/cate/metadata/{tableName} | — | — |
| C023 | DELETE /api/cate/remove/{tableName} | — | — |
| C024 | POST /api/cate/search/{tableName} | — | — |
| C025 | PUT /api/cate/update/{tableName}/{id} | — | — |
| C026 | PUT /api/cate/update2 | — | — |
| C027 | GET /api/cate/user | — | — |
| C028 | POST /api/commerce/book-reviews/{id} | — | — |
| C029 | POST /api/commerce/book-reviews/{id}?action=confirm-recovery | — | — |
| C030 | POST /api/commerce/book-reviews/{id}?action=handover | — | — |
| C031 | GET /api/commerce/cash/{mst} | — | — |
| C032 | POST /api/commerce/cash/{mst} | — | — |
| C033 | GET /api/commerce/cash/{mst}/dues | — | — |
| C034 | GET /api/commerce/catalog | — | — |
| C035 | GET /api/commerce/channels | — | — |
| C036 | GET /api/commerce/company | — | — |
| C037 | POST /api/commerce/consultation | — | — |
| C038 | GET /api/commerce/files/{id} | — | — |
| C039 | POST /api/commerce/invitations/{id}/accept | — | — |
| C040 | GET /api/commerce/invoice-feed | — | — |
| C041 | PUT /api/commerce/invoice-feed/{id} | — | — |
| C042 | PUT /api/commerce/invoice-feed/{id}?action=replace | — | — |
| C043 | GET /api/commerce/ops/activations | — | — |
| C044 | POST /api/commerce/ops/activations/{id}/retry | — | — |
| C045 | GET /api/commerce/ops/bank-accounts | — | — |
| C046 | POST /api/commerce/ops/bank-accounts | — | — |
| C047 | POST /api/commerce/ops/bank-accounts/{id}/decide | — | — |
| C048 | GET /api/commerce/ops/book-reviews | — | — |
| C049 | GET /api/commerce/ops/book-reviews/check-later | — | — |
| C050 | GET /api/commerce/ops/book-reviews/reasons | — | — |
| C051 | POST /api/commerce/ops/book-reviews/{id} | — | — |
| C052 | POST /api/commerce/ops/book-reviews/{id}/checked | — | — |
| C053 | POST /api/commerce/ops/book-reviews/{id}/need-info | — | — |
| C054 | POST /api/commerce/ops/book-reviews/{id}/take | — | — |
| C055 | GET /api/commerce/ops/customers | — | — |
| C056 | GET /api/commerce/ops/invoices | — | — |
| C057 | POST /api/commerce/ops/invoices/{id}/issue | — | — |
| C058 | POST /api/commerce/ops/invoices/{id}/requeue | — | — |
| C059 | GET /api/commerce/ops/log | — | — |
| C060 | GET /api/commerce/ops/mail/orders/{orderId} | — | — |
| C061 | POST /api/commerce/ops/mail/orders/{orderId}/resend | — | — |
| C062 | POST /api/commerce/ops/mail/preview | — | — |
| C063 | GET /api/commerce/ops/mail/status | — | — |
| C064 | GET /api/commerce/ops/mail/templates | — | — |
| C065 | POST /api/commerce/ops/mail/test | — | — |
| C066 | GET /api/commerce/ops/me | — | — |
| C067 | GET /api/commerce/ops/notices | — | — |
| C068 | POST /api/commerce/ops/notices/read | — | — |
| C069 | GET /api/commerce/ops/overview | — | — |
| C070 | GET /api/commerce/ops/payments | — | — |
| C071 | POST /api/commerce/ops/payments | — | — |
| C072 | POST /api/commerce/ops/payments/claims/{claimId}/reject | — | — |
| C073 | GET /api/commerce/ops/payments/export | — | — |
| C074 | GET /api/commerce/ops/payments/orders | — | — |
| C075 | POST /api/commerce/ops/payments/refunds/{id}/done | — | — |
| C076 | POST /api/commerce/ops/payments/{entryId}/decide | — | — |
| C077 | GET /api/commerce/ops/plan-copy | — | — |
| C078 | POST /api/commerce/ops/plan-copy | — | — |
| C079 | POST /api/commerce/ops/plan-copy/{version}/decide | — | — |
| C080 | GET /api/commerce/ops/quotes | — | — |
| C081 | POST /api/commerce/ops/quotes | — | — |
| C082 | POST /api/commerce/ops/quotes/{id}/approve | — | — |
| C083 | POST /api/commerce/ops/quotes/{id}/withdraw | — | — |
| C084 | GET /api/commerce/ops/receipts | — | — |
| C085 | POST /api/commerce/ops/receipts/cases/{id} | — | — |
| C086 | POST /api/commerce/ops/receipts/propose | — | — |
| C087 | GET /api/commerce/ops/requests | — | — |
| C088 | POST /api/commerce/ops/requests/{id} | — | — |
| C089 | POST /api/commerce/ops/requests/{id}/handover | — | — |
| C090 | POST /api/commerce/ops/requests/{id}/recover | — | — |
| C091 | GET /api/commerce/ops/staff | — | — |
| C092 | PUT /api/commerce/ops/staff | — | — |
| C093 | DELETE /api/commerce/ops/staff/{target} | — | — |
| C094 | GET /api/commerce/ops/unit-admins | — | — |
| C095 | POST /api/commerce/ops/unit-admins | — | — |
| C096 | POST /api/commerce/ops/verify | — | — |
| C097 | POST /api/commerce/ops/verify/code | — | — |
| C098 | GET /api/commerce/pending | — | — |
| C099 | GET /api/commerce/plan-copy | — | — |
| C100 | GET /api/commerce/registration | — | — |
| C101 | POST /api/commerce/registration/code | — | — |
| C102 | POST /api/commerce/registration/confirm | — | — |
| C103 | POST /api/commerce/settlements | — | — |
| C104 | POST /api/commerce/signup/orders | — | — |
| C105 | POST /api/commerce/signup/trial | — | — |
| C106 | GET /api/commerce/tax/{tax} | — | — |
| C107 | GET /api/commerce/terms/{version} | — | — |
| C108 | GET /api/commerce/unit-status | — | — |
| C109 | GET /api/commerce/workspaces | — | — |
| C110 | POST /api/commerce/workspaces | — | — |
| C111 | GET /api/commerce/workspaces/{wid} | — | — |
| C112 | POST /api/commerce/workspaces/{wid}/book-requests | — | — |
| C113 | POST /api/commerce/workspaces/{wid}/book-requests/{id}/files | — | — |
| C114 | POST /api/commerce/workspaces/{wid}/book-requests/{id}/reply | — | — |
| C115 | POST /api/commerce/workspaces/{wid}/invitations | — | — |
| C116 | POST /api/commerce/workspaces/{wid}/notices/read | — | — |
| C117 | POST /api/commerce/workspaces/{wid}/orders | — | — |
| C118 | DELETE /api/commerce/workspaces/{wid}/orders/{id} | — | — |
| C119 | POST /api/commerce/workspaces/{wid}/orders/{id}/claims | — | — |
| C120 | POST /api/commerce/workspaces/{wid}/orders/{id}/gateway | — | — |
| C121 | GET /api/commerce/workspaces/{wid}/orders/{id}/print | — | — |
| C122 | GET /api/commerce/workspaces/{wid}/orders/{id}/qr.png | — | — |
| C123 | POST /api/commerce/workspaces/{wid}/quotes/{id}/accept | — | — |
| C124 | POST /api/commerce/workspaces/{wid}/requests | — | — |
| C125 | POST /api/commerce/workspaces/{wid}/requests/{id} | — | — |
| C126 | GET /api/commerce/workspaces/{wid}/setup-draft | — | — |
| C127 | PUT /api/commerce/workspaces/{wid}/setup-draft | — | — |
| C128 | POST /api/commerce/workspaces/{wid}/units | — | — |
| C129 | PUT /api/commerce/workspaces/{wid}/units/{mst}/assignment | — | — |
| C130 | GET /api/commerce/workspaces/{wid}/units/{mst}/export | — | — |
| C131 | PUT /api/commerce/workspaces/{wid}/units/{mst}/period | — | — |
| C132 | POST /api/core/get-list-data | — | — |
| C133 | POST /api/core/upsert-tax-doc | core-contract.mjs 200<br>core-contract.mjs 400<br>core-contract.mjs 409 | — |
| C134 | GET /api/dm/accounts | — | — |
| C135 | GET /api/dm/accounts/details | — | — |
| C136 | GET /api/dm/accounts/template-new | catalog-contract.mjs 200 | — |
| C137 | POST /api/dm/accounts/template-new | catalog-contract.mjs 403 | — |
| C138 | POST /api/dm/copy | — | — |
| C139 | GET /api/dm/copy-sources | catalog-contract.mjs 200 | — |
| C140 | POST /api/dm/get-list | — | — |
| C141 | POST /api/dm/search | — | — |
| C142 | POST /api/dm/taikhoan-chitiet/get-balance | — | — |
| C143 | POST /api/dm/taikhoan/update-balance | — | — |
| C144 | POST /api/dm/update | — | — |
| C145 | POST /api/dm/update-status | — | — |
| C146 | POST /api/dm/upsert | — | — |
| C147 | GET /api/dm/{catalog}/columns | catalog-contract.mjs 200<br>catalog-contract.mjs 404 | — |
| C148 | GET /api/dm/{catalog}/export | catalog-contract.mjs 200 | — |
| C149 | POST /api/dm/{catalog}/import | catalog-contract.mjs 403 | — |
| C150 | POST /api/integrations/invoices | invoice-contract.mjs 200<br>invoice-contract.mjs 400<br>invoice-contract.mjs 401<br>invoice-contract.mjs 409 | — |
| C151 | GET /api/portal/access/history | — | — |
| C152 | POST /api/portal/access/leave | — | — |
| C153 | DELETE /api/portal/access/people | unit-contract.mjs 200 | — |
| C154 | GET /api/portal/access/people | portal-actions.mjs 200<br>unit-contract.mjs 403 | — |
| C155 | PUT /api/portal/access/people | unit-contract.mjs 200<br>unit-contract.mjs 403<br>unit-contract.mjs 404<br>unit-contract.mjs 409 | — |
| C156 | GET /api/portal/access/periods | portal-actions.mjs 200<br>portal-actions.mjs 400 | — |
| C157 | PUT /api/portal/access/profile | unit-contract.mjs 200<br>unit-contract.mjs 400<br>unit-contract.mjs 403 | — |
| C158 | POST /api/portal/access/transfer | — | — |
| C159 | POST /api/portal/access/transfer/code | — | — |
| C160 | GET /api/portal/access/units | portal-actions.mjs 200 | — |
| C161 | POST /api/portal/access/units | unit-contract.mjs 200<br>unit-contract.mjs 400<br>unit-contract.mjs 409 | — |
| C162 | POST /api/portal/access/users | user-contract.mjs 200<br>user-contract.mjs 400<br>user-contract.mjs 409 | — |
| C163 | GET /api/portal/access/workload | portal-contract.mjs 200 | portal-contract.mjs 200 |
| C164 | POST /api/portal/connections/keys | invoice-contract.mjs 200<br>invoice-contract.mjs 400 | — |
| C165 | DELETE /api/portal/connections/keys/{id} | invoice-contract.mjs 200 | — |
| C166 | GET /api/portal/connections/list | invoice-contract.mjs 200 | — |
| C167 | POST /api/portal/inbox/draft | portal-actions.mjs 200<br>portal-actions.mjs 400<br>portal-actions.mjs 404 | — |
| C168 | POST /api/portal/inbox/import | invoice-contract.mjs 200<br>portal-actions.mjs 200 | — |
| C169 | GET /api/portal/notices | notices-contract.mjs 200 | — |
| C170 | PUT /api/portal/notices/muted | notices-contract.mjs 200<br>notices-contract.mjs 400 | — |
| C171 | POST /api/portal/notices/read | notices-contract.mjs 200 | — |
| C172 | GET /api/portal/onboarding | onboarding-contract.mjs 200 | — |
| C173 | POST /api/portal/onboarding/seed-catalog | onboarding-contract.mjs 403<br>onboarding-contract.mjs 409 | — |
| C174 | POST /api/portal/onboarding/steps/{step} | onboarding-contract.mjs 200<br>onboarding-contract.mjs 400 | — |
| C175 | GET /api/portal/opening | — | — |
| C176 | POST /api/portal/opening/lock | — | — |
| C177 | POST /api/portal/opening/unlock | — | — |
| C178 | GET /api/portal/opening/{tab}/columns | — | — |
| C179 | GET /api/portal/opening/{tab}/export | — | — |
| C180 | POST /api/portal/opening/{tab}/import | — | — |
| C181 | GET /api/portal/periods | period-contract.mjs 200<br>period-contract.mjs 400 | period-contract.mjs 200<br>period-contract.mjs 400 |
| C182 | POST /api/portal/periods/lock | period-contract.mjs 200<br>period-contract.mjs 400<br>period-contract.mjs 403 | period-contract.mjs 200<br>period-contract.mjs 400<br>period-contract.mjs 403 |
| C183 | POST /api/portal/periods/unlock | period-contract.mjs 200<br>period-contract.mjs 400<br>period-contract.mjs 409 | period-contract.mjs 200<br>period-contract.mjs 400<br>period-contract.mjs 409 |
| C184 | POST /api/portal/shares | portal-actions.mjs 200<br>portal-actions.mjs 400<br>portal-actions.mjs 404 | — |
| C185 | GET /api/portal/shares/mine | portal-actions.mjs 200 | — |
| C186 | DELETE /api/portal/shares/{id} | portal-actions.mjs 200 | — |
| C187 | GET /api/portal/shares/{id} | portal-actions.mjs 200<br>portal-actions.mjs 404 | — |
| C188 | GET /api/portal/voucher-reviews | review-contract.mjs 200 | — |
| C189 | POST /api/portal/voucher-reviews | review-contract.mjs 200<br>review-contract.mjs 400<br>review-contract.mjs 409 | — |
| C190 | PUT /api/portal/voucher-reviews/assignment | review-contract.mjs 200<br>review-contract.mjs 400<br>review-contract.mjs 403 | — |
| C191 | PUT /api/portal/voucher-reviews/period | review-contract.mjs 200<br>review-contract.mjs 400<br>review-contract.mjs 403 | — |
| C192 | POST /api/portal/voucher-reviews/{id} | review-contract.mjs 200<br>review-contract.mjs 400<br>review-contract.mjs 403<br>review-contract.mjs 409 | — |
| C193 | GET /api/portal/vouchers/{id}/history | period-contract.mjs 200<br>period-contract.mjs 404 | period-contract.mjs 200<br>period-contract.mjs 404 |
| C194 | GET /api/portal/work/{category} | portal-actions.mjs 200<br>workspace-contract.mjs 200<br>workspace-contract.mjs 404 | — |
| C195 | DELETE /api/portal/work/{category}/{id} | portal-actions.mjs 200<br>workspace-contract.mjs 200<br>workspace-contract.mjs 409 | — |
| C196 | PUT /api/portal/work/{category}/{id} | portal-actions.mjs 200<br>workspace-contract.mjs 200<br>workspace-contract.mjs 400<br>workspace-contract.mjs 409 | — |
| C197 | GET /api/portal/{view} | portal-contract.mjs 200<br>portal-contract.mjs 400<br>portal-contract.mjs 403<br>portal-contract.mjs 404 | portal-contract.mjs 200<br>portal-contract.mjs 400<br>portal-contract.mjs 403<br>portal-contract.mjs 404 |
| C202 | POST /api/commerce/cash/{mst}/dues | — | — |
