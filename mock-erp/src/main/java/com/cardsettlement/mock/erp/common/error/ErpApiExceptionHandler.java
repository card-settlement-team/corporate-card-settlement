package com.cardsettlement.mock.erp.common.error;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
public class ErpApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ErpApiExceptionHandler.class);

    @ExceptionHandler(ErpApiException.class)
    public ResponseEntity<ErpErrorResponse> handleApiException(ErpApiException ex) {
        return ResponseEntity.status(ex.getStatus())
                .body(new ErpErrorResponse(ex.getCode(), ex.getMessage()));
    }

    @ExceptionHandler({
            MethodArgumentNotValidException.class,
            MissingRequestHeaderException.class,
            MissingServletRequestParameterException.class,
            MethodArgumentTypeMismatchException.class,
            HttpMessageNotReadableException.class
    })
    public ResponseEntity<ErpErrorResponse> handleBadRequest(Exception ex) {
        String message = "요청 파라미터 또는 본문이 올바르지 않습니다.";
        if (ex instanceof MethodArgumentNotValidException validEx && validEx.getBindingResult().hasFieldErrors()) {
            var fieldError = validEx.getBindingResult().getFieldErrors().get(0);
            message = fieldError.getField() + ": " + fieldError.getDefaultMessage();
        } else if (ex instanceof MissingRequestHeaderException headerEx) {
            message = "필수 헤더가 누락되었습니다: " + headerEx.getHeaderName();
        }
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ErpErrorResponse("INVALID_REQUEST", message));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErpErrorResponse> handleUnexpected(Exception ex) {
        log.error("Unhandled exception in mock-erp", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new ErpErrorResponse("INTERNAL_ERROR", "모의 ERP 처리 중 내부 오류가 발생했습니다."));
    }
}
