package com.daniel.health.morrow.data;

import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

/** Pure request validation. Nutrition values for manual food input refer to the entered portion. */
public final class RecordPayloads {
    private RecordPayloads() {}
    public static final class Invalid extends IllegalArgumentException {
        public final String field;
        public Invalid(String field, String message) { super(message); this.field = field; }
    }
    public static JsonObject build(String type, LocalDate date, String meal, Long master, Map<String,String> values) {
        if (date == null || date.isAfter(LocalDate.now())) throw new Invalid("date", "오늘 또는 이전 날짜를 선택해주세요.");
        JsonObject body = new JsonObject(); body.addProperty("date", date.toString());
        if ("WEIGHT".equals(type)) { body.addProperty("weight", decimal(values,"weight",true,4)); return body; }
        if ("FOOD".equals(type)) {
            if (!java.util.Arrays.asList("BREAKFAST","LUNCH","DINNER","SNACK").contains(meal)) throw new Invalid("mealType","식사 시간을 선택해주세요.");
            body.addProperty("mealType",meal); body.addProperty("amount",decimal(values,"amount",true,6));
            if (master != null) body.addProperty("foodMasterId",master);
            else {
                body.addProperty("foodName",name(values,"name")); body.addProperty("calories",integer(values,"calories",0,Integer.MAX_VALUE));
                for(String field:new String[]{"carbohydrate","protein","fat"}) body.addProperty(field,decimal(values,field,false,6));
            }
        } else if ("EXERCISE".equals(type)) {
            int duration=integer(values,"duration",1,1440);
            if (master != null) {body.addProperty("exerciseMasterId",master);body.addProperty("durationMinutes",duration);}
            else {body.addProperty("exerciseName",name(values,"name"));body.addProperty("duration",duration);body.addProperty("caloriesBurned",integer(values,"calories",0,Integer.MAX_VALUE));}
        } else throw new Invalid("type","지원하지 않는 기록 종류입니다.");
        return body;
    }
    private static String name(Map<String,String> fields,String key){String value=fields.getOrDefault(key,"").trim();if(value.isEmpty()||value.length()>150)throw new Invalid(key,"이름은 1~150자로 입력해주세요.");return value;}
    private static BigDecimal decimal(Map<String,String> fields,String key,boolean positive,int digits){
        try {BigDecimal value=new BigDecimal(fields.getOrDefault(key,"").trim());if(value.signum()<(positive?1:0)||value.scale()>2||value.precision()-value.scale()>digits)throw new NumberFormatException();return value;}
        catch(NumberFormatException e){throw new Invalid(key,(positive?"0보다 큰":"0 이상의")+" 숫자를 소수점 둘째 자리까지 입력해주세요.");}
    }
    private static int integer(Map<String,String> fields,String key,int min,int max){try{int value=Integer.parseInt(fields.getOrDefault(key,"").trim());if(value<min||value>max)throw new NumberFormatException();return value;}catch(NumberFormatException e){throw new Invalid(key,key.equals("duration")?"활동 시간은 1~1,440분의 정수로 입력해주세요.":"0 이상의 정수를 입력해주세요.");}}
}
