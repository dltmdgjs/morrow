package com.example.myserver.controller;

import com.example.myserver.dto.community.CommunityDtos.*;
import com.example.myserver.dto.community.CommunitySocialDtos.*;
import com.example.myserver.service.community.CommunitySocialService;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import com.example.myserver.exception.ErrorResponse;
import java.time.LocalDateTime;
import java.util.Map;

/** Uses the same authenticated member-path ownership interceptor as v1. */
@RestController @RequestMapping("/api/members/{memberId}/community")
public class CommunitySocialController {
    private final CommunitySocialService social;
    public CommunitySocialController(CommunitySocialService social){this.social=social;}
    @GetMapping("/topics") public Topics topics(@PathVariable Long memberId){return social.topics(memberId);}
    @PutMapping("/topics") public Topics topics(@PathVariable Long memberId,@Valid @RequestBody TopicsRequest request){return social.topics(memberId,request);}
    @GetMapping("/discover") public Posts discover(@PathVariable Long memberId,@RequestParam(required=false)String topic,@RequestParam(required=false)Long beforeId,@RequestParam(defaultValue="20")int size){return social.discover(memberId,topic,beforeId,size);}
    @GetMapping("/following") public Posts following(@PathVariable Long memberId,@RequestParam(defaultValue="ALL")String category,@RequestParam(required=false)Long beforeId,@RequestParam(defaultValue="20")int size){return social.following(memberId,category,beforeId,size);}
    @GetMapping("/authors/{authorId}") public AuthorProfile author(@PathVariable Long memberId,@PathVariable Long authorId){return social.author(memberId,authorId);}
    @PutMapping("/authors/{authorId}/follow") public AuthorProfile follow(@PathVariable Long memberId,@PathVariable Long authorId,@Valid @RequestBody ActiveRequest request){return social.follow(memberId,authorId,request);}
    @GetMapping("/challenges") public Challenges challenges(@PathVariable Long memberId){return social.challenges(memberId);}
    @PutMapping("/challenges/{code}/participation") public Challenges participate(@PathVariable Long memberId,@PathVariable String code,@Valid @RequestBody ParticipationRequest request){return social.participate(memberId,code,request);}
    @GetMapping("/groups") public Groups groups(@PathVariable Long memberId,@RequestParam(defaultValue="ALL")String view,@RequestParam(required=false)String topic,@RequestParam(required=false)Long beforeId,@RequestParam(defaultValue="20")int size){return social.groups(memberId,view,topic,beforeId,size);}
    @PostMapping("/groups") @ResponseStatus(HttpStatus.CREATED) public Group createGroup(@PathVariable Long memberId,@Valid @RequestBody CreateGroupRequest request){return social.createGroup(memberId,request);}
    @GetMapping("/groups/{groupId}") public Group group(@PathVariable Long memberId,@PathVariable Long groupId){return social.group(memberId,groupId);}
    @PatchMapping("/groups/{groupId}") public Group editGroup(@PathVariable Long memberId,@PathVariable Long groupId,@Valid @RequestBody EditGroupRequest request){return social.editGroup(memberId,groupId,request);}
    @PutMapping("/groups/{groupId}/membership") public Group membership(@PathVariable Long memberId,@PathVariable Long groupId,@Valid @RequestBody ActiveRequest request){return social.membership(memberId,groupId,request);}
    @PostMapping("/groups/{groupId}/close") public Group close(@PathVariable Long memberId,@PathVariable Long groupId){return social.closeGroup(memberId,groupId);}
    @GetMapping("/groups/{groupId}/posts") public Posts groupPosts(@PathVariable Long memberId,@PathVariable Long groupId,@RequestParam(required=false)Long beforeId,@RequestParam(defaultValue="20")int size){return social.groupPosts(memberId,groupId,beforeId,size);}
    @PostMapping(value="/groups/{groupId}/posts",consumes=MediaType.APPLICATION_JSON_VALUE) @ResponseStatus(HttpStatus.CREATED)
    public Post createPost(@PathVariable Long memberId,@PathVariable Long groupId,@Valid @RequestBody CreatePostRequest request){return social.createGroupPost(memberId,groupId,request,null);}
    @PostMapping(value="/groups/{groupId}/posts",consumes=MediaType.MULTIPART_FORM_DATA_VALUE) @ResponseStatus(HttpStatus.CREATED)
    public Post createPhotoPost(@PathVariable Long memberId,@PathVariable Long groupId,@Valid @RequestPart("data")CreatePostRequest request,@RequestPart(value="image",required=false)MultipartFile image){return social.createGroupPost(memberId,groupId,request,image);}
    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<ErrorResponse> missingPart(MissingServletRequestPartException ignored){
        return ResponseEntity.badRequest().body(new ErrorResponse(400,"게시글 정보와 사진을 다시 확인해 주세요.",Map.of(),LocalDateTime.now()));
    }
}
