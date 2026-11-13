package com.example.myserver.dto.community;

import com.example.myserver.dto.community.CommunityDtos.Author;

/** Public feed-author metadata only; retired groups/challenges have no request or response DTOs. */
public final class CommunitySocialDtos {
    private CommunitySocialDtos(){}
    public record AuthorProfile(Author author,boolean mine,boolean following,boolean canFollow,
            long postCount,long followerCount,long followingCount){}
}
