package com.example.myserver.exception;
import org.springframework.http.HttpStatus;
public class RecordNotFoundException extends ApiException { public RecordNotFoundException(String type){super(HttpStatus.NOT_FOUND,type+" 기록이 존재하지 않습니다.");} }
