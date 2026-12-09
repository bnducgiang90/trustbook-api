package org.klkt.klktaccouting.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.hibernate.service.spi.ServiceException;
import org.klkt.klktaccouting.service.CateService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/dm")
@RequiredArgsConstructor
public class CateController {
    private static final Logger LOGGER = LoggerFactory.getLogger(AuthController.class);

    private final CateService cateService;
    private final org.klkt.klktaccouting.portal.CatalogGuard catalogGuard;

    @PostMapping("/search")
    public ResponseEntity<?> get_list_cate_search(HttpServletRequest request, @RequestBody Map<String, Object> data) {
        Map<String, Object> response = new HashMap<>();

        try {
            Map<String, Object> user_info = (Map<String, Object>)request.getAttribute("user");
            data.put("user", user_info);
            LOGGER.info("data: {}", data);

            List<Map<String, Object>> rs = this.cateService.get_list_cate_search(data);

            // Tạo response data theo format yêu cầu
            Map<String, Object> responseData = new HashMap<>();
            response.put("error_code", "000");
            response.put("error_message", "");
            if (!rs.isEmpty()) {
                responseData.put("total", rs.get(0).get("total"));
                responseData.put("items", rs);
            } else {
                responseData.put("total", 0);
                responseData.put("items", new ArrayList());
            }

            response.put("data", responseData);

            return ResponseEntity.ok(response);

        } catch (ServiceException e) {
            LOGGER.error("Controller error: get_list_cate_search failed", e);

            response.put("error_code", "001");
            response.put("error_message", e.getMessage());
            response.put("data", null);

            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);

        } catch (Exception e) {
            LOGGER.error("Unexpected error: get_list_cate_search failed", e);

            response.put("error_code", "500");
            response.put("error_message", "System busy, please try again!!!, Internal server error");
            response.put("data", null);

            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }

    @PostMapping("/get-list")
    public ResponseEntity<?> get_list_cate_data(HttpServletRequest request, @RequestBody Map<String, Object> data) {
        Map<String, Object> response = new HashMap<>();

        try {
            Map<String, Object> user_info = (Map<String, Object>)request.getAttribute("user");
            data.put("user", user_info);
            LOGGER.info("data: {}", data);

            List<Map<String, Object>> rs = this.cateService.get_list_cate_data(data);

            // Tạo response data theo format yêu cầu
            Map<String, Object> responseData = new HashMap<>();
            response.put("error_code", "000");
            response.put("error_message", "");
            if (!rs.isEmpty()) {
                responseData.put("total", rs.get(0).get("total"));
                responseData.put("items", rs);
            } else {
                responseData.put("total", 0);
                responseData.put("items", new ArrayList());
            }

            response.put("data", responseData);

            return ResponseEntity.ok(response);

        } catch (ServiceException e) {
            LOGGER.error("Controller error: get_list_cate_data failed", e);

            response.put("error_code", "001");
            response.put("error_message", e.getMessage());
            response.put("data", null);

            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);

        } catch (Exception e) {
            LOGGER.error("Unexpected error: get_list_cate_data failed", e);

            response.put("error_code", "500");
            response.put("error_message", "System busy, please try again!!!, Internal server error");
            response.put("data", null);

            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }

    private ResponseEntity<?> chartRefused(Map<String, Object> user, Object table) {
        if (table != null && !org.klkt.klktaccouting.portal.CatalogGuard.CHART_TABLES.contains(table.toString())) return null;
        if (catalogGuard.mayEditChart(user)) return null;
        Map<String, Object> refused = new HashMap<>();
        refused.put("errorCode", "403");
        refused.put("errorMessage", org.klkt.klktaccouting.portal.CatalogGuard.CHART_REFUSED);
        refused.put("message", org.klkt.klktaccouting.portal.CatalogGuard.CHART_REFUSED);
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(refused);
    }

