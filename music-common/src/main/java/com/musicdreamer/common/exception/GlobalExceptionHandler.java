package com.musicdreamer.common.exception;
import com.musicdreamer.common.result.R;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.http.converter.HttpMessageNotReadableException;
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(GlobalException.class)
    public ResponseEntity<?> business(GlobalException e) {
        int code = e.getCode();
        int http = code >= 400 && code <= 599 ? code : 400;
        return ResponseEntity.status(http).body(R.fail(code, e.getMessage()));
    }
    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<?> duplicate(DuplicateKeyException e) { return ResponseEntity.status(409).body(R.fail(409,"记录已存在，请勿重复提交")); }
    @ExceptionHandler({ServletRequestBindingException.class, HttpMessageNotReadableException.class, IllegalArgumentException.class, org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class, org.springframework.validation.BindException.class})
    public ResponseEntity<?> invalid(Exception e) { return ResponseEntity.badRequest().body(R.fail(400,"请求参数不合法")); }
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<?> size(Exception e) { return ResponseEntity.status(413).body(R.fail(413,"文件超过大小限制")); }
    @ExceptionHandler(Exception.class)
    public ResponseEntity<?> unknown(Exception e) {
        log.error("请求处理失败",e);
        return ResponseEntity.internalServerError().body(R.fail(500,"服务暂时不可用，请稍后重试"));
    }
}
