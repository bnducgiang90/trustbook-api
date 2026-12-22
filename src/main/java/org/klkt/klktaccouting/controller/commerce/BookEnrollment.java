package org.klkt.klktaccouting.controller.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.web.security.OpsAccess;
import org.klkt.klktaccouting.service.commerce.*;
import org.klkt.klktaccouting.web.multipart.EvidenceUpload;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.util.*;

@RestController
@RequestMapping("/api/commerce")
@RequiredArgsConstructor
public class BookEnrollment {
    private final EnrollmentService books;
    private final OpeningService opening;
    private final SignupService signup;
    private final ObjectMapper mapper;
    @Value("${TRUSTBOOK_ENROLLMENT_KEY:}") private String key;

    private ObjectNode scope(Map<String,Object> user,UUID wid,UUID id) {
        String uid=OpsAccess.uid(user);
        return mapper.createObjectNode().put("uid",uid).put("actor",uid).put("wid",wid.toString()).put("id",Objects.toString(id,null));
    }

    @GetMapping("/workspaces/{wid}/setup-draft")
    public JsonNode readDraft(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid) throws SQLException {
        return books.draft(scope(user,wid,null));
    }

    @PutMapping("/workspaces/{wid}/setup-draft")
    public JsonNode saveDraft(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,
                              @RequestBody JsonNode input) throws SQLException {
        return books.save(scope(user,wid,null),input);
    }

    @PostMapping("/workspaces/{wid}/book-requests")
    public JsonNode apply(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,
                          @RequestBody JsonNode input) throws SQLException {
        return books.apply(scope(user,wid,null),input);
    }

    @PostMapping("/workspaces/{wid}/book-requests/{id}/reply")
    public JsonNode reply(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,
                          @PathVariable UUID id,@RequestBody JsonNode input) throws SQLException {
        return books.reply(scope(user,wid,id),input);
    }

    @PostMapping(value="/workspaces/{wid}/book-requests/{id}/files",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public JsonNode attach(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,
                           @PathVariable UUID id,@RequestParam("file") MultipartFile file) throws SQLException {
        return books.attach(scope(user,wid,id),EvidenceUpload.prepare(file,OpsAccess.uid(user),"customer",wid,5*1024*1024));
    }

    private void authorize(String supplied) {
        if(key.length()<32 || !MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8),supplied.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    @PostMapping("/book-reviews/{id}")
    public void review(@PathVariable UUID id,@RequestHeader(value="X-Enrollment-Key",defaultValue="") String supplied,
                       @RequestBody JsonNode input) throws SQLException {
        authorize(supplied);
        books.decide(mapper.createObjectNode().put("id",id.toString()).put("actor","enrollment-key"),input);
    }

    @PostMapping(value="/book-reviews/{id}",params="action=confirm-recovery")
    public void confirmRecovery(@PathVariable UUID id,@RequestHeader(value="X-Enrollment-Key",defaultValue="") String supplied,
                       @RequestBody JsonNode input) throws SQLException {
        authorize(supplied);
        books.recover(mapper.createObjectNode().put("id",id.toString()).put("actor","retention-operator"),input);
    }

    @PostMapping(value="/book-reviews/{id}",params="action=handover")
    public void handover(@PathVariable UUID id,@RequestHeader(value="X-Enrollment-Key",defaultValue="") String supplied,
                       @RequestBody JsonNode input) throws SQLException {
        authorize(supplied);
        books.transfer(mapper.createObjectNode().put("id",id.toString()).put("actor","enrollment-key"),input);
    }

    @PostMapping("/signup/trial")
    public JsonNode trial(@RequestAttribute("user") Map<String,Object> user,@RequestBody JsonNode input) throws SQLException {
        var scope=mapper.createObjectNode().put("uid",OpsAccess.uid(user)).put("trial",true);
        var result=signup.create(signup.prepare(scope,input));
        if (result.hasNonNull("request")) {
            opening.settle(mapper.createObjectNode().put("trial",true).set("id",result.required("request")));
        }
        return signup.status(result);
    }
}
