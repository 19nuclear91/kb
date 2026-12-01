package com.zhishiku.kb.app.controller.conflict;

import cn.dev33.satoken.exception.NotLoginException;
import com.zhishiku.kb.app.domain.vo.conflict.ConflictViews;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.query.QueryException;
import com.zhishiku.kb.app.service.impl.conflict.ConflictAccessFailure;
import com.zhishiku.kb.common.api.ApiException;
import com.zhishiku.kb.common.api.R;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 只返回固定错误原因，不输出请求内容或存储异常。 */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = {ConflictAdmissionController.class, ConflictLifecycleController.class,
        ConflictHistoryController.class, ConflictReviewController.class})
public class ConflictAdmissionAdvice {
    @ExceptionHandler(Exception.class)
    public ResponseEntity<R<ConflictViews.Error>> failure(Exception exception) {
        int status = 503;
        ConflictErrorCode code = ConflictErrorCode.DEPENDENCY_UNAVAILABLE;
        if (exception instanceof ConflictAccessFailure failure) {
            status = failure.httpStatus();
            code = failure.errorCode();
        } else if (exception instanceof QueryException) {
            status = 400;
            code = ConflictErrorCode.VALIDATION_FAILED;
        } else if (exception instanceof NotLoginException) {
            status = 401;
            code = ConflictErrorCode.IDENTITY_INVALID;
        } else if (exception instanceof ApiException api && (api.httpStatus() == 401 || api.httpStatus() == 403)) {
            status = api.httpStatus();
            code = ConflictErrorCode.IDENTITY_INVALID;
        }
        String message = switch (code) {
            case IDENTITY_INVALID -> "当前身份无法执行冲突检查操作";
            case FORBIDDEN_OR_NOT_FOUND, REQUEST_NOT_FOUND -> "记录不存在或当前不可访问";
            case SOURCE_CHANGED, NO_PUBLISHED_VERSION, SOURCE_UNAVAILABLE -> "当前来源不可用，请重新核对";
            case DEPENDENCY_UNAVAILABLE, FEATURE_DISABLED -> "冲突检查暂不可用";
            default -> "冲突检查请求无法完成";
        };
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .body(new R<>(R.FAILURE, message, new ConflictViews.Error(code)));
    }
}
