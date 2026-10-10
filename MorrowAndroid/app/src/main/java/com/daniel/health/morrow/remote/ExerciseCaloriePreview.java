package com.daniel.health.morrow.remote;

import com.daniel.health.morrow.data.RecordPayloads;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Read-only, debounced server estimates. All calls and callbacks run on the UI thread. */
public final class ExerciseCaloriePreview {
    public static final long INPUT_DELAY_MS = 250;
    public interface Cancel { void cancel(); }
    public interface Scheduler { Cancel schedule(Runnable action, long delayMillis); }
    public interface Estimator { Cancel estimate(JsonObject request, HealthGateway.Callback<JsonObject> callback); }
    public enum Status { PROMPT, INVALID, LOADING, READY, ERROR }
    public enum WeightSource { SAME_DAY, PREVIOUS_RECORD, NEXT_RECORD }
    public static final class Snapshot {
        public final Status status;
        public final Integer calories;
        public final BigDecimal bodyWeight;
        public final String message;
        public final boolean unauthorized;
        public final boolean weightRequired;
        public final LocalDate bodyWeightRecordedDate;
        public final WeightSource bodyWeightSource;
        private Snapshot(Status status, Integer calories, BigDecimal weight, String message, boolean unauthorized) {
            this(status,calories,weight,message,unauthorized,false,null,null);
        }
        private Snapshot(Status status,Integer calories,BigDecimal weight,String message,boolean unauthorized,
                         boolean weightRequired,LocalDate recordedDate,WeightSource source) {
            this.status=status;this.calories=calories;this.bodyWeight=weight;this.message=message;this.unauthorized=unauthorized;
            this.weightRequired=weightRequired;this.bodyWeightRecordedDate=recordedDate;this.bodyWeightSource=source;
        }
        public String description() {
            if(status!=Status.READY)return message;
            String weight=bodyWeight.stripTrailingZeros().toPlainString()+" kg";
            if(bodyWeightSource==null)return "계산에 사용한 체중 "+weight+" · 실제 소모량과 다를 수 있어요.";
            String basis=bodyWeightRecordedDate.format(DateTimeFormatter.ofPattern("yyyy.M.d"))+" 체중 "+weight+" 기준";
            return bodyWeightSource==WeightSource.NEXT_RECORD?basis+"\n이전 기록이 없어 가장 가까운 이후 체중으로 계산했어요."
                    :basis+" · 실제 소모량과 다를 수 있어요.";
        }
    }
    private final Scheduler scheduler;
    private final Estimator estimator;
    private final BooleanSupplier sessionValid;
    private final Consumer<Snapshot> listener;
    private Cancel pending, request;
    private long generation;
    private String requestKey;

    public ExerciseCaloriePreview(Scheduler scheduler, Estimator estimator, BooleanSupplier sessionValid,
                                  Consumer<Snapshot> listener) {
        this.scheduler=scheduler;this.estimator=estimator;this.sessionValid=sessionValid;this.listener=listener;
    }

    public void update(boolean manual, Long masterId, LocalDate date, String minutes) {
        if (!sessionValid.getAsBoolean()) { stop(); publish(Status.ERROR,"로그인이 필요해요. 다시 로그인해 주세요.",true); return; }
        if (manual || masterId == null || masterId <= 0) {
            stop();publish(Status.PROMPT,"운동을 선택하면 소모 칼로리를 확인할 수 있어요.",false);return;
        }
        if (minutes == null || minutes.trim().isEmpty()) {
            stop();publish(Status.PROMPT,"활동 시간을 입력해주세요.",false);return;
        }
        final JsonObject body;
        try { body=RecordPayloads.build("EXERCISE",date,"BREAKFAST",masterId,Collections.singletonMap("duration",minutes)); }
        catch (RecordPayloads.Invalid invalid) { stop();publish(Status.INVALID,invalid.getMessage(),false);return; }
        String key=body.toString();
        if (key.equals(requestKey)) return;
        stop();requestKey=key;
        long epoch=generation;
        publish(Status.LOADING,"계산 중…",false);
        pending=scheduler.schedule(()->{
            if (!current(epoch)) return;
            pending=null;
            Cancel launched=estimator.estimate(body.deepCopy(),new HealthGateway.Callback<JsonObject>() {
                public void onSuccess(JsonObject value) {
                    if (!current(epoch)) return;
                    request=null;
                    try {
                        if (number(value,"exerciseMasterId").longValueExact()!=masterId
                                ||number(value,"durationMinutes").intValueExact()!=body.get("durationMinutes").getAsInt())
                            throw new IllegalArgumentException();
                        int calories=number(value,"estimatedCalories").intValueExact();
                        BigDecimal weight=number(value,"bodyWeightUsed");
                        if (calories<0||weight.signum()<=0) throw new IllegalArgumentException();
                        LocalDate recordedDate=null;WeightSource source=null;
                        if(value.has("bodyWeightSource")||value.has("bodyWeightRecordedDate")) {
                            source=WeightSource.valueOf(string(value,"bodyWeightSource"));
                            recordedDate=LocalDate.parse(string(value,"bodyWeightRecordedDate"));
                            // The server owns the measurement-date cutoff (Asia/Seoul). A device
                            // in another time zone must not reject the server's valid "today".
                            if(source==WeightSource.SAME_DAY&&!recordedDate.equals(date)
                                    ||source==WeightSource.PREVIOUS_RECORD&&!recordedDate.isBefore(date)
                                    ||source==WeightSource.NEXT_RECORD&&!recordedDate.isAfter(date))throw new IllegalArgumentException();
                        }
                        listener.accept(new Snapshot(Status.READY,calories,weight,"추정 소모량",false,false,recordedDate,source));
                    } catch (RuntimeException invalid) { publish(Status.ERROR,"소모 칼로리를 확인하지 못했어요. 활동 시간을 다시 입력해주세요.",false); }
                }
                public void onError(ApiError error) {
                    if (!current(epoch)) return;
                    request=null;listener.accept(new Snapshot(Status.ERROR,null,null,error.message,error.isUnauthorized(),error.isExerciseWeightRequired(),null,null));
                }
            });
            if (epoch==generation) request=launched; else if (launched!=null) launched.cancel();
        },INPUT_DELAY_MS);
    }

    /** Cancel when hidden, saving, switching modes or clearing the ViewModel. Never cancels a save. */
    public void stop() {
        generation++;requestKey=null;
        if (pending!=null) pending.cancel();
        if (request!=null) request.cancel();
        pending=null;request=null;
    }
    private boolean current(long epoch) {
        if (epoch!=generation) return false;
        if (!sessionValid.getAsBoolean()) { stop();publish(Status.ERROR,"로그인이 필요해요. 다시 로그인해 주세요.",true);return false; }
        return true;
    }
    private void publish(Status status,String message,boolean unauthorized) {
        listener.accept(new Snapshot(status,null,null,message,unauthorized));
    }
    private static BigDecimal number(JsonObject value,String key) {
        JsonElement field=value==null?null:value.get(key);
        if (field==null||!field.isJsonPrimitive()||!field.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException();
        return field.getAsBigDecimal();
    }
    private static String string(JsonObject value,String key) {
        JsonElement field=value.get(key);
        if(field==null||!field.isJsonPrimitive()||!field.getAsJsonPrimitive().isString())throw new IllegalArgumentException();
        return field.getAsString();
    }
}
