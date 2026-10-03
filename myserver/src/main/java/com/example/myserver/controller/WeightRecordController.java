package com.example.myserver.controller;
import com.example.myserver.dto.weight.*;
import com.example.myserver.exception.RecordNotFoundException;
import com.example.myserver.service.WeightRecordService;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;
import java.util.List;
@RestController @RequestMapping("/api/members/{memberId}/weights")
public class WeightRecordController {
 private final WeightRecordService service;public WeightRecordController(WeightRecordService s){service=s;}
 @GetMapping("/latest") public WeightRecordResponse latest(@PathVariable Long memberId,@RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate beforeDate){return service.getPrevious(memberId,beforeDate);}
 @GetMapping public Object get(@PathVariable Long memberId,@RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate date,@RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate startDate,@RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate endDate){
  if(date!=null){if(startDate!=null||endDate!=null)throw new IllegalArgumentException("date와 기간 조건을 함께 사용할 수 없습니다.");return service.getDate(memberId,date).orElseThrow(()->new RecordNotFoundException("체중"));}
  return service.getRange(memberId,startDate,endDate);
 }
 @PostMapping public ResponseEntity<WeightRecordResponse> save(@PathVariable Long memberId,@Valid @RequestBody WeightRecordRequest r){return ResponseEntity.status(HttpStatus.CREATED).body(service.save(memberId,r));}
 @PutMapping("/{id}") public WeightRecordResponse update(@PathVariable Long memberId,@PathVariable Long id,@Valid @RequestBody WeightRecordRequest r){return service.update(memberId,id,r);}
 @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void delete(@PathVariable Long memberId,@PathVariable Long id){service.delete(memberId,id);}
}
