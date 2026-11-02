package com.example.myserver.dto.community;

import com.example.myserver.dto.community.CommunityDtos.Author;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Public social DTOs carry no private member identifiers, health rows or other users' progress. */
public final class CommunitySocialDtos {
    private CommunitySocialDtos(){}
    public record Topic(String code,String label){}
    public record Topics(List<Topic> availableTopics,List<String> selectedTopics){}
    public record TopicsRequest(@NotNull @Size(max=3) List<@NotBlank String> topics){}
    public record AuthorProfile(Author author,boolean mine,boolean following,boolean canFollow,long postCount,long followerCount,long followingCount){}
    public record Challenge(String code,String title,String description,String topic,int targetDays,int minimumMinutes,
            boolean joined,int completedDays,long participantCount,boolean completed,boolean recordLinked){}
    public record Challenges(LocalDate weekStart,LocalDate weekEnd,List<Challenge> challenges){}
    public record ParticipationRequest(@NotNull Boolean active,@NotNull LocalDate weekStart){}
    public record CreateGroupRequest(@NotBlank String clientRequestId,@NotBlank @Size(min=2,max=40) String name,
            @Size(max=300) String description,@NotBlank String topic){}
    public record EditGroupRequest(@NotBlank @Size(min=2,max=40) String name,@Size(max=300) String description,@NotBlank String topic){}
    public record Group(Long id,String name,String description,String topic,Author owner,boolean mine,boolean joined,boolean closed,long memberCount,Instant createdAt){}
    public record Groups(List<Group> groups,boolean hasMore,Long nextBeforeId){}
}
