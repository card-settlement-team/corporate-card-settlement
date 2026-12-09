package com.cardsettlement.common.error;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import com.cardsettlement.common.external.ExternalCallException;
import com.cardsettlement.common.trace.TraceIdFilter;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String REQUIRED = "필수입니다.";

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ErrorResponse> handleBusiness(BusinessException e) {
        return respond(e.getErrorCode(), e.getDisplayMessage(), e.getFieldErrors());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException e) {
        // field는 요청 JSON 경로 그대로(items[0].purpose). 화면이 입력칸을 바로 찾음
        List<ErrorResponse.FieldError> fieldErrors = e.getBindingResult().getFieldErrors().stream()
                .map(error -> new ErrorResponse.FieldError(error.getField(), error.getDefaultMessage()))
                .toList();
        return respond(ErrorCode.INVALID_REQUEST, fieldErrors);
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ErrorResponse> handleMissingHeader(MissingRequestHeaderException e) {
        return respond(ErrorCode.INVALID_REQUEST, List.of(new ErrorResponse.FieldError(e.getHeaderName(), REQUIRED)));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ErrorResponse> handleMissingParameter(MissingServletRequestParameterException e) {
        return respond(ErrorCode.INVALID_REQUEST, List.of(new ErrorResponse.FieldError(e.getParameterName(), REQUIRED)));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return respond(ErrorCode.INVALID_REQUEST, List.of(new ErrorResponse.FieldError(e.getName(), "형식이 올바르지 않습니다.")));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleNotReadable(HttpMessageNotReadableException e) {
        return respond(ErrorCode.INVALID_REQUEST, List.of());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNoResource(NoResourceFoundException e) {
        return respond(ErrorCode.NOT_FOUND, null);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        // 요청 잘못이 500으로 집계되면 장애 알림과 섞임. 컨트롤러 전에 거절되어 멱등 기록도 남지 않음
        ResponseEntity<ErrorResponse> response = respond(ErrorCode.METHOD_NOT_ALLOWED, null);
        return ResponseEntity.status(response.getStatusCode()).headers(e.getHeaders()).body(response.getBody());
    }

    @ExceptionHandler(ExternalCallException.class)
    public ResponseEntity<ErrorResponse> handleExternalCall(ExternalCallException e) {
        log.warn("외부 기관 호출 실패 target={} status={}", e.getTarget(), e.getHttpStatus(), e);
        return respond(ErrorCode.EXTERNAL_CALL_FAILED, null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception e) {
        log.error("처리하지 못한 오류", e);
        return respond(ErrorCode.INTERNAL_ERROR, null);
    }

    private ResponseEntity<ErrorResponse> respond(ErrorCode errorCode, List<ErrorResponse.FieldError> fieldErrors) {
        return respond(errorCode, errorCode.getMessage(), fieldErrors);
    }

    private ResponseEntity<ErrorResponse> respond(ErrorCode errorCode, String message,
                                                  List<ErrorResponse.FieldError> fieldErrors) {
        // fieldErrors는 400에서만 내려감(API 명세서 공통 규칙)
        List<ErrorResponse.FieldError> body = errorCode == ErrorCode.INVALID_REQUEST
                ? (fieldErrors == null ? List.of() : fieldErrors)
                : null;
        return ResponseEntity.status(errorCode.getStatus())
                .body(ErrorResponse.of(errorCode, message, body, TraceIdFilter.currentTraceId()));
    }
}
