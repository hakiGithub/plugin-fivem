package com.gameplatform.plugin.fivem.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.fivem.FivemConstants;
import com.gameplatform.plugin.fivem.service.FvServerCfg;
import com.gameplatform.plugin.fivem.service.FvServerConfigService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 服务器配置接口（对应前端 {@code /settings}）：server.cfg 结构化编辑。
 * <p>
 * 契约要求的敏感项处理在这里落地：{@code sv_licenseKey} / {@code rcon_password} /
 * {@code sv_tebexSecret} 回传时<b>只显示前后各 6 字符</b>（{@link FvServerCfg#mask(String)}），
 * 写回时若用了 {@code setr} 直接拒绝（会把凭据复制到所有客户端）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(FivemConstants.API_PREFIX + "/instances/{instanceId}/settings")
@RequiredArgsConstructor
public class FvSettingsController {

    private final FvServerConfigService configService;

    /** 结构化读取 server.cfg */
    @GetMapping
    public Result<FvServerConfigService.SettingsView> load(@PathVariable long instanceId) {
        return Result.success(configService.load(instanceId));
    }

    /** 读取原文（专家模式；同样做敏感项打码，避免从 JSON 直接捞凭据） */
    @GetMapping("/raw")
    public Result<Map<String, Object>> raw(@PathVariable long instanceId) {
        String raw = configService.readRaw(instanceId);
        Map<String, Object> data = new LinkedHashMap<>();
        if (raw == null) {
            data.put("exists", false);
            data.put("content", "");
            data.put("message", "server.cfg 不存在或不可读（预期路径 " + FivemConstants.SERVER_CFG_PATH + "）");
            return Result.success(data);
        }
        data.put("exists", true);
        data.put("content", maskRaw(raw));
        data.put("message", "敏感项（sv_licenseKey / rcon_password / sv_tebexSecret 等）已打码显示；"
                + "专家模式保存请使用 POST /raw");
        return Result.success(data);
    }

    /** 修改单个 convar */
    @PutMapping
    public Result<Map<String, Object>> update(@PathVariable long instanceId,
                                              @RequestBody UpdateRequest request) {
        String message = configService.update(instanceId, request.getName(), request.getValue(),
                request.getPrefix());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("name", request.getName());
        data.put("prefix", request.getPrefix());
        data.put("sensitive", FvServerCfg.isSensitiveName(request.getName()));
        data.put("restartRequired", FvServerConfigService.isRestartRequired(request.getName()));
        data.put("message", message);
        return Result.success(data);
    }

    /** 保存全文（专家模式）：敏感项使用 setr 会被拒绝 */
    @PostMapping("/raw")
    public Result<Void> saveRaw(@PathVariable long instanceId, @RequestBody RawRequest request) {
        configService.saveRaw(instanceId, request.getContent());
        return Result.success();
    }

    /** 安全提示（前端在敏感项输入框旁展示） */
    @GetMapping("/meta")
    public Result<Map<String, Object>> meta(@PathVariable long instanceId) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sensitiveNames", List.copyOf(FvServerCfg.SENSITIVE_NAMES));
        data.put("prefixes", List.of(
                Map.of("value", "set", "label", "服务端专属（敏感项必须用这个）"),
                Map.of("value", "setr", "label", "复制到所有客户端（玩家可按 F8 读到，敏感项禁用）"),
                Map.of("value", "sets", "label", "复制到服务端脚本运行时")));
        data.put("maskNote", "敏感项只显示前后各 6 字符");
        data.put("restartNote", "server.cfg 仅在启动期被 exec，改动需重启实例生效");
        return Result.success(data);
    }

    /** 原文打码：逐行按敏感变量名掩码值 */
    private static String maskRaw(String raw) {
        StringBuilder sb = new StringBuilder();
        String[] lines = raw.split("\\r?\\n", -1);
        for (int i = 0; i < lines.length; i++) {
            FvServerCfg.Line line = FvServerCfg.parseLine(lines[i]);
            if (line.isSensitive()) {
                sb.append(line.prefix()).append(' ').append(line.name())
                        .append(" \"").append(FvServerCfg.mask(line.value())).append('"');
            } else {
                sb.append(lines[i]);
            }
            if (i < lines.length - 1) {
                sb.append('\n');
            }
        }
        return sb.toString();
    }

    /** convar 修改请求体 */
    @Data
    public static class UpdateRequest {
        private String name;
        private String value;
        private String prefix;
    }

    /** 原文保存请求体 */
    @Data
    public static class RawRequest {
        private String content;
    }
}
