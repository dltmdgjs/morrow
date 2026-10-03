package com.example.myserver.controller;
import com.example.myserver.dto.exercise.*;
import com.example.myserver.service.ExerciseRecordService;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;
import java.util.List;
@RestController @RequestMapping("/api/members/{memberId}/exercises")
public class ExerciseRecordController {
 private final ExerciseRecordService service;public ExerciseRecordController(ExerciseRecordService s){service=s;}
 @GetMapping public List<ExerciseRecordResponse> get(@PathVariable Long memberId,@RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate date,@RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate startDate,@RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate endDate){if(date!=null){if(startDate!=null||endDate!=null)throw new IllegalArgumentException("date와 기간 조건을 함께 사용할 수 없습니다.");return service.date(memberId,date);}return service.range(memberId,startDate,endDate);}
 @PostMapping public ResponseEntity<ExerciseRecordResponse> create(@PathVariable Long memberId,@Valid @RequestBody ExerciseRecordRequest r){return ResponseEntity.status(HttpStatus.CREATED).body(service.create(memberId,r));}
 @PostMapping("/estimate") public ExerciseEstimateResponse estimate(@PathVariable Long memberId,@Valid @RequestBody ExerciseMasterRecordRequest r){return service.estimate(memberId,r);}
 @PostMapping("/from-master") public ResponseEntity<ExerciseRecordResponse> createFromMaster(@PathVariable Long memberId,@Valid @RequestBody ExerciseMasterRecordRequest r){return ResponseEntity.status(HttpStatus.CREATED).body(service.createFromMaster(memberId,r));}
 @PutMapping("/{id}/from-master") public ExerciseRecordResponse updateFromMaster(@PathVariable Long memberId,@PathVariable Long id,@Valid @RequestBody ExerciseMasterRecordRequest r){return service.updateFromMaster(memberId,id,r);}
 @PutMapping("/{id}") public ExerciseRecordResponse update(@PathVariable Long memberId,@PathVariable Long id,@Valid @RequestBody ExerciseRecordRequest r){return service.update(memberId,id,r);}
 @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void delete(@PathVariable Long memberId,@PathVariable Long id){service.delete(memberId,id);}
}
