package com.zhishiku.kb.app.knowledgegap.web;

import cn.dev33.satoken.exception.SaTokenException;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.zhishiku.kb.app.query.QueryException;
import com.zhishiku.kb.common.api.ApiException;
import com.zhishiku.kb.common.api.R;
import com.zhishiku.kb.common.security.IdentityException;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.ConstraintViolationException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionException;
import org.springframework.validation.BindException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.Set;

/** 主题目录与问题分类接口只返回固定错误类别；不回显名称、请求正文或底层异常。 */
@RestControllerAdvice(assignableTypes = {KnowledgeGapTopicController.class, KnowledgeGapTopicClassificationController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
public class KnowledgeGapTopicAdvice {
    @JsonInclude(JsonInclude.Include.ALWAYS)
    @Schema(description = "固定知识问题主题及分类失败响应")
    public record Failure(
            @Schema(description = "统一失败业务码")
            int code,
            @Schema(description = "固定安全说明")
            String message,
            @Schema(description = "失败时恒为 null", nullable = true)
            Object data,
            @Schema(description = "固定失败类别：INVALID_INPUT、UNAUTHORIZED、FORBIDDEN、NOT_FOUND、METHOD_NOT_ALLOWED、UNSUPPORTED_MEDIA_TYPE、STATE_CONFLICT、PAYLOAD_TOO_LARGE 或 UNAVAILABLE")
            String reasonCode
    ) {
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Failure> failure(Exception error) {
        return project(error);
    }

    public static ResponseEntity<Failure> project(Exception error) {
        int status = status(error);
        if (!Set.of(400, 401, 403, 404, 405, 406, 409, 413, 415, 503).contains(status)) {
            status = 503;
        }
        String reason = switch (status) {
            case 400 -> "INVALID_INPUT";
            case 401 -> "UNAUTHORIZED";
            case 403 -> "FORBIDDEN";
            case 404 -> "NOT_FOUND";
            case 405 -> "METHOD_NOT_ALLOWED";
            case 406, 415 -> "UNSUPPORTED_MEDIA_TYPE";
            case 409 -> "STATE_CONFLICT";
            case 413 -> "PAYLOAD_TOO_LARGE";
            default -> "UNAVAILABLE";
        };
        String message = switch (status) {
            case 400 -> "知识问题主题或分类请求无效";
            case 401 -> "登录状态无效或已过期";
            case 403 -> "当前身份或知识问题主题功能资格不足";
            case 404 -> "问题单或主题目录项不存在或当前不可访问";
            case 405 -> "不支持该知识问题主题相关请求方法";
            case 406, 415 -> "不支持该知识问题主题相关媒体类型";
            case 409 -> "知识问题主题、分类状态或请求标识已变化，请重新核对";
            case 413 -> "知识问题主题或分类请求体过大";
            default -> "知识问题主题或分类服务暂不可用";
        };
        return ResponseEntity.status(status).header("Cache-Control", "no-store")
                .body(new Failure(R.FAILURE, message, null, reason));
    }

    private static int status(Exception error) {
        if (error instanceof IdentityException identity) {
            return identity.httpStatus();
        }
        if (error instanceof ApiException api) {
            return api.httpStatus();
        }
        if (error instanceof QueryException query) {
            return query.status();
        }
        if (error instanceof SaTokenException) {
            return 401;
        }
        if (error instanceof HttpRequestMethodNotSupportedException) {
            return 405;
        }
        if (error instanceof HttpMediaTypeNotSupportedException) {
            return 415;
        }
        if (error instanceof HttpMediaTypeNotAcceptableException) {
            return 406;
        }
        if (error instanceof ServletRequestBindingException || error instanceof HttpMessageNotReadableException
                || error instanceof MethodArgumentTypeMismatchException || error instanceof BindException
                || error instanceof ConstraintViolationException || error instanceof HandlerMethodValidationException) {
            return 400;
        }
        if (error instanceof NoHandlerFoundException || error instanceof NoResourceFoundException) {
            return 404;
        }
        if (error instanceof MaxUploadSizeExceededException) {
            return 413;
        }
        if (error instanceof DataAccessException || error instanceof TransactionException) {
            return 503;
        }
        if (error instanceof ResponseStatusException response) {
            int value = response.getStatusCode().value();
            return Set.of(400, 401, 403, 404, 405, 406, 409, 413, 415, 503).contains(value) ? value : 503;
        }
        return 503;
    }
}
