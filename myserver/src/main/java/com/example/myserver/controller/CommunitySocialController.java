package com.example.myserver.controller;

import com.example.myserver.dto.community.CommunityDtos.*;
import com.example.myserver.dto.community.CommunitySocialDtos.AuthorProfile;
import com.example.myserver.service.community.CommunitySocialService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

/** All routes retain the existing authentication/member-path ownership interceptor. */
@RestController @RequestMapping("/api/members/{memberId}/community")
public class CommunitySocialController {
    private final CommunitySocialService social;
    public CommunitySocialController(CommunitySocialService social){this.social=social;}
    @GetMapping("/following") public Posts following(@PathVariable Long memberId,@RequestParam(defaultValue="ALL")String category,
            @RequestParam(required=false)Long beforeId,@RequestParam(defaultValue="20")int size){return social.following(memberId,category,beforeId,size);}
    @GetMapping("/authors/{authorId}") public AuthorProfile author(@PathVariable Long memberId,@PathVariable Long authorId){return social.author(memberId,authorId);}
    @PutMapping("/authors/{authorId}/follow") public AuthorProfile follow(@PathVariable Long memberId,@PathVariable Long authorId,
            @Valid @RequestBody ActiveRequest request){return social.follow(memberId,authorId,request);}

    /** No retired body/query is bound, so old or malformed input can never create feature data. */
    @RequestMapping({"/topics","/topics/**","/discover","/discover/**","/challenges","/challenges/**","/groups","/groups/**"})
    public void retired(@PathVariable Long memberId){social.retired(memberId);}
}
