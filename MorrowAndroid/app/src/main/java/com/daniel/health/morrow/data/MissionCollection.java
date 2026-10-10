package com.daniel.health.morrow.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Immutable, validated collection contract. Legacy single missions are deliberately not a list. */
public final class MissionCollection {
    public final long id;
    public final String missionDate,status,generationSource;
    public final List<Item> items;
    public final int completedCount,totalCount,basicCount,personalCount,dailyRewardXp;
    public final boolean dailyRewardAwarded;

    private MissionCollection(JsonObject value,List<Item> rows) {
        id=positiveId(value,"id");missionDate=requiredString(value,"missionDate");
        try { LocalDate.parse(missionDate); } catch(DateTimeParseException invalid) { throw invalid("missionDate"); }
        status=oneOf(value,"status","PENDING","ACTIVE","COMPLETED");
        generationSource=isPending()?optionalString(value,"generationSource"):requiredString(value,"generationSource");
        completedCount=count(value,"completedCount");totalCount=count(value,"totalCount");
        basicCount=count(value,"basicCount");personalCount=count(value,"personalCount");
        dailyRewardXp=count(value,"dailyRewardXp");
        if(dailyRewardXp!=10)throw invalid("dailyRewardXp");
        JsonElement reward=value.get("dailyRewardAwarded");
        if(reward==null || !reward.isJsonPrimitive() || !reward.getAsJsonPrimitive().isBoolean())throw invalid("dailyRewardAwarded");
        dailyRewardAwarded=reward.getAsBoolean();
        int basics=0,personals=0,completed=0;
        for(Item item:rows){if("BASIC".equals(item.kind))basics++;else personals++;if(item.isCompleted())completed++;}
        if(totalCount!=rows.size() || completedCount!=completed || basicCount!=basics || personalCount!=personals)throw invalid("counts");
        if(isPending()){
            if(!rows.isEmpty())throw invalid("PENDING");
        }else{
            if(rows.size()<3 || rows.size()>5 || basics<1)throw invalid("items");
            if(isCompleted()!=(completed==rows.size()))throw invalid("status");
        }
        items=Collections.unmodifiableList(new ArrayList<>(rows));
    }

    public static MissionCollection parse(JsonObject value) {
        if(value==null || !value.has("items") || !value.get("items").isJsonArray())throw invalid("items");
        List<Item> rows=new ArrayList<>();Set<Long> ids=new HashSet<>();Set<String> actions=new HashSet<>();
        for(JsonElement element:value.getAsJsonArray("items")){
            if(!element.isJsonObject())throw invalid("item");
            Item item=new Item(element.getAsJsonObject());
            if(!ids.add(item.id))throw invalid("duplicate id");
            if(!actions.add(item.actionCode))throw invalid("duplicate actionCode");rows.add(item);
        }
        return new MissionCollection(value,rows);
    }

    public boolean isPending(){return "PENDING".equals(status);}
    public boolean isCompleted(){return "COMPLETED".equals(status);}
    public Item item(long itemId){for(Item item:items)if(item.id==itemId)return item;return null;}
    public List<Item> itemsOfKind(String kind){
        List<Item> rows=new ArrayList<>();for(Item item:items)if(item.kind.equals(kind))rows.add(item);
        return Collections.unmodifiableList(rows);
    }

    public static final class Item {
        public final long id;
        public final String kind,category,actionCode,targetUnit,title,description,reason,status,completedAt;
        public final double targetValue;
        private Item(JsonObject value){
            id=positiveId(value,"id");kind=oneOf(value,"kind","BASIC","PERSONAL");
            category=oneOf(value,"category","NUTRITION","ACTIVITY","HYDRATION","RECOVERY");
            actionCode=requiredString(value,"actionCode");targetUnit=requiredString(value,"targetUnit");
            title=requiredString(value,"title");description=requiredString(value,"description");
            reason=optionalString(value,"reason");status=oneOf(value,"status","ACTIVE","COMPLETED");
            JsonElement target=value.get("targetValue");
            if(target==null || !target.isJsonPrimitive() || !target.getAsJsonPrimitive().isNumber())throw invalid("targetValue");
            targetValue=target.getAsDouble();
            if(!Double.isFinite(targetValue) || targetValue<=0)throw invalid("targetValue");
            completedAt=optionalString(value,"completedAt");
            if(isCompleted()){
                if(completedAt.isEmpty())throw invalid("completedAt");
                try{Instant.parse(completedAt);}catch(DateTimeParseException invalid){throw invalid("completedAt");}
            }else if(!completedAt.isEmpty())throw invalid("completedAt");
        }
        public boolean isCompleted(){return "COMPLETED".equals(status);}
    }

    private static String requiredString(JsonObject value,String key){String result=optionalString(value,key);if(result.trim().isEmpty())throw invalid(key);return result;}
    private static String optionalString(JsonObject value,String key){
        JsonElement element=value.get(key);if(element==null || element.isJsonNull())return "";
        if(!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())throw invalid(key);
        return element.getAsString();
    }
    private static String oneOf(JsonObject value,String key,String... allowed){String result=requiredString(value,key);for(String option:allowed)if(option.equals(result))return result;throw invalid(key);}
    private static long positiveId(JsonObject value,String key){long result=integer(value,key);if(result<=0)throw invalid(key);return result;}
    private static int count(JsonObject value,String key){long result=integer(value,key);if(result<0 || result>Integer.MAX_VALUE)throw invalid(key);return (int)result;}
    private static long integer(JsonObject value,String key){
        JsonElement element=value.get(key);
        if(element==null || !element.isJsonPrimitive())throw invalid(key);
        JsonPrimitive primitive=element.getAsJsonPrimitive();if(!primitive.isNumber())throw invalid(key);
        try{return new BigDecimal(primitive.getAsString()).longValueExact();}catch(ArithmeticException|NumberFormatException invalid){throw invalid(key);}
    }
    private static IllegalArgumentException invalid(String field){return new IllegalArgumentException("Invalid mission collection: "+field);}
}
