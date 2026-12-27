package com.gameplatform.plugin.fivem.service;

import com.gameplatform.plugin.fivem.FivemConstants;
import com.gameplatform.plugin.service.InstanceFileService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * FXServer 资源（resource）管理服务。
 * <p>
 * 事实依据（调研 01-fivem §3「资源列表 / 启停」）：
 * <ul>
 *   <li>运行时已启动资源列表只能从 {@code /info.json} 的 {@code resources[]} 拿（<b>仅含已启动</b>），
 *       且该端点有限流 —— 由 {@link FvInfoClient} 做 5s 缓存</li>
 *   <li>磁盘全量资源清单要扫 {@code resources/<name>/fxmanifest.lua}（经宿主 {@link InstanceFileService}）</li>
 *   <li>启停靠控制台命令 {@code start} / {@code stop} / {@code restart} / {@code ensure} / {@code refresh}，
 *       均支持分类名（如 {@code start [cars]}）</li>
 * </ul>
 * 一期语义：命令<b>下发即返回</b>（FXServer 控制台不回写命令输出），随后前端轮询 {@code /info.json}
 * 看到状态变化；不会假装拿到同步结果。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FvResourceService {

    /** 资源目录（相对游戏数据根目录） */
    public static final String RESOURCES_DIR = "resources";

    /** fxmanifest.lua 的相对文件名 */
    private static final String FXMANIFEST = "fxmanifest.lua";

    /** 分类目录（FXServer 对 [] 目录只做命名约定，不改变加载语义） */
    private static final String CATEGORY_PREFIX = "[";

    /**
     * 危险资源：txAdmin 与官方都对它们做了显式保护（调研 §5「危险资源保护」），
     * 停用/重启会导致服务器不可管理或玩家掉线，需前端二次确认。
     */
    private static final Set<String> PROTECTED = Set.of(
            "txadmin", "runcode", "monitor", "sessionmanager", "mapmanager", "spawnmanager",
            "chat", "baseevents", "hardcap", "webadmin", "rconlog", "yarn", "loadscreen");

    /** 支持的操作 */
    public static final Set<String> ACTIONS = Set.of("start", "stop", "restart", "ensure");

    private final FvInfoClient infoClient;
    private final FvConsoleService consoleService;
    private final FivemResourceScanner scanner;
    private final InstanceFileService instanceFileService;
    private final FvInstanceContext instanceContext;

    /**
     * 资源总览：把"磁盘上的全量清单"与"/info.json 的已启动清单"合并。
     *
     * @param instanceId 实例 ID
     * @return 总览（含数据来源与不可用原因）
     */
    public ResourceOverview list(long instanceId) {
        List<ResourceItem> items = new ArrayList<>();
        String source;
        List<String> warnings = new ArrayList<>();

        FvInfoParser.InfoJson info = null;
        try {
            info = infoClient.fetchInfo(instanceId);
        } catch (RuntimeException e) {
            warnings.add("读取 /info.json 失败: " + e.getMessage());
        }

        List<String> running = info == null ? List.of() : info.resources();
        if (info == null) {
            source = "degraded";
            warnings.add("/info.json 不可达：无法确认已启动资源（服务器未运行或 game 端口不通）");
        } else {
            source = "info.json+manifest";
        }

        // 磁盘清单（尽力而为，失败不影响已启动列表展示）
        Map<String, String> diskDescriptions = new LinkedHashMap<>();
        try {
            FivemResourceScanner.ScanResult scan = scanner.scan(instanceId);
            diskDescriptions.putAll(scan.resources());
            if (scan.truncated()) {
                warnings.add("资源目录数量超过扫描上限，磁盘清单已截断");
            }
        } catch (RuntimeException e) {
            warnings.add("扫描 resources/ 目录失败: " + e.getMessage());
        }

        Set<String> runningLower = new java.util.HashSet<>();
        for (String name : running) {
            runningLower.add(name.toLowerCase(Locale.ROOT));
        }

        // 先列已启动
        for (String name : running) {
            items.add(item(name, true, diskDescriptions.get(name)));
        }
        // 再列磁盘上未启动的
        for (Map.Entry<String, String> entry : diskDescriptions.entrySet()) {
            if (!runningLower.contains(entry.getKey().toLowerCase(Locale.ROOT))) {
                items.add(item(entry.getKey(), false, entry.getValue()));
            }
        }

        return new ResourceOverview(items, running, source, warnings,
                info != null && info.version() != null ? info.version() : null,
                consoleService.isAvailable(instanceId));
    }

    /**
     * 下发资源操作命令。
     *
     * @param instanceId 实例 ID
     * @param action     start / stop / restart / ensure
     * @param name       资源名（或分类名）
     * @return 下发结果说明
     */
    public String toggle(long instanceId, String action, String name) {
        String normalizedAction = action == null ? "" : action.trim().toLowerCase(Locale.ROOT);
        if (!ACTIONS.contains(normalizedAction)) {
            throw new IllegalArgumentException("不支持的操作: " + action + "（可选 start/stop/restart/ensure）");
        }
        String resourceName = normalizeResourceName(name);
        FvConsoleService.ConsoleEntry entry =
                consoleService.execute(instanceId, normalizedAction + " " + resourceName);
        return entry.command() + " | " + entry.message();
    }

    /**
     * 重扫 resources 目录（{@code refresh}），新放入的资源才可能被 start。
     *
     * @param instanceId 实例 ID
     * @return 下发结果说明
     */
    public String refresh(long instanceId) {
        FvConsoleService.ConsoleEntry entry = consoleService.execute(instanceId, "refresh");
        return entry.command() + " | " + entry.message();
    }

    /**
     * 校验资源名：只允许字母数字下划线连字符点（FXServer 资源名规则），允许 [分类] 前缀。
     *
     * @param name 原始名
     * @return 规范化后的名字
     */
    public static String normalizeResourceName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("资源名不能为空");
        }
        String trimmed = name.trim();
        if (!trimmed.matches("\\[[A-Za-z0-9_\\- ]+][A-Za-z0-9_.\\-]*")
                && !trimmed.matches("[A-Za-z0-9_][A-Za-z0-9_.\\-]{0,63}")) {
            throw new IllegalArgumentException("资源名非法: " + trimmed);
        }
        return trimmed;
    }

    /** 是否受保护资源（前端据此弹二次确认） */
    public static boolean isProtected(String name) {
        return name != null && PROTECTED.contains(name.toLowerCase(Locale.ROOT));
    }

    private static ResourceItem item(String name, boolean running, String description) {
        return new ResourceItem(name, running, isProtected(name), description,
                running ? "已启动" : "未启动");
    }

    /**
     * 资源条目。
     *
     * @param name         资源名
     * @param running      是否已启动（来源 /info.json）
     * @param protectedRes 是否受保护资源
     * @param description  描述（来自 fxmanifest，可能为 null）
     * @param stateText    状态文案
     */
    public record ResourceItem(String name, boolean running, boolean protectedRes,
                               String description, String stateText) {
    }

    /**
     * 资源总览。
     *
     * @param items             条目（已启动在前）
     * @param running           已启动资源名
     * @param source            数据来源标识
     * @param warnings          降级/告警说明
     * @param serverVersion     FXServer 版本
     * @param consoleAvailable  控制台通道是否可用（不可用时启停按钮需禁用）
     */
    public record ResourceOverview(List<ResourceItem> items, List<String> running, String source,
                                   List<String> warnings, String serverVersion,
                                   boolean consoleAvailable) {
    }

    /**
     * 磁盘资源清单扫描器：遍历 {@code resources/} 两级目录找 fxmanifest.lua。
     * <p>
     * 分类目录（{@code [system]}、{@code [local]}）不是资源，要下钻一层。
     * 扫描失败一律降级为空清单，绝不抛异常打断页面。
     */
    @Slf4j
    @Service
    @RequiredArgsConstructor
    public static class FivemResourceScanner {

        /** 扫描上限，防止超大资源库把接口拖垮 */
        private static final int MAX_ENTRIES = 2000;

        private final InstanceFileService instanceFileService;

        /**
         * 扫描资源目录。
         *
         * @param instanceId 实例 ID
         * @return 扫描结果（资源名 → 描述）
         */
        public ScanResult scan(long instanceId) {
            Map<String, String> resources = new LinkedHashMap<>();
            boolean truncated = false;
            List<com.gameplatform.plugin.service.FileAccessService.FileInfo> top;
            try {
                top = instanceFileService.listFiles(instanceId, RESOURCES_DIR);
            } catch (RuntimeException e) {
                log.debug("[FiveM] 列出 resources/ 失败: instanceId={}, error={}", instanceId, e.getMessage());
                return new ScanResult(resources, false);
            }
            if (top == null) {
                return new ScanResult(resources, false);
            }
            int visited = 0;
            for (com.gameplatform.plugin.service.FileAccessService.FileInfo entry : top) {
                if (entry == null || !entry.isDirectory()) {
                    continue;
                }
                String dirName = entry.getName();
                if (dirName == null || dirName.isBlank()) {
                    continue;
                }
                if (visited++ >= MAX_ENTRIES) {
                    truncated = true;
                    break;
                }
                if (dirName.startsWith(CATEGORY_PREFIX)) {
                    // 分类目录：下钻一层
                    List<com.gameplatform.plugin.service.FileAccessService.FileInfo> children;
                    try {
                        children = instanceFileService.listFiles(instanceId, RESOURCES_DIR + "/" + dirName);
                    } catch (RuntimeException e) {
                        continue;
                    }
                    for (com.gameplatform.plugin.service.FileAccessService.FileInfo child : children) {
                        if (child == null || !child.isDirectory() || child.getName() == null) {
                            continue;
                        }
                        String path = RESOURCES_DIR + "/" + dirName + "/" + child.getName();
                        String description = readDescription(instanceId, path);
                        // 分类下的资源在控制台仍按资源名寻址，不带分类前缀
                        resources.put(child.getName(), description);
                    }
                } else {
                    String path = RESOURCES_DIR + "/" + dirName;
                    resources.put(dirName, readDescription(instanceId, path));
                }
            }
            return new ScanResult(resources, truncated);
        }

        /** 读 fxmanifest 里的 description 字段（尽力而为，读不到返回 null） */
        private String readDescription(long instanceId, String resourceDir) {
            try {
                String manifest = instanceFileService.readTextFile(instanceId, resourceDir + "/" + FXMANIFEST);
                return FvManifestParser.description(manifest);
            } catch (RuntimeException e) {
                return null;
            }
        }

        /**
         * 扫描结果。
         *
         * @param resources 资源名 → 描述
         * @param truncated 是否因上限被截断
         */
        public record ScanResult(Map<String, String> resources, boolean truncated) {
        }
    }
}
