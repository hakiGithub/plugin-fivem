package com.gameplatform.plugin.fivem.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.fivem.FivemConstants;
import com.gameplatform.plugin.fivem.service.FvPlayerService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 插件信息接口
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(FivemConstants.API_PREFIX)
@RequiredArgsConstructor
public class FvInfoController {

    private final FvPlayerService playerService;

    @GetMapping("/info")
    public Result<Map<String, Object>> info() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("gameCode", FivemConstants.GAME_CODE);
        data.put("gameName", FivemConstants.GAME_NAME);
        data.put("version", FivemConstants.VERSION);
        data.put("pluginId", FivemConstants.PLUGIN_ID);
        data.put("defaultGamePort", FivemConstants.DEFAULT_GAME_PORT);
        data.put("defaultTxAdminPort", FivemConstants.DEFAULT_TXADMIN_PORT);
        data.put("bridgeResource", FivemConstants.BRIDGE_RESOURCE_NAME);
        // 通信路线自述（README 与运维排障共用）
        Map<String, String> channels = new LinkedHashMap<>();
        channels.put("readOnly", "/dynamic.json + /info.json（免鉴权，经 SSH 隧道，后端代理）");
        channels.put("console", "docker exec -i <container> → 主进程 stdin（txAdmin 同款通道）");
        channels.put("files", "宿主 InstanceFileService（server.cfg / resources/ / logs）");
        channels.put("rcon", "不使用：FXServer RCON 是 UDP Quake3 风格，与宿主 Source RCON 不兼容且无审计");
        channels.put("txadminApi", "不使用：无稳定 REST API（session cookie + CSRF），/host/status 只读");
        channels.put("bridge", "二期：自建 SetHttpHandler REST（踢人/封禁/identifiers）");
        data.put("channels", channels);
        return Result.success(data);
    }

    @GetMapping("/features")
    public Result<Map<String, Boolean>> features() {
        Map<String, Boolean> features = new LinkedHashMap<>();
        features.put("dashboard", true);
        features.put("console", true);
        features.put("players", true);
        features.put("resources", true);
        features.put("settings", true);
        features.put("logs", true);
        return Result.success(features);
    }
}
