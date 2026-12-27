package com.gameplatform.plugin.fivem.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.fivem.FivemConstants;
import com.gameplatform.plugin.fivem.service.FvCapability;
import com.gameplatform.plugin.fivem.service.FvResourceService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 资源管理接口（对应前端 {@code /resources}）。
 * <p>
 * 列表 = {@code /info.json} 已启动资源 ∪ 磁盘 {@code resources/*}{@code /fxmanifest.lua}；
 * 启停 = 控制台命令 {@code start/stop/restart/ensure <name>} + {@code refresh}。
 * <p>
 * 降级语义：控制台通道不可用（非 docker 部署）时，响应里 {@code consoleAvailable=false}，
 * 前端把启停按钮禁用并提示原因，而不是点了报错。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(FivemConstants.API_PREFIX + "/instances/{instanceId}/resources")
@RequiredArgsConstructor
public class FvResourceController {

    private final FvResourceService resourceService;

    /** 资源总览 */
    @GetMapping
    public Result<FvResourceService.ResourceOverview> list(@PathVariable long instanceId) {
        return Result.success(resourceService.list(instanceId));
    }

    /** 启动 / 停止 / 重启 / 确保资源 */
    @PostMapping("/toggle")
    public Result<Map<String, Object>> toggle(@PathVariable long instanceId,
                                              @RequestBody ToggleRequest request) {
        String message = resourceService.toggle(instanceId, request.getAction(), request.getName());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("action", request.getAction());
        data.put("name", request.getName());
        data.put("protectedResource", FvResourceService.isProtected(request.getName()));
        data.put("message", message);
        data.put("note", "命令已下发；状态变化请刷新列表（/info.json 有 5s 缓存）");
        return Result.success(data);
    }

    /** 重扫 resources 目录 */
    @PostMapping("/refresh")
    public Result<Map<String, Object>> refresh(@PathVariable long instanceId) {
        String message = resourceService.refresh(instanceId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", message);
        data.put("note", "已下发 refresh；新资源将在数秒后出现在列表中");
        return Result.success(data);
    }

    /** 受保护资源清单与支持的操作（前端渲染二次确认用） */
    @GetMapping("/meta")
    public Result<Map<String, Object>> meta(@PathVariable long instanceId) {
        Map<String, Object> data = new LinkedHashMap<>();
        List<String> actions = new ArrayList<>(List.of("start", "stop", "restart", "ensure"));
        actions.sort(String::compareTo);
        data.put("actions", actions);
        data.put("protectedHint", "txadmin / runcode / monitor 等受保护资源启停可能导致服务器不可管理，需二次确认");
        data.put("consoleChannel", "docker-stdin");
        data.put("degradedReason", FvCapability.REASON_NO_CONSOLE);
        return Result.success(data);
    }

    /** 启停请求体 */
    @Data
    public static class ToggleRequest {
        private String action;
        private String name;
    }
}
