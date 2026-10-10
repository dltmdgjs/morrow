package com.daniel.health.morrow;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.RecordedRequest;

/** Synthetic response dispatcher shared by actual UI/state tests, never a user server. */
final class MissionCollectionFixture extends Dispatcher {
    final AtomicReference<LocalDate> day=new AtomicReference<>(LocalDate.now(ZoneId.of("Asia/Seoul")));
    final AtomicReference<JsonObject> current=new AtomicReference<>(collection(day.get(),2,2));
    final AtomicInteger gets=new AtomicInteger(),ensures=new AtomicInteger(),completes=new AtomicInteger(),recordWrites=new AtomicInteger(),legacyCalls=new AtomicInteger();
    volatile boolean absent,unsupported,pendingFirst,failComplete,malformed,completionPrepared,partialCompleteResponse;
    volatile long getDelayMillis,completeDelayMillis,lastCompletedId;

    @Override public MockResponse dispatch(RecordedRequest request){
        String path=request.getPath().split("\\?")[0];String method=request.getMethod();
        if(path.equals("/api/members/17/workout-plans") && "GET".equals(method)){
            JsonObject empty=new JsonObject();empty.addProperty("date",day.get().toString());empty.add("plans",new JsonArray());return json(empty);
        }
        if(path.equals("/api/members/17/daily-missions/today/collection")){
            if("GET".equals(method)){
                int number=gets.incrementAndGet();
                if(absent || unsupported)return error(404);
                if(pendingFirst && number==1)return json(pending(day.get())).setResponseCode(202);
                JsonObject body=malformed?new JsonObject():current.get().deepCopy();
                long delay=getDelayMillis;getDelayMillis=0;
                return json(body).setBodyDelay(delay,TimeUnit.MILLISECONDS);
            }
            if("POST".equals(method)){ensures.incrementAndGet();if(unsupported)return error(404);absent=false;return json(current.get());}
        }
        if(path.startsWith("/api/members/17/daily-missions/items/") && path.endsWith("/complete") && "POST".equals(method)){
            completes.incrementAndGet();completionPrepared=false;lastCompletedId=Long.parseLong(path.split("/")[6]);
            if(failComplete)return error(422);
            JsonObject updated=current.get().deepCopy();boolean found=false;
            for(com.google.gson.JsonElement row:updated.getAsJsonArray("items")){
                JsonObject item=row.getAsJsonObject();if(item.get("id").getAsLong()==lastCompletedId){item.addProperty("status","COMPLETED");item.addProperty("completedAt","2026-10-09T03:00:00Z");found=true;}
            }
            if(!found)return error(404);
            int completed=0;for(com.google.gson.JsonElement row:updated.getAsJsonArray("items"))if("COMPLETED".equals(row.getAsJsonObject().get("status").getAsString()))completed++;
            updated.addProperty("completedCount",completed);updated.addProperty("dailyRewardAwarded",true);
            updated.addProperty("status",completed==updated.get("totalCount").getAsInt()?"COMPLETED":"ACTIVE");current.set(updated);completionPrepared=true;
            JsonObject response=updated.deepCopy();
            if(partialCompleteResponse){response.getAsJsonArray("items").remove(response.getAsJsonArray("items").size()-1);response.addProperty("totalCount",3);response.addProperty("personalCount",1);}
            return json(response).setBodyDelay(completeDelayMillis,TimeUnit.MILLISECONDS);
        }
        if(path.contains("daily-missions")){legacyCalls.incrementAndGet();return error(404);}
        if(!"GET".equals(method)){recordWrites.incrementAndGet();return error(400);}
        if(path.equals("/api/members/17")){
            JsonObject member=new JsonObject();member.addProperty("id",17);member.addProperty("name","합성 검사 계정");member.addProperty("profileCompleted",true);member.addProperty("dailyCalorieGoal",2000);return json(member);
        }
        if(path.endsWith("/daily-records")){
            JsonObject daily=new JsonObject();daily.add("foods",new JsonArray());daily.add("exercises",new JsonArray());daily.add("weight",JsonNull.INSTANCE);
            JsonObject nutrition=new JsonObject();nutrition.addProperty("totalCalories",0);nutrition.addProperty("carbohydrate",0);nutrition.addProperty("protein",0);nutrition.addProperty("fat",0);daily.add("nutritionSummary",nutrition);
            JsonObject exercise=new JsonObject();exercise.addProperty("totalDuration",0);exercise.addProperty("totalCaloriesBurned",0);daily.add("exerciseSummary",exercise);return json(daily);
        }
        return json(new JsonObject());
    }
    static JsonObject collection(LocalDate date,int basics,int personals){
        JsonObject body=pending(date);JsonArray items=new JsonArray();
        String[] titles={"점심 후 10분 걷기","저녁에 채소 한 가지 곁들이기","물을 한 잔 천천히 마시기","잠들기 전 5분 가볍게 스트레칭하기","식사 때 한 입씩 천천히 씹기"};
        String[] categories={"ACTIVITY","NUTRITION","HYDRATION","RECOVERY","NUTRITION"};
        for(int i=0;i<basics+personals;i++){
            JsonObject item=new JsonObject();item.addProperty("id",101+i);item.addProperty("kind",i<basics?"BASIC":"PERSONAL");item.addProperty("category",categories[i]);
            item.addProperty("actionCode","SYNTHETIC_ACTION_"+i);item.addProperty("targetValue",i==0?10:1);item.addProperty("targetUnit",i==0?"분":"회");
            item.addProperty("title",titles[i]);item.addProperty("description",titles[i]+". 몸 상태에 맞게 무리하지 않고 해보세요.");
            item.addProperty("reason",i<basics?"":"합성 검사 자료에서 고른 실천이에요.");item.addProperty("status","ACTIVE");item.add("completedAt",JsonNull.INSTANCE);items.add(item);
        }
        body.add("items",items);body.addProperty("status","ACTIVE");body.addProperty("totalCount",items.size());body.addProperty("basicCount",basics);body.addProperty("personalCount",personals);body.addProperty("generationSource","POLICY");return body;
    }
    static JsonObject pending(LocalDate date){
        JsonObject body=new JsonObject();body.addProperty("id",31);body.addProperty("missionDate",date.toString());body.addProperty("status","PENDING");body.add("items",new JsonArray());
        body.addProperty("completedCount",0);body.addProperty("totalCount",0);body.addProperty("basicCount",0);body.addProperty("personalCount",0);body.addProperty("dailyRewardXp",10);body.addProperty("dailyRewardAwarded",false);body.add("generationSource",JsonNull.INSTANCE);return body;
    }
    private static MockResponse json(JsonObject body){return new MockResponse().setHeader("Content-Type","application/json").setBody(body.toString());}
    private static MockResponse error(int status){return new MockResponse().setResponseCode(status).setHeader("Content-Type","application/json").setBody("{\"message\":\"합성 검사 오류\"}");}
}
