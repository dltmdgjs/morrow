package com.example.myserver.controller;
import com.example.myserver.dto.record.CalendarSummaryResponse;
import com.example.myserver.dto.record.DailyRecordResponse;
import com.example.myserver.dto.statistics.StatisticsResponse;
import com.example.myserver.service.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;
@RestController @RequestMapping("/api/members/{memberId}")
public class RecordController {
 private final DailyRecordService daily;private final StatisticsService statistics;private final CalendarSummaryService calendar;
 public RecordController(DailyRecordService d,StatisticsService s,CalendarSummaryService c){daily=d;statistics=s;calendar=c;}
 @GetMapping("/daily-records") public DailyRecordResponse daily(@PathVariable Long memberId,@RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate date){return daily.get(memberId,date);}
 @GetMapping("/statistics") public StatisticsResponse statistics(@PathVariable Long memberId,@RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate startDate,@RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate endDate){return statistics.get(memberId,startDate,endDate);}
 @GetMapping("/records/calendar") public CalendarSummaryResponse calendar(@PathVariable Long memberId,@RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate startDate,@RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate endDate){return calendar.get(memberId,startDate,endDate);}
}
