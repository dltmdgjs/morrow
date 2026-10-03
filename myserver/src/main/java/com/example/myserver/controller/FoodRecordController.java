package com.example.myserver.controller;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.dto.food.*;
import com.example.myserver.service.FoodRecordService;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;
import java.util.List;
@RestController @RequestMapping("/api/members/{memberId}/foods")
public class FoodRecordController {
 private final FoodRecordService service;public FoodRecordController(FoodRecordService s){service=s;}
 @GetMapping public List<FoodRecordResponse> get(@PathVariable Long memberId,@RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate date,@RequestParam(required=false) MealType mealType,@RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate startDate,@RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate endDate){
  if(date!=null){if(startDate!=null||endDate!=null)throw new IllegalArgumentException("date와 기간 조건을 함께 사용할 수 없습니다.");return service.date(memberId,date,mealType);}if(mealType!=null)throw new IllegalArgumentException("mealType은 date와 함께 사용해야 합니다.");return service.range(memberId,startDate,endDate);
 }
 @PostMapping public ResponseEntity<FoodRecordResponse> create(@PathVariable Long memberId,@Valid @RequestBody FoodRecordRequest r){return ResponseEntity.status(HttpStatus.CREATED).body(service.create(memberId,r));}
 @PostMapping("/from-master") public ResponseEntity<FoodRecordResponse> createFromMaster(@PathVariable Long memberId,@Valid @RequestBody FoodMasterRecordRequest r){return ResponseEntity.status(HttpStatus.CREATED).body(service.createFromMaster(memberId,r));}
 @PostMapping("/from-master/batch") public ResponseEntity<List<FoodRecordResponse>> createBatchFromMaster(@PathVariable Long memberId,@Valid @RequestBody FoodMasterBatchRecordRequest r){return ResponseEntity.status(HttpStatus.CREATED).body(service.createBatchFromMaster(memberId,r));}
 @PutMapping("/{id}/from-master") public FoodRecordResponse updateFromMaster(@PathVariable Long memberId,@PathVariable Long id,@Valid @RequestBody FoodMasterRecordRequest r){return service.updateFromMaster(memberId,id,r);}
 @PutMapping("/{id}") public FoodRecordResponse update(@PathVariable Long memberId,@PathVariable Long id,@Valid @RequestBody FoodRecordRequest r){return service.update(memberId,id,r);}
 @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void delete(@PathVariable Long memberId,@PathVariable Long id){service.delete(memberId,id);}
}
