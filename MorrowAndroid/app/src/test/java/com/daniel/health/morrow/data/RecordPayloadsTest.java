package com.daniel.health.morrow.data;
import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;
public class RecordPayloadsTest {
    private Map<String,String> food(){Map<String,String> v=new HashMap<>();v.put("name","밥");v.put("amount","150.5");v.put("calories","200");v.put("carbohydrate","35.2");v.put("protein","4");v.put("fat","2");return v;}
    @Test public void manualNutritionUsesActualPortionWithoutMultiplying(){JsonObject b=RecordPayloads.build("FOOD",LocalDate.now(),"LUNCH",null,food());assertEquals(200,b.get("calories").getAsInt());assertEquals("150.5",b.get("amount").getAsString());assertFalse(b.has("foodMasterId"));}
    @Test public void masterFoodSendsOnlyServerComputedInputs(){JsonObject b=RecordPayloads.build("FOOD",LocalDate.now(),"DINNER",9L,food());assertEquals(9,b.get("foodMasterId").getAsLong());assertFalse(b.has("calories"));assertFalse(b.has("foodName"));}
    @Test public void manualExerciseUsesDurationAndCaloriesBurned(){JsonObject b=RecordPayloads.build("EXERCISE",LocalDate.now(),null,null,Map.of("name","산책","duration","20","calories","80"));assertEquals(20,b.get("duration").getAsInt());assertEquals(80,b.get("caloriesBurned").getAsInt());assertFalse(b.has("durationMinutes"));}
    @Test public void masterExerciseUsesDurationMinutes(){JsonObject b=RecordPayloads.build("EXERCISE",LocalDate.now(),null,5L,Map.of("duration","20"));assertEquals(20,b.get("durationMinutes").getAsInt());assertFalse(b.has("caloriesBurned"));}
    @Test public void rejectsUnknownNutritionInsteadOfFabricatingZero(){Map<String,String> v=food();v.remove("protein");assertThrows(RecordPayloads.Invalid.class,()->RecordPayloads.build("FOOD",LocalDate.now(),"LUNCH",null,v));}
    @Test public void zeroAndNonfiniteWeightsRejected(){for(String value:Arrays.asList("0","-1","NaN","Infinity","70.123"))assertThrows(RecordPayloads.Invalid.class,()->RecordPayloads.build("WEIGHT",LocalDate.now(),null,null,Map.of("weight",value)));}
    @Test public void rejectsFutureDates(){assertThrows(RecordPayloads.Invalid.class,()->RecordPayloads.build("WEIGHT",LocalDate.now().plusDays(1),null,null,Map.of("weight","70")));}
    @Test public void durationCannotBeFractionOrExceedDay(){for(String v:Arrays.asList("0","20.5","1441"))assertThrows(RecordPayloads.Invalid.class,()->RecordPayloads.build("EXERCISE",LocalDate.now(),null,1L,Map.of("duration",v)));}
    @Test public void zeroManualCaloriesAllowedButNegativeNot(){Map<String,String> v=food();v.put("calories","0");assertEquals(0,RecordPayloads.build("FOOD",LocalDate.now(),"SNACK",null,v).get("calories").getAsInt());v.put("calories","-1");assertThrows(RecordPayloads.Invalid.class,()->RecordPayloads.build("FOOD",LocalDate.now(),"SNACK",null,v));}
}
