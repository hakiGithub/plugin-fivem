package com.gameplatform.plugin.fivem.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.fivem.FivemConstants;
import com.gameplatform.plugin.fivem.service.FvCapability;
import com.gameplatform.plugin.fivem.service.FvInfoClient;
import com.gameplatform.plugin.fivem.service.FvInfoParser;
import com.gameplatform.plugin.fivem.service.FvInstanceContext;
import com.gameplatform.plugin.fivem.service.FvServerCfg;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 概览（仪表盘）接口：对应前端 {@code /dashboard}。
 * <p>
 * 数据面遵循分层策略（调研 01-fivem §2.6）：
 * <ul>
 *   <li><b>L0 只读</b>：{@code /dynamic.json}（人数/服务器名/地图，免鉴权无限流）与
 *       {@code /info.json}（版本/已启动资源，有限流 → 5s 缓存）</li>
 *   <li><b>宿主数据面</b>：运行状态来自实例查询</li>
 *   <li>每项独立容错：单项失败不影响整卡，失败项给出明确错误文案</li>
 * </ul>
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(FivemConstants.API_PREFIX + "/instances/{instanceId}")
@RequiredArgsConstructor
public class FvDashboardController {

    private final FvInfoClient infoClient;
    private final FvInstanceContext instanceContext;

    @GetMapping("/dashboard")
    public Result<Map<String, Object>> dashboard(@PathVariable long instanceId) {
        Map<String, Object> data = new LinkedHashMap<>();

        // 实例上下文（宿主数据面）
        try {
            FvInstanceContext.Context ctx = instanceContext.resolve(instanceId);
            data.put("instanceName", ctx.instanceName());
            data.put("runStatus", ctx.runStatus());
            data.put("gamePort", ctx.gamePort());
            data.put("deployType", ctx.deployType());
            data.put("containerId", ctx.containerId());
            data.put("gameHttpBaseUrl", ctx.gameHttpBaseUrl());
            data.put("docker", ctx.isDocker());
        } catch (RuntimeException e) {
            data.put("contextError", e.getMessage());
        }

        // /dynamic.json —— 在线人数与服务器基础信息
        try {
            FvInfoParser.DynamicInfo dynamic = infoClient.fetchDynamic(instanceId);
            if (dynamic == null) {
                data.put("dynamicError", FvCapability.REASON_SERVER_DOWN);
                data.put("serverOnline", false);
            } else {
                data.put("serverOnline", true);
                data.put("hostname", dynamic.hostname());
                data.put("gametype", dynamic.gametype());
                data.put("mapname", dynamic.mapname());
                data.put("onlinePlayers", dynamic.clients());
                data.put("maxPlayers", dynamic.maxClients());
            }
        } catch (RuntimeException e) {
            data.put("dynamicError", e.getMessage());
            data.put("serverOnline", false);
        }

        // /info.json —— 版本与已启动资源
        try {
            FvInfoParser.InfoJson info = infoClient.fetchInfo(instanceId);
            if (info == null) {
                data.put("infoError", FvCapability.REASON_INFO_UNREACHABLE);
            } else {
                data.put("server", info.server());
                data.put("version", info.version());
                data.put("enhancedHostSupport", info.enhancedHostSupport());
                data.put("resourceCount", info.resources().size());
                data.put("resources", info.resources());
                // vars 里可能含 sv_licenseKey 等敏感项 —— 只回传白名单字段
                data.put("vars", safeVars(info.vars()));
            }
        } catch (RuntimeException e) {
            data.put("infoError", e.getMessage());
        }

        // 降级说明（前端横幅），一期玩家明细/踢人/封禁恒不可用
        Map<String, Object> degraded = new LinkedHashMap<>();
        degraded.put("playerList", FvCapability.REASON_NEED_BRIDGE);
        degraded.put("kick", FvCapability.REASON_NEED_BRIDGE);
        degraded.put("ban", FvCapability.REASON_NEED_BRIDGE);
        data.put("degraded", degraded);
        return Result.success(data);
    }

    /** 从 info.json 的 vars 中只挑非敏感字段，杜绝凭据经仪表盘外泄 */
    private static Map<String, Object> safeVars(Map<String, String> vars) {
        Map<String, Object> safe = new LinkedHashMap<>();
        if (vars == null) {
            return safe;
        }
        vars.forEach((key, value) -> {
            if (!FvServerCfg.isSensitiveName(key)) {
                safe.put(key, value);
            }
        });
        return safe;
    }
}