    @PostMapping("/upsert")
    public ResponseEntity<?> upsert_cate(HttpServletRequest request, @RequestBody Map<String, Object> data) {
        try {
            Map<String, Object> user_info = (Map<String, Object>)request.getAttribute("user");
            if (data.get("table_code") == null) return ResponseEntity.badRequest().build();
            ResponseEntity<?> chart = chartRefused(user_info, data.get("table_code"));
            if (chart != null) return chart;
            // G14: one active asset card per code in a unit; the legacy procedure accepted duplicates.
            if ("tbldmtaisan".equals(data.get("table_code")) && user_info != null
                && catalogGuard.assetCodeTaken(String.valueOf(user_info.get("tax_code")), String.valueOf(data.get("ma_taisan")), data.get("id"))) {
                Map<String, Object> refused = new HashMap<>();
                refused.put("errorCode", "409");
                refused.put("errorMessage", "Mã tài sản đã có trong sổ của đơn vị. Chọn mã khác.");
                return ResponseEntity.status(HttpStatus.CONFLICT).body(refused);
            }
            data.put("user", user_info);
            LOGGER.info("data: {}", data);
            Map<String, Object> rs = this.cateService.upsert_cate(data);
            Map<String, Object> response = new HashMap<>();
            response.put("errorCode", "000");
            response.put("errorMessage", "");
            response.put("data", rs.get("hdr_id"));
            return ResponseEntity.ok(response);
        } catch (ServiceException e) {
            LOGGER.error("Controller error: upsert_cate failed", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(e.getMessage());
        } catch (Exception e) {
            LOGGER.error("Unexpected error: upsert_cate failed", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("System busy, please try again!!!, Internal server error");
        }
    }

    @PostMapping("/update-status")
    public ResponseEntity<?> update_status(HttpServletRequest request, @RequestBody Map<String, Object> data) {
        try {
            Map<String, Object> user_info = (Map<String, Object>)request.getAttribute("user");
            if (data.get("table_code") == null) return ResponseEntity.badRequest().build();
            ResponseEntity<?> chart = chartRefused(user_info, data.get("table_code"));
            if (chart != null) return chart;
            data.put("user", user_info);
            LOGGER.info("data: {}", data);
            Map<String, Object> rs = this.cateService.update_status(data);
            Map<String, Object> response = new HashMap<>();
            response.put("errorCode", "000");
            response.put("errorMessage", "");
            response.put("data", rs.get("hdr_id"));
            return ResponseEntity.ok(response);
        } catch (ServiceException e) {
            LOGGER.error("Controller error: update_status failed", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(e.getMessage());
        } catch (Exception e) {
            LOGGER.error("Unexpected error: update_status failed", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("System busy, please try again!!!, Internal server error");
        }
    }

    @PostMapping("/taikhoan/update-balance")
    public ResponseEntity<?> dmtaikhoan_update_balance(HttpServletRequest request, @RequestBody Map<String, Object> data) {
        try {
            Map<String, Object> user_info = (Map<String, Object>)request.getAttribute("user");
            ResponseEntity<?> chart = chartRefused(user_info, null);
            if (chart != null) return chart;
            data.put("user", user_info);
            LOGGER.info("data: {}", data);
            Map<String, Object> rs = this.cateService.dmtaikhoan_update_balance(data);
            Map<String, Object> response = new HashMap<>();
            response.put("errorCode", "000");
            response.put("errorMessage", "");
            response.put("data", rs.get("hdr_id"));
            return ResponseEntity.ok(response);
        } catch (ServiceException e) {
            LOGGER.error("Controller error: dmtaikhoan_update_balance failed", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(e.getMessage());
        } catch (Exception e) {
            LOGGER.error("Unexpected error: dmtaikhoan_update_balance failed", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("System busy, please try again!!!, Internal server error");
        }
    }

    @PostMapping("/taikhoan-chitiet/get-balance")
    public ResponseEntity<?> dmtaikhoan_chitiet_get_balance(HttpServletRequest request, @RequestBody Map<String, Object> data) {
        Map<String, Object> response = new HashMap<>();

        try {
            Map<String, Object> user_info = (Map<String, Object>)request.getAttribute("user");
            data.put("user", user_info);
            LOGGER.info("data: {}", data);

            List<Map<String, Object>> rs = this.cateService.dmtaikhoan_chitiet_get_balance(data);

            // Tạo response data theo format yêu cầu
            Map<String, Object> responseData = new HashMap<>();
            response.put("error_code", "000");
            response.put("error_message", "");
            if (!rs.isEmpty()) {
                response.put("data", rs.get(0));
            } else {
                responseData.put("data", new ArrayList());
            }


            return ResponseEntity.ok(response);

        } catch (ServiceException e) {
            LOGGER.error("Controller error: get_list_cate_search failed", e);

            response.put("error_code", "001");
            response.put("error_message", e.getMessage());
            response.put("data", null);

            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);

        } catch (Exception e) {
            LOGGER.error("Unexpected error: get_list_cate_search failed", e);

            response.put("error_code", "500");
            response.put("error_message", "System busy, please try again!!!, Internal server error");
            response.put("data", null);

            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }


    @PostMapping("/update")
    public ResponseEntity<?> update(HttpServletRequest request, @RequestBody Map<String, Object> data) {
        try {
            Map<String, Object> user_info = (Map<String, Object>)request.getAttribute("user");
            data.put("user", user_info);
            LOGGER.info("data: {}", data);
            Map<String, Object> rs = this.cateService.update(data);
            Map<String, Object> response = new HashMap<>();
            response.put("errorCode", "000");
            response.put("errorMessage", "");
            response.put("data", rs.get("update_type"));
            return ResponseEntity.ok(response);
        } catch (ServiceException e) {
            LOGGER.error("Controller error: update failed", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(e.getMessage());
        } catch (Exception e) {
            LOGGER.error("Unexpected error: update failed", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("System busy, please try again!!!, Internal server error");
        }
    }

}
