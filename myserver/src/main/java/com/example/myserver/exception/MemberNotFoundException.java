package com.example.myserver.exception;
import org.springframework.http.HttpStatus;
public class MemberNotFoundException extends ApiException { public MemberNotFoundException(){super(HttpStatus.NOT_FOUND,"회원이 존재하지 않습니다.");} }
