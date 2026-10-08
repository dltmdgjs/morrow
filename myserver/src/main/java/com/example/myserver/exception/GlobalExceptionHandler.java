package com.example.myserver.exception;
import com.example.myserver.dto.chat.AiChatErrorResponse;
import org.springframework.http.*;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import java.time.LocalDateTime;
import java.util.*;

@RestControllerAdvice
public class GlobalExceptionHandler {
 @ExceptionHandler(GoogleAuthException.class)
 ResponseEntity<GoogleAuthErrorResponse> googleAuth(GoogleAuthException e){
  return ResponseEntity.status(e.getStatus()).body(new GoogleAuthErrorResponse(
          e.getStatus().value(),e.getMessage(),Map.of(),LocalDateTime.now(),e.code()));
 }
 @ExceptionHandler(AiChatReplyException.class)
 ResponseEntity<AiChatErrorResponse> aiChat(AiChatReplyException e){
  return ResponseEntity.status(e.getStatus()).body(new AiChatErrorResponse(
          e.getStatus().value(),e.getMessage(),e.getUserMessage(),e.isRetryable(),LocalDateTime.now()));
 }
 @ExceptionHandler(ApiException.class) ResponseEntity<ErrorResponse> api(ApiException e){return response(e.getStatus(),e.getMessage(),Map.of());}
 @ExceptionHandler(ExerciseWeightRequiredException.class)
 ResponseEntity<ExerciseWeightRequiredErrorResponse> exerciseWeightRequired(ExerciseWeightRequiredException e){
  return ResponseEntity.status(e.getStatus()).body(new ExerciseWeightRequiredErrorResponse(
          e.getStatus().value(),e.getMessage(),Map.of(),LocalDateTime.now(),ExerciseWeightRequiredException.CODE));
 }
 @ExceptionHandler(MethodArgumentNotValidException.class) ResponseEntity<ErrorResponse> validation(MethodArgumentNotValidException e){
  Map<String,String> errors=new LinkedHashMap<>(); for(FieldError f:e.getBindingResult().getFieldErrors()) errors.putIfAbsent(f.getField(),f.getDefaultMessage());
  return response(HttpStatus.BAD_REQUEST,"요청 값이 올바르지 않습니다.",errors);
 }
 @ExceptionHandler({MethodArgumentTypeMismatchException.class,IllegalArgumentException.class}) ResponseEntity<ErrorResponse> badRequest(Exception e){return response(HttpStatus.BAD_REQUEST,e.getMessage(),Map.of());}
 @ExceptionHandler(HttpMessageNotReadableException.class) ResponseEntity<ErrorResponse> unreadableRequest(HttpMessageNotReadableException e){return response(HttpStatus.BAD_REQUEST,"요청 형식이 올바르지 않습니다.",Map.of());}
 @ExceptionHandler(DataIntegrityViolationException.class) ResponseEntity<ErrorResponse> conflict(DataIntegrityViolationException e){return response(HttpStatus.CONFLICT,"이미 존재하는 데이터와 충돌합니다.",Map.of());}
 @ExceptionHandler(MaxUploadSizeExceededException.class) ResponseEntity<ErrorResponse> uploadTooLarge(MaxUploadSizeExceededException e){return response(HttpStatus.PAYLOAD_TOO_LARGE,"음식 사진은 10MB 이하여야 합니다.",Map.of());}
 @ExceptionHandler(MissingServletRequestPartException.class) ResponseEntity<ErrorResponse> missingPart(MissingServletRequestPartException e){return response(HttpStatus.BAD_REQUEST,"음식 사진 파일이 필요합니다.",Map.of());}
 private ResponseEntity<ErrorResponse> response(HttpStatus s,String m,Map<String,String> errors){return ResponseEntity.status(s).body(new ErrorResponse(s.value(),m,errors,LocalDateTime.now()));}
}
