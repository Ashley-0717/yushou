package com.yushou.api.config;

import com.yushou.common.api.ApiResponse;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.api.TraceContext;
import com.yushou.common.exception.BizException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 全局异常兜底：把业务异常、参数校验、协议错误统一转换为接口设计文档 2.4 的统一响应体。
 *
 * <p>错误码取自 {@link ErrorCode}；日志统一带当前 traceId，且不打印敏感数据。</p>
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResponse<Void>> handleBiz(BizException e) {
        log.warn("biz exception: traceId={}, code={}, msg={}",
                TraceContext.current(), e.getErrorCode(), e.getMessage());
        return ResponseEntity.status(e.getHttpStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail(e.getErrorCode(), e.getMessage(), e.getUserTip()));
    }

    /** @Valid @RequestBody / 表单绑定校验失败（MethodArgumentNotValidException 是其子类）。 */
    @ExceptionHandler(BindException.class)
    public ResponseEntity<ApiResponse<Void>> handleBind(BindException e) {
        FieldError first = e.getBindingResult().getFieldError();
        ErrorCode errorCode = first != null ? classify(first.getCode()) : ErrorCode.PARAM_INVALID;
        String message = first != null
                ? first.getField() + ": " + first.getDefaultMessage()
                : "request validation failed";
        return fail(errorCode, message);
    }

    /** 方法参数上的约束校验（@Validated + @RequestParam/@PathVariable）。 */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleConstraint(ConstraintViolationException e) {
        ConstraintViolation<?> first = e.getConstraintViolations().stream().findFirst().orElse(null);
        if (first == null) {
            return fail(ErrorCode.PARAM_INVALID, "request validation failed");
        }
        String annotation = first.getConstraintDescriptor().getAnnotation()
                .annotationType().getSimpleName();
        String path = first.getPropertyPath() == null ? "" : first.getPropertyPath().toString();
        return fail(classify(annotation), path + ": " + first.getMessage());
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingParam(MissingServletRequestParameterException e) {
        return fail(ErrorCode.PARAM_MISSING, "missing required parameter: " + e.getParameterName());
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingHeader(MissingRequestHeaderException e) {
        return fail(ErrorCode.PARAM_MISSING, "missing required header: " + e.getHeaderName());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnreadable(HttpMessageNotReadableException e) {
        return fail(ErrorCode.PARAM_INVALID, "request body missing or malformed JSON");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return fail(ErrorCode.PARAM_INVALID, "invalid parameter type: " + e.getName());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail(ErrorCode.PARAM_INVALID, "method not allowed: " + e.getMethod()));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMediaType(HttpMediaTypeNotSupportedException e) {
        return ResponseEntity.status(ErrorCode.UNSUPPORTED_MEDIA.getHttpStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail(ErrorCode.UNSUPPORTED_MEDIA,
                        "unsupported media type: " + e.getContentType()));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<Void>> handleUploadSize(MaxUploadSizeExceededException e) {
        return fail(ErrorCode.PAYLOAD_TOO_LARGE, "upload file exceeds size limit");
    }

    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    public ResponseEntity<ApiResponse<Void>> handleNotFound(Exception e) {
        return fail(ErrorCode.NOT_FOUND, "resource not found: " + e.getMessage());
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiResponse<Void>> handleAccessDenied(AccessDeniedException e) {
        return fail(ErrorCode.FORBIDDEN, "access denied");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> handleIllegal(IllegalArgumentException e) {
        return fail(ErrorCode.PARAM_INVALID, e.getMessage() == null ? "invalid argument" : e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleOther(Exception e) {
        log.error("unhandled exception: traceId={}", TraceContext.current(), e);
        return ResponseEntity.status(ErrorCode.INTERNAL_ERROR.getHttpStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail(ErrorCode.INTERNAL_ERROR, "unexpected server error"));
    }

    private ResponseEntity<ApiResponse<Void>> fail(ErrorCode errorCode, String message) {
        log.warn("request rejected: traceId={}, code={}, msg={}",
                TraceContext.current(), errorCode.getCode(), message);
        return ResponseEntity.status(errorCode.getHttpStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail(errorCode, message));
    }

    /** 把 Jakarta Validation 约束注解映射到接口错误码：必填 A0401 / 范围 A0403 / 其余格式 A0402。 */
    private static ErrorCode classify(String constraintCode) {
        if (constraintCode == null) {
            return ErrorCode.PARAM_INVALID;
        }
        if (constraintCode.endsWith("NotBlank") || constraintCode.endsWith("NotNull")
                || constraintCode.endsWith("NotEmpty")) {
            return ErrorCode.PARAM_MISSING;
        }
        if (constraintCode.startsWith("Size") || constraintCode.startsWith("Min")
                || constraintCode.startsWith("Max") || constraintCode.startsWith("DecimalMin")
                || constraintCode.startsWith("DecimalMax") || constraintCode.startsWith("Range")
                || constraintCode.startsWith("Positive") || constraintCode.startsWith("Negative")) {
            return ErrorCode.PARAM_OUT_OF_RANGE;
        }
        return ErrorCode.PARAM_INVALID;
    }
}
