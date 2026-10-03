package com.example.myserver.controller;
import com.example.myserver.dto.member.*;
import com.example.myserver.service.MemberService;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/members")
public class MemberController {
 private final MemberService service;public MemberController(MemberService service){this.service=service;}
 @PostMapping public ResponseEntity<MemberResponse> create(@Valid @RequestBody MemberCreateRequest r){return ResponseEntity.status(HttpStatus.CREATED).body(service.create(r));}
 @GetMapping("/{memberId}") public MemberResponse get(@PathVariable Long memberId){return service.get(memberId);}
 @PutMapping("/{memberId}") public MemberResponse update(@PathVariable Long memberId,@Valid @RequestBody MemberRequest r){return service.update(memberId,r);}
 @PatchMapping("/{memberId}/profile") public MemberResponse updateProfile(@PathVariable Long memberId,@Valid @RequestBody MemberProfileRequest r){return service.updateProfile(memberId,r);}
 @PostMapping("/{memberId}/profile/goal-preview") public ResponseEntity<GoalPreviewResponse> previewGoals(@PathVariable Long memberId,@Valid @RequestBody GoalPreviewRequest r){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.previewGoals(memberId,r));}
}
