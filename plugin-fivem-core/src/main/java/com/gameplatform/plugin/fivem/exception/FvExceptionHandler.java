package com.gameplatform.plugin.fivem.exception;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.extension.exception.DuplicateExtensionException;
import com.gameplatform.plugin.extension.exception.ExtensionNotFoundException;
import com.gameplatform.plugin.extension.exception.OptimisticLockException;
import com.gameplatform.plugin.fivem.service.FvPlayerService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * FiveM 插件统一异常处理：兜底转 Result 信封。
 * <p>
 * 关键点：{@link FvPlayerService.CapabilityUnavailableException} 返回 <b>HTTP 200 + code=50101</b>，
 * 而不是 5xx —— 它不是故障，是"该能力在本模式下不可用"的确定性业务语义，
 * 前端据 code 禁用按钮并展示原因（若用 5xx，前端会当成偶发错误反复重试）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@RestControllerAdvice
public class FvExceptionHandler {

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<Void> handleBadRequest(IllegalArgumentException e) {
        return Result.fail(e.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Result<Void> handleIllegalState(IllegalStateException e) {
        return Result.fail(e.getMessage());
    }

    /**
     * 能力未就绪（降级）：HTTP 200 + 业务码 50101。
     */
    @ExceptionHandler(FvPlayerService.CapabilityUnavailableException.class)
    public Result<Void> handleCapabilityUnavailable(FvPlayerService.CapabilityUnavailableException e) {
        return Result.fail(FvPlayerService.CapabilityUnavailableException.CODE, e.getMessage());
    }

    @ExceptionHandler(ExtensionNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Result<Void> handleNotFound(ExtensionNotFoundException e) {
        return Result.fail("资源不存在: " + e.getMessage());
    }

    @ExceptionHandler(DuplicateExtensionException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Result<Void> handleDuplicate(DuplicateExtensionException e) {
        return Result.fail("资源已存在: " + e.getMessage());
    }

    @ExceptionHandler(OptimisticLockException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Result<Void> handleOptimisticLock(OptimisticLockException e) {
        return Result.fail("数据已被他人修改，请刷新后重试");
    }

    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public Result<Void> handleUnexpected(Exception e) {
        log.error("FiveM 插件接口异常", e);
        return Result.fail("插件内部错误: " + e.getMessage());
    }
}
