package com.gameplatform.plugin.fivem.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.fivem.FivemConstants;
import com.gameplatform.plugin.fivem.service.FvConsoleGuard;
import com.gameplatform.plugin.fivem.service.FvLogFilter;
import com.gameplatform.plugin.fivem.service.FvServerConfigService;
import com.gameplatform.plugin.service.InstanceQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 日志接口（对应前端 {@code /logs}）。
 * <p>
 * FXServer 的控制台输出分三处可读：
 * <ul>
 *   <li>容器 stdout/stderr（经 {@code InstanceQueryService.getInstanceLogs}，无需 txAdmin）</li>
 *   <li>txAdmin 日志 {@code txData/<profile>/logs/}（admin / fxserver / server 三类，需 txAdmin）</li>
 *   <li>server.cfg 里 {@code logfile} 指定的 FXServer 自身日志</li>
 * </ul>
 * 一期优先容器日志（docker 部署下必然存在）。输出前统一过 {@link FvLogFilter}：
 * 打码 server.cfg 里的已知敏感值（启动时 convar 常被回显）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(FivemConstants.API_PREFIX + "/instances/{instanceId}/logs")
@RequiredArgsConstructor
public class FvLogsController {

    private final InstanceQueryService instanceQueryService;
    private final FvServerConfigService configService;

    /**
     * 读取实例日志（末尾 N 行，可关键词过滤）。
     */
    @GetMapping
    public Result<Map<String, Object>> logs(@PathVariable long instanceId,
                                            @RequestParam(defaultValue = "200") int lines,
                                            @RequestParam(required = false) String keyword) {
        int tail = Math.min(Math.max(lines, 1), 2000);
        String content;
        String source;
        try {
            content = instanceQueryService.getInstanceLogs(instanceId, tail);
            source = "container-stdout";
        } catch (RuntimeException e) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("lines", 0);
            data.put("content", List.of());
            data.put("source", "unavailable");
            data.put("error", "读取实例日志失败: " + e.getMessage());
            return Result.success(data);
        }
        List<String> rawLines = content == null
                ? new ArrayList<>()
                : new ArrayList<>(List.of(content.split("\\r?\\n", -1)));

        List<String> secrets = new ArrayList<>(configService.collectSecrets(instanceId).values());
        List<String> filtered = FvLogFilter.tail(
                FvLogFilter.filter(rawLines, keyword, secrets), tail);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("lines", filtered.size());
        data.put("content", filtered);
        data.put("source", source);
        data.put("keyword", keyword == null ? "" : keyword);
        data.put("masked", !secrets.isEmpty());
        return Result.success(data);
    }

    /**
     * 日志来源清单（前端下拉展示各来源可用性）。
     */
    @GetMapping("/sources")
    public Result<List<Map<String, Object>>> sources(@PathVariable long instanceId) {
        List<Map<String, Object>> sources = new ArrayList<>();
        sources.add(source("container-stdout", "容器输出（stdout/stderr）", true,
                "经宿主 InstanceQueryService 读取，无需 txAdmin"));
        sources.add(source("txadmin-fxserver", "txAdmin fxserver 日志", false,
                "txData/<profile>/logs/，需要 txAdmin（一期未接入：txAdmin 无稳定 API，日志路径随 profile 变化）"));
        sources.add(source("fxserver-logfile", "FXServer logfile", false,
                "需在 server.cfg 中配置 logfile 指令"));
        return Result.success(sources);
    }

    /**
     * 敏感值扫描概览：告诉用户"日志已打码"，但不回传任何明文。
     */
    @GetMapping("/mask-status")
    public Result<Map<String, Object>> maskStatus(@PathVariable long instanceId) {
        Map<String, String> secrets = configService.collectSecrets(instanceId);
        Map<String, Object> data = new LinkedHashMap<>();
        List<String> names = new ArrayList<>();
        secrets.forEach((name, value) -> {
            if (value != null && !value.isBlank()) {
                names.add(name);
            }
        });
        data.put("maskedVariableCount", names.size());
        data.put("maskedVariables", names);
        data.put("note", "server.cfg 中的敏感项在日志展示前已按值打码（" + FvConsoleGuard.class.getSimpleName()
                + " 同源规则）");
        return Result.success(data);
    }

    private static Map<String, Object> source(String id, String label, boolean available, String note) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", id);
        map.put("label", label);
        map.put("available", available);
        map.put("note", note);
        return map;
    }
}
