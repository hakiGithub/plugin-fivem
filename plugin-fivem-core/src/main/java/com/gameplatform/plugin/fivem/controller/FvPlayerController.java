package com.gameplatform.plugin.fivem.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.fivem.FivemConstants;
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
 * 玩家管理接口（对应前端 {@code /players}）。
 * <p>
 * <b>降级语义（本控制器的核心设计）</b>：
 * <ul>
 *   <li>{@code GET /players} 恒返回 200，但响应里带 {@code degraded=true} 与原因文案，
 *       {@code players} 恒为空数组 —— 绝不把 {@code /players.json} 的脱敏假数据当名单</li>
 *   <li>{@code POST /players/kick}、{@code POST /players/ban} 在 bridge 未就绪时
 *       返回 {@code code=50101} + "需安装 GPM Bridge 资源（二期能力）"，
 *       前端据此把这些按钮渲染为 disabled 并挂 tooltip</li>
 * </ul>
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(FivemConstants.API_PREFIX + "/instances/{instanceId}")
@RequiredArgsConstructor
public class FvPlayerController {

    private final FvPlayerService playerService;

    /**
     * 在线玩家视图（一期：只有可信人数 + 显式降级说明）。
     */
    @GetMapping("/players")
    public Result<FvPlayerService.PlayerListView> players(@PathVariable long instanceId) {
        return Result.success(playerService.listPlayers(instanceId));
    }

    /**
     * 玩家标识符说明（前端"为什么要装 bridge"提示的数据源）。
     */
    @GetMapping("/players/hint")
    public Result<Map<String, Object>> hint(@PathVariable long instanceId) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("bridgeReady", playerService.isBridgeConfigured(instanceId));
        data.put("reason", com.gameplatform.plugin.fivem.service.FvCapability.REASON_NEED_BRIDGE);
        data.put("detail", com.gameplatform.plugin.fivem.service.FvCapability.REASON_NEED_BRIDGE_DETAIL);
        data.put("identifierTypes", java.util.List.of(
                "license:", "steam:", "discord:", "fivem:", "xbl:", "live:", "ip:"));
        data.put("playersJsonNote",
                "/players.json 在 sv_playersToken 引入后对未鉴权请求返回脱敏假数据"
                        + "（name=\"Player\"、identifiers=[]），不可作为数据源");
        return Result.success(data);
    }

    /**
     * 踢人（一期一律降级：code=50101）。
     */
    @PostMapping("/players/kick")
    public Result<Void> kick(@PathVariable long instanceId, @RequestBody KickRequest request) {
        requireText(request.getPlayer(), "player");
        try {
            playerService.kick(instanceId, request.getPlayer(), request.getReason());
            return Result.success();
        } catch (FvPlayerService.CapabilityUnavailableException e) {
            return Result.fail(FvPlayerService.CapabilityUnavailableException.CODE, e.getMessage());
        }
    }

    /**
     * 封禁（一期一律降级：code=50101）。
     * <p>
     * FXServer 原生没有 ban 命令；封禁只存在于 txAdmin 的 playersDB.json 或游戏框架，
     * 因此必须等 bridge 资源提供结构化接口。
     */
    @PostMapping("/players/ban")
    public Result<Void> ban(@PathVariable long instanceId, @RequestBody BanRequest request) {
        requireText(request.getIdentifier(), "identifier");
        try {
            playerService.ban(instanceId, request.getIdentifier(),
                    request.getMinutes() == null ? 0L : request.getMinutes(),
                    request.getReason());
            return Result.success();
        } catch (FvPlayerService.CapabilityUnavailableException e) {
            return Result.fail(FvPlayerService.CapabilityUnavailableException.CODE, e.getMessage());
        }
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空");
        }
    }

    /** 踢人请求体 */
    @Data
    public static class KickRequest {
        private String player;
        private String reason;
    }

    /** 封禁请求体 */
    @Data
    public static class BanRequest {
        private String identifier;
        private Long minutes;
        private String reason;
    }
}
