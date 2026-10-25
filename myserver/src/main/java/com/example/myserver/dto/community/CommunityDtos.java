package com.example.myserver.dto.community;

import com.example.myserver.dto.record.RecordFeedbackResponse;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Wire DTOs intentionally contain no private member identity, health row ID/date or body weight. */
public final class CommunityDtos {
    private CommunityDtos(){}
    public record Author(Long id,String nickname){}
    public record Me(Author author,boolean canModerate){}
    public record ProfileRequest(@NotBlank @Size(min=2,max=24) String nickname){}
    public record CreatePostRequest(@NotBlank String clientRequestId,@NotBlank String category,
            @Size(max=2000) String text,String recordType,@Positive Long recordId,Boolean shareNutrition,
            Boolean shareDuration,@Size(max=10) List<@NotNull @Positive Long> recordIds){}
    public record EditPostRequest(@NotNull @Size(max=2000) String text,String category,String recordAction,
            String recordType,@Positive Long recordId,@Size(max=10) List<@NotNull @Positive Long> recordIds,
            Boolean shareNutrition,Boolean shareDuration,String imageAction,Instant expectedUpdatedAt){}
    public record ActiveRequest(@NotNull Boolean active){}
    public record BlockRequest(@NotNull Boolean blocked){}
    public record CreateCommentRequest(@NotBlank String clientRequestId,@NotBlank @Size(max=1000) String text){}
    public record EditCommentRequest(@NotBlank @Size(max=1000) String text){}
    public record ReportRequest(@NotNull @Positive Long postId,@Positive Long commentId,
            @NotBlank String reason,@Size(max=500) String detail){}
    public record ResolveRequest(@NotBlank String action){}
    public record PlanImportRequest(@NotBlank String clientRequestId,@NotNull LocalDate date,
            @NotNull @Positive Long exerciseMasterId,@NotNull @Min(1) @Max(180) Integer durationMinutes){}
    public record CompletePlanRequest(@NotNull LocalDate date){}
    public record RecordSnapshot(String kind,String name,BigDecimal amount,String unit,Integer calories,
            BigDecimal carbohydrate,BigDecimal protein,BigDecimal fat,Integer durationMinutes,
            Long foodMasterId,Long exerciseMasterId,String nutritionSource){}
    public record GroupSummary(Long id,String name){}
    public record Post(Long id,String category,String text,Instant createdAt,Instant updatedAt,
            Author author,boolean mine,boolean imageAvailable,RecordSnapshot record,
            long cheerCount,long commentCount,boolean cheered,boolean saved,List<RecordSnapshot> records,GroupSummary group){
        public Post(Long id,String category,String text,Instant createdAt,Instant updatedAt,
                Author author,boolean mine,boolean imageAvailable,RecordSnapshot record,
                long cheerCount,long commentCount,boolean cheered,boolean saved,List<RecordSnapshot> records){
            this(id,category,text,createdAt,updatedAt,author,mine,imageAvailable,record,cheerCount,commentCount,cheered,saved,records,null);
        }
    }
    public record Posts(List<Post> posts,boolean hasMore,Long nextBeforeId){}
    public record Comment(Long id,String text,Instant createdAt,Author author,boolean mine){}
    public record Comments(List<Comment> comments,boolean hasMore,Long nextBeforeId){}
    public record Blocks(List<Author> authors){}
    public record Report(Long id,Long postId,Long commentId,String reason,String detail,String status,
            String resolutionAction,Instant createdAt,Author reporter,Post post,Comment comment){}
    public record Reports(List<Report> reports,boolean hasMore,Long nextBeforeId){}
    public record Plan(Long id,LocalDate date,String name,Integer durationMinutes,Long exerciseMasterId,
            boolean completed,Long exerciseRecordId,Integer caloriesBurned){}
    public record Plans(LocalDate date,List<Plan> plans,RecordFeedbackResponse recordFeedback) {
        public Plans(LocalDate date,List<Plan> plans){this(date,plans,null);}
    }
}
