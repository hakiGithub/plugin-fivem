package com.gameplatform.plugin.fivem.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.fivem.FivemConstants;
import com.gameplatform.plugin.fivem.service.FvCapability;
import com.gameplatform.plugin.fivem.service.FvInstanceContext;
import com.gameplatform.plugin.fivem.service.FvPlayerService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 能力矩阵与 GPM Bridge 状态接口。
 * <p>
 * 前端首屏必调 {@code /capabilities}，据 {@code available} 决定按钮禁用与否 ——
 * 这是"降级语义显式化"的服务端事实源：能力不可用时前端不是靠猜，而是拿到原因文案。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(FivemConstants.API_PREFIX)
@RequiredArgsConstructor
public class FvCapabilityController {

    private final FvPlayerService playerService;
    private final FvInstanceContext instanceContext;

    /**
     * 实例能力矩阵。
     *
     * @param instanceId 实例 ID
     * @return 能力名 → {available, reason, detail}
     */
    @GetMapping("/instances/{instanceId}/capabilities")
    public Result<Map<String, Map<String, Object>>> capabilities(@PathVariable long instanceId) {
        return Result.success(playerService.capabilities(instanceId));
    }

    /**
     * bridge 通道状态（密钥不回传）。
     */
    @GetMapping("/instances/{instanceId}/bridge/status")
    public Result<FvPlayerService.BridgeStatus> bridgeStatus(@PathVariable long instanceId) {
        return Result.success(playerService.bridgeStatus(instanceId));
    }

    /**
     * 保存 bridge 共享密钥（二期能力预留；一期只保存不启用）。
     */
    @PostMapping("/instances/{instanceId}/bridge/config")
    public Result<FvPlayerService.BridgeStatus> saveBridgeConfig(@PathVariable long instanceId,
                                                                 @RequestBody BridgeConfigRequest request) {
        return Result.success(playerService.saveBridgeConfig(instanceId,
                request.getSharedSecret(), request.getBaseUrl(), request.getConvarName()));
    }

    /**
     * bridge 命令通道占位（契约 §3 示例路径 {@code /api/plugin/fivem/bridge/exec}）。
     * <p>
     * 二期契约：{@code POST} {@code {bridge}/gpm_bridge/exec} {@code {cmd}}，
     * 头部 {@code X-GPM-Token}。一期直接返回 50101 降级响应，绝不假装执行。
     */
    @PostMapping("/instances/{instanceId}/bridge/exec")
    public Result<Void> bridgeExec(@PathVariable long instanceId, @RequestBody BridgeExecRequest request) {
        if (request.getCommand() == null || request.getCommand().isBlank()) {
            throw new IllegalArgumentException("command 不能为空");
        }
        // 一期：能力未就绪，走统一降级响应
        playerService.fetchBridgePlayers(instanceId);
        return Result.fail(FvPlayerService.CapabilityUnavailableException.CODE,
                FvCapability.REASON_NEED_BRIDGE);
    }

    /**
     * 实例基础上下文（实例页脚展示：主机、容器、游戏端口、数据目录）。
     */
    @GetMapping("/instances/{instanceId}/context")
    public Result<Map<String, Object>> context(@PathVariable long instanceId) {
        FvInstanceContext.Context ctx = instanceContext.resolve(instanceId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("instanceId", ctx.instanceId());
        data.put("instanceName", ctx.instanceName());
        data.put("hostId", ctx.hostId());
        data.put("hostIp", ctx.hostIp());
        data.put("containerId", ctx.containerId());
        data.put("workDir", ctx.workDir());
        data.put("gamePort", ctx.gamePort());
        data.put("deployType", ctx.deployType());
        data.put("runStatus", ctx.runStatus());
        data.put("gameHttpBaseUrl", ctx.gameHttpBaseUrl());
        data.put("docker", ctx.isDocker());
        return Result.success(data);
    }

    /** bridge 配置请求体 */
    @Data
    public static class BridgeConfigRequest {
        private String sharedSecret;
        private String baseUrl;
        private String convarName;
    }

    /** bridge 命令请求体 */
    @Data
    public static class BridgeExecRequest {
        private String command;
    }
}
