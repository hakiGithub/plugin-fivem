package com.gameplatform.plugin.fivem.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.fivem.FivemConstants;
import com.gameplatform.plugin.fivem.service.FvConsoleGuard;
import com.gameplatform.plugin.fivem.service.FvConsoleService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Web 控制台接口（对应前端 {@code /console}）：命令下发 + 历史查询。
 * <p>
 * 通道：docker 主进程 stdin（见 {@link FvConsoleService} 注释）。
 * <b>重要语义</b>：FXServer 控制台不回写命令输出，本接口只确认"命令已写入服务器 stdin"，
 * 执行结果需到日志页查看 —— 前端不得展示伪造的输出。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(FivemConstants.API_PREFIX + "/instances/{instanceId}/console")
@RequiredArgsConstructor
public class FvConsoleController {

    private final FvConsoleService consoleService;

    /**
     * 下发控制台命令。
     */
    @PostMapping
    public Result<FvConsoleService.ConsoleEntry> execute(@PathVariable long instanceId,
                                                         @RequestBody ExecuteRequest request) {
        if (request.getCommand() == null || request.getCommand().isBlank()) {
            throw new IllegalArgumentException("command 不能为空");
        }
        return Result.success(consoleService.execute(instanceId, request.getCommand()));
    }

    /**
     * 命令历史（最新在前）。
     */
    @GetMapping("/history")
    public Result<List<FvConsoleService.ConsoleEntry>> history(@PathVariable long instanceId,
                                                               @RequestParam(defaultValue = "50") int limit) {
        return Result.success(consoleService.history(instanceId, Math.min(Math.max(limit, 1), 200)));
    }

    /**
     * 控制台通道状态与快捷命令清单（前端渲染按钮与禁用态用）。
     */
    @GetMapping("/meta")
    public Result<Map<String, Object>> meta(@PathVariable long instanceId) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("available", consoleService.isAvailable(instanceId));
        data.put("channel", "docker-stdin");
        data.put("note", "命令写入服务器进程 stdin；FXServer 不回写命令输出，结果请看日志页");
        data.put("quickCommands", List.of("refresh", "status", "version", "endpoints", "quit"));
        data.put("dangerousCommands", List.of("quit", "add_principal", "rcon_password"));
        return Result.success(data);
    }

    /**
     * 命令预检：前端在真正下发前用它判断是否需要二次确认（危险命令）。
     */
    @GetMapping("/precheck")
    public Result<Map<String, Object>> precheck(@PathVariable long instanceId,
                                                @RequestParam String command) {
        String normalized = FvConsoleGuard.validate(command);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("command", normalized);
        data.put("auditCommand", FvConsoleGuard.maskForAudit(normalized));
        data.put("dangerous", FvConsoleGuard.isDangerous(normalized));
        data.put("available", consoleService.isAvailable(instanceId));
        return Result.success(data);
    }

    /** 命令执行请求体 */
    @Data
    public static class ExecuteRequest {
        private String command;
    }
}
