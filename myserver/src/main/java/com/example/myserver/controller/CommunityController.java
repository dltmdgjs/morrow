package com.example.myserver.controller;

import com.example.myserver.dto.community.CommunityDtos.*;
import com.example.myserver.service.community.CommunityService;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import com.example.myserver.exception.ErrorResponse;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

/** Each memberId is checked by the existing authenticated self-ownership interceptor. */
@RestController
@RequestMapping("/api/members/{memberId}/community")
public class CommunityController {
    private final CommunityService community;
    public CommunityController(CommunityService community){this.community=community;}
    @GetMapping("/me") public Me me(@PathVariable Long memberId){return community.me(memberId);}
    @PutMapping("/profile") public Me profile(@PathVariable Long memberId,@Valid @RequestBody ProfileRequest request){return community.profile(memberId,request);}
    @GetMapping("/posts") public Posts feed(@PathVariable Long memberId,
            @RequestParam(defaultValue="ALL")String category,@RequestParam(defaultValue="ALL")String view,
            @RequestParam(required=false)Long beforeId,@RequestParam(defaultValue="20")int size){return community.feed(memberId,category,view,beforeId,size);}
    @GetMapping("/posts/{postId}") public Post detail(@PathVariable Long memberId,@PathVariable Long postId){return community.detail(memberId,postId);}
    @PostMapping(value="/posts",consumes=MediaType.APPLICATION_JSON_VALUE) @ResponseStatus(HttpStatus.CREATED)
    public Post create(@PathVariable Long memberId,@Valid @RequestBody CreatePostRequest request){return community.create(memberId,request,null);}
    @PostMapping(value="/posts",consumes=MediaType.MULTIPART_FORM_DATA_VALUE) @ResponseStatus(HttpStatus.CREATED)
    public Post createPhoto(@PathVariable Long memberId,@Valid @RequestPart("data")CreatePostRequest request,
            @RequestPart(value="image",required=false)MultipartFile image){return community.create(memberId,request,image);}
    @PatchMapping(value="/posts/{postId}",consumes=MediaType.APPLICATION_JSON_VALUE)
    public Post edit(@PathVariable Long memberId,@PathVariable Long postId,
            @Valid @RequestBody EditPostRequest request){return community.edit(memberId,postId,request,null);}
    @PatchMapping(value="/posts/{postId}",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public Post editPhoto(@PathVariable Long memberId,@PathVariable Long postId,
            @Valid @RequestPart("data")EditPostRequest request,
            @RequestPart(value="image",required=false)MultipartFile image){return community.edit(memberId,postId,request,image);}
    @DeleteMapping("/posts/{postId}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long memberId,@PathVariable Long postId){community.delete(memberId,postId);}
    @GetMapping("/posts/{postId}/image") public ResponseEntity<byte[]> image(@PathVariable Long memberId,@PathVariable Long postId){
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options","nosniff").body(community.image(memberId,postId));
    }
    @PutMapping("/posts/{postId}/cheer") public Post cheer(@PathVariable Long memberId,@PathVariable Long postId,@Valid @RequestBody ActiveRequest request){return community.react(memberId,postId,"CHEER",request);}
    @PutMapping("/posts/{postId}/bookmark") public Post bookmark(@PathVariable Long memberId,@PathVariable Long postId,@Valid @RequestBody ActiveRequest request){return community.react(memberId,postId,"SAVE",request);}
    @GetMapping("/posts/{postId}/comments") public Comments comments(@PathVariable Long memberId,@PathVariable Long postId,@RequestParam(required=false)Long beforeId,@RequestParam(defaultValue="20")int size){return community.comments(memberId,postId,beforeId,size);}
    @PostMapping("/posts/{postId}/comments") @ResponseStatus(HttpStatus.CREATED)
    public Comment comment(@PathVariable Long memberId,@PathVariable Long postId,@Valid @RequestBody CreateCommentRequest request){return community.comment(memberId,postId,request);}
    @PatchMapping("/comments/{commentId}") public Comment editComment(@PathVariable Long memberId,@PathVariable Long commentId,@Valid @RequestBody EditCommentRequest request){return community.editComment(memberId,commentId,request);}
    @DeleteMapping("/comments/{commentId}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteComment(@PathVariable Long memberId,@PathVariable Long commentId){community.deleteComment(memberId,commentId);}
    @PostMapping("/reports") @ResponseStatus(HttpStatus.CREATED)
    public Report report(@PathVariable Long memberId,@Valid @RequestBody ReportRequest request){return community.report(memberId,request);}
    @GetMapping("/blocks") public Blocks blocks(@PathVariable Long memberId){return community.blocks(memberId);}
    @PutMapping("/posts/{postId}/hidden")
    public ActiveRequest hidePost(@PathVariable Long memberId,@PathVariable Long postId,@Valid @RequestBody ActiveRequest request){community.hidePost(memberId,postId,request);return request;}
    @PutMapping("/comments/{commentId}/anonymous-hidden")
    public ActiveRequest hideAnonymousComments(@PathVariable Long memberId,@PathVariable Long commentId,@Valid @RequestBody ActiveRequest request){community.hideAnonymousComments(memberId,commentId,request);return request;}
    @GetMapping("/hidden") public Hidden hidden(@PathVariable Long memberId){return community.hidden(memberId);}
    @DeleteMapping("/hidden/{entryId}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeHidden(@PathVariable Long memberId,@PathVariable Long entryId){community.removeHidden(memberId,entryId);}
    @PutMapping("/blocks/{authorId}") public Blocks block(@PathVariable Long memberId,@PathVariable Long authorId,@Valid @RequestBody BlockRequest request){return community.block(memberId,authorId,request);}
    @GetMapping("/reports") public Reports reports(@PathVariable Long memberId,@RequestParam(required=false)Long beforeId,@RequestParam(defaultValue="20")int size){return community.reports(memberId,beforeId,size);}
    @PostMapping("/reports/{reportId}/resolve") public Report resolve(@PathVariable Long memberId,@PathVariable Long reportId,@Valid @RequestBody ResolveRequest request){return community.resolve(memberId,reportId,request);}
    @GetMapping("/plans") public Plans plans(@PathVariable Long memberId,@RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE)LocalDate date){return community.plans(memberId,date);}
    @PostMapping("/posts/{postId}/plan") @ResponseStatus(HttpStatus.CREATED)
    public Plans importPlan(@PathVariable Long memberId,@PathVariable Long postId,@Valid @RequestBody PlanImportRequest request){return community.importPlan(memberId,postId,request);}
    @PostMapping("/plans/{planId}/complete") public Plans completePlan(@PathVariable Long memberId,@PathVariable Long planId,@Valid @RequestBody CompletePlanRequest request){return community.completePlan(memberId,planId,request);}
    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<ErrorResponse> missingPart(MissingServletRequestPartException ignored){
        return ResponseEntity.badRequest().body(new ErrorResponse(400,"게시글 정보와 사진을 다시 확인해 주세요.",Map.of(),LocalDateTime.now()));
    }
}
