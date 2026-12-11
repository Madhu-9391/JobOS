package com.jobos.browseragent.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobos.browseragent.dto.BrowserAgentPairing;
import com.jobos.browseragent.dto.BrowserAgentStatus;
import com.jobos.browseragent.service.BrowserAgentService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/browser-agent")
@RequiredArgsConstructor
public class BrowserAgentController {
    private final BrowserAgentService agents;
    @org.springframework.beans.factory.annotation.Autowired private com.jobos.browseragent.service.ApplicationFormAnswerService formAnswers;
    public record FormAnswerRequest(@NotNull UUID commandId,@NotBlank @Size(max=500) String question,
        @NotNull @Size(max=2000) String background,@NotNull @Size(max=200) String title,
        @NotNull @Size(max=200) String company,@NotNull @Size(max=5000) String description){}
    @PostMapping("/worker/form-answer")
    public ResponseEntity<java.util.Map<String,String>> formAnswer(@RequestHeader(value="X-JobOS-Device-Token",required=false) String token,@Valid @RequestBody FormAnswerRequest request){
        UUID user=agents.authorizeFormAnswer(token,request.commandId());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(java.util.Map.of("answer",formAnswers.answer(user,request.question(),request.background(),request.title(),request.company(),request.description())));
    }
    public record PairRequest(@NotBlank @Size(max=80) String label) { }
    public record ResultRequest(@NotNull UUID commandId, int httpStatus, JsonNode body) { }

    @GetMapping("/status")
    public ResponseEntity<BrowserAgentStatus> status(Authentication authentication) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(agents.status((UUID)authentication.getPrincipal()));
    }
    @PostMapping("/pair")
    public ResponseEntity<BrowserAgentPairing> pair(Authentication authentication,@Valid @RequestBody PairRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(agents.pair((UUID)authentication.getPrincipal(),request.label()));
    }
    @DeleteMapping("/device")
    public ResponseEntity<Void> revoke(Authentication authentication) {
        agents.revoke((UUID)authentication.getPrincipal()); return ResponseEntity.noContent().build();
    }
    // Only these exact worker endpoints are excluded from user JWT auth. Every request must
    // independently authenticate its device credential; no account IDs are accepted from agents.
    @PostMapping("/worker/poll")
    public ResponseEntity<BrowserAgentService.AgentCommand> poll(@RequestHeader(value="X-JobOS-Device-Token",required=false) String token) {
        var command=agents.poll(token);
        return command==null ? ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build()
                : ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(command);
    }
    @PostMapping("/worker/result")
    public ResponseEntity<Void> result(@RequestHeader(value="X-JobOS-Device-Token",required=false) String token,@Valid @RequestBody ResultRequest request) {
        agents.complete(token,request.commandId(),request.httpStatus(),request.body());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
