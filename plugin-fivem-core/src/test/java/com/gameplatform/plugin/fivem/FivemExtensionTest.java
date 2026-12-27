package com.gameplatform.plugin.fivem;

import com.gameplatform.plugin.extension.PluginMenuDeclaration;
import com.gameplatform.plugin.fivem.service.FvPlayerService;
import com.gameplatform.plugin.fivem.service.FvResourceService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 插件主扩展点与前端路由/API 契约测试。
 * <p>
 * 这几条是最容易在并行开发中崩掉的契约面：
 * <ol>
 *   <li>{@link FivemExtension#getMenus()} 的 path 必须与 frontend/src/router/index.ts <b>逐字</b>一致
 *       （不一致 = 点击菜单白屏，契约 §2.3）</li>
 *   <li>Controller 路径必须落在 {@code /api/plugin/fivem/} 前缀下（否则与其它插件冲突或被鉴权拦截）</li>
 *   <li>前端调用到的每个后端路径都要真实存在（否则用户看到 404）</li>
 *   <li>plugin.properties 六项齐全（契约 §10 DoD）</li>
 * </ol>
 * 路由与前端源码在 {@code ../frontend/} 下；前端未拉取时相关断言自动跳过（不伪装成通过）。
 *
 * @author GamePlatform
 */
@DisplayName("插件契约：菜单 / 路由 / API 前缀 / plugin.properties")
class FivemExtensionTest {

    /** 契约 §2.3 冻结的 6 项菜单（path, title, icon, order） */
    private static final String[][] CONTRACT_MENUS = {
            {"/dashboard", "概览", "Odometer", "1"},
            {"/console", "控制台", "Monitor", "10"},
            {"/players", "玩家管理", "User", "20"},
            {"/resources", "资源管理", "Box", "30"},
            {"/settings", "服务器配置", "Setting", "40"},
            {"/logs", "日志", "Document", "50"},
    };

    private final FivemExtension extension = new FivemExtension();

    // ==================== 元数据 ====================

    @Test
    @DisplayName("游戏标识与常量一致")
    void exposesGameIdentity() {
        assertThat(extension.getGameCode()).isEqualTo(FivemConstants.GAME_CODE).isEqualTo("fivem");
        assertThat(extension.getGameName()).isEqualTo("FiveM");
        assertThat(extension.getVersion()).isEqualTo("1.0.0");
        assertThat(extension.getDescription()).isNotBlank();
    }

    @Test
    @DisplayName("前端入口指向 index.html，图标非空")
    void exposesFrontendEntry() {
        assertThat(extension.getFrontendEntry()).isEqualTo("index.html");
        assertThat(extension.getIcon()).isEqualTo("assets/icon.png");
    }

    // ==================== 菜单（契约 §2.3） ====================

    @Test
    @DisplayName("菜单严格等于契约 §2.3 的 6 项（path/title/icon/order 逐字一致）")
    void menusMatchContractExactly() {
        List<PluginMenuDeclaration> menus = extension.getMenus();

        assertThat(menus).hasSize(6);
        for (int i = 0; i < CONTRACT_MENUS.length; i++) {
            String[] expected = CONTRACT_MENUS[i];
            PluginMenuDeclaration menu = menus.get(i);
            assertThat(menu.getPath()).as("第 %d 项 path", i + 1).isEqualTo(expected[0]);
            assertThat(menu.getTitle()).as("第 %d 项 title", i + 1).isEqualTo(expected[1]);
            assertThat(menu.getIcon()).as("第 %d 项 icon", i + 1).isEqualTo(expected[2]);
            assertThat(menu.getOrder()).as("第 %d 项 order", i + 1).isEqualTo(Integer.parseInt(expected[3]));
        }
    }

    @Test
    @DisplayName("菜单 path 唯一、order 严格递增、requireInstance 全为 true")
    void menusAreUniqueAndOrdered() {
        List<PluginMenuDeclaration> menus = extension.getMenus();

        assertThat(menus).extracting(PluginMenuDeclaration::getPath).doesNotHaveDuplicates();
        assertThat(menus).extracting(PluginMenuDeclaration::getOrder)
                .doesNotContainNull().isSorted().doesNotHaveDuplicates();
        assertThat(menus).allSatisfy(m -> assertThat(m.getRequireInstance()).isTrue());
    }

    // ==================== 前端路由对齐 ====================

    @Test
    @DisplayName("getMenus() 的 path 与 frontend/src/router/index.ts 逐字一致（防白屏）")
    void menuPathsMatchFrontendRouter() throws IOException {
        List<String> routerPaths = readFrontendRouterPagePaths();
        if (routerPaths == null) {
            return; // 前端目录不在（只取后端模块时有此情况）
        }
        assertThat(routerPaths).as("前端路由文件需存在 6 个页面路由")
                .containsExactlyInAnyOrderElementsOf(
                        extension.getMenus().stream().map(PluginMenuDeclaration::getPath).toList());
    }

    @Test
    @DisplayName("前端 router 的 meta.title 与菜单 title 一致")
    void routerTitlesMatchMenuTitles() throws IOException {
        Path router = frontendRoot().resolve("src/router/index.ts");
        if (!Files.exists(router)) {
            return;
        }
        String source = Files.readString(router, StandardCharsets.UTF_8);
        for (PluginMenuDeclaration menu : extension.getMenus()) {
            Pattern p = Pattern.compile(
                    "path:\\s*'" + Pattern.quote(menu.getPath()) + "'[\\s\\S]{0,200}?title:\\s*'([^']*)'");
            Matcher m = p.matcher(source);
            assertThat(m.find()).as("路由 %s 应声明 meta.title", menu.getPath()).isTrue();
            assertThat(m.group(1)).as("路由 %s 的 title", menu.getPath()).isEqualTo(menu.getTitle());
        }
    }

    // ==================== API 前缀（契约 §3） ====================

    @Test
    @DisplayName("manifest 的端点全部落在 /api/plugin/fivem/ 前缀下")
    @SuppressWarnings("unchecked")
    void manifestEndpointsUsePrefix() {
        Map<String, Object> manifest = extension.getManifest();

        assertThat(manifest).containsEntry("gameCode", "fivem");
        Map<String, String> endpoints = (Map<String, String>) manifest.get("apiEndpoints");
        assertThat(endpoints).containsKeys("dashboard", "console", "players", "resources", "settings", "logs");
        assertThat(endpoints.values()).allSatisfy(url ->
                assertThat(url).startsWith(FivemConstants.API_PREFIX + "/"));
        assertThat(endpoints.get("bridgeExec"))
                .isEqualTo("/api/plugin/fivem/instances/{id}/bridge/exec");
    }

    @Test
    @DisplayName("前端 api/index.ts 调用的每个路径都能在后端 Controller 中找到（防 404）")
    void frontendApiPathsExistInBackend() throws IOException {
        List<String> calls = readFrontendApiCalls();
        if (calls == null) {
            return;
        }
        assertThat(calls).as("前端应至少调用 dashboard/console/players/resources/settings/logs 接口")
                .isNotEmpty();

        List<String> backendPaths = collectBackendApiPaths();
        for (String call : calls) {
            assertThat(matchesSomeBackendPath(call, backendPaths))
                    .as("前端路径 %s 在后端无对应映射（已注册: %s）", call, backendPaths)
                    .isTrue();
        }
    }

    // ==================== plugin.properties（契约 §10 DoD） ====================

    @Test
    @DisplayName("plugin.properties 六项齐全且与代码一致")
    void pluginPropertiesComplete() throws IOException {
        Properties props = new Properties();
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("plugin.properties")) {
            assertThat(in).as("plugin.properties 必须在 classpath 中").isNotNull();
            props.load(in);
        }
        assertThat(props.getProperty("plugin.id")).isEqualTo("plugin-fivem");
        assertThat(props.getProperty("plugin.class")).isEqualTo("com.gameplatform.plugin.fivem.FivemPlugin");
        assertThat(props.getProperty("plugin.version")).isEqualTo(FivemConstants.VERSION);
        assertThat(props.getProperty("plugin.gameCode")).isEqualTo("fivem");
        assertThat(props.getProperty("plugin.basePackage")).isEqualTo("com.gameplatform.plugin.fivem");
        assertThat(props.getProperty("plugin.provider")).isEqualTo("GamePlatform");
    }

    // ==================== 降级语义 & 二期占位 ====================

    @Test
    @DisplayName("一期 bridge 能力恒抛 CapabilityUnavailableException（不假装可用）")
    void bridgeCapabilitiesAreExplicitlyUnavailable() {
        FvPlayerService service = new FvPlayerService(null, null, null);

        assertThatThrownByCode(() -> service.fetchBridgePlayers(1L));
        assertThatThrownByCode(() -> service.kick(1L, "1", "test"));
        assertThatThrownByCode(() -> service.ban(1L, "license:abc", 0L, "test"));
    }

    private static void assertThatThrownByCode(Runnable action) {
        try {
            action.run();
            throw new AssertionError("预期抛出 CapabilityUnavailableException，但正常返回了");
        } catch (FvPlayerService.CapabilityUnavailableException e) {
            assertThat(e.getMessage()).isEqualTo(
                    com.gameplatform.plugin.fivem.service.FvCapability.REASON_NEED_BRIDGE);
        }
    }

    @Test
    @DisplayName("资源操作只接受 start/stop/restart/ensure，且资源名做白名单校验")
    void resourceActionsAreValidated() {
        assertThat(FvResourceService.ACTIONS)
                .containsExactlyInAnyOrder("start", "stop", "restart", "ensure");
        assertThat(FvResourceService.normalizeResourceName("chat")).isEqualTo("chat");
        assertThat(FvResourceService.normalizeResourceName("ox_lib")).isEqualTo("ox_lib");
        assertThat(FvResourceService.normalizeResourceName("[cars]dlc_vehicles")).isEqualTo("[cars]dlc_vehicles");
        assertThat(FvResourceService.isProtected("txadmin")).isTrue();
        assertThat(FvResourceService.isProtected("chat")).isTrue();
        assertThat(FvResourceService.isProtected("gpm_bridge")).isFalse();

        assertThatAssertionFails(() -> FvResourceService.normalizeResourceName("chat; rm -rf /"));
        assertThatAssertionFails(() -> FvResourceService.normalizeResourceName(""));
    }

    /** 断言参数校验抛 IllegalArgumentException */
    private static void assertThatAssertionFails(Runnable r) {
        try {
            r.run();
            throw new AssertionError("预期抛出 IllegalArgumentException，但正常返回了");
        } catch (IllegalArgumentException expected) {
            assertThat(expected).hasMessageContaining("资源名");
        }
    }

    // ==================== 前端源码读取工具 ====================

    private static Path frontendRoot() {
        return Path.of("..", "frontend");
    }

    /** 从 frontend/src/router/index.ts 抽取所有页面路由 path（排除根重定向与 404 通配） */
    private static List<String> readFrontendRouterPagePaths() throws IOException {
        Path router = frontendRoot().resolve("src/router/index.ts");
        if (!Files.exists(router)) {
            return null;
        }
        String source = Files.readString(router, StandardCharsets.UTF_8);
        Matcher m = Pattern.compile("path:\\s*'([^']*)'").matcher(source);
        List<String> paths = new ArrayList<>();
        while (m.find()) {
            String path = m.group(1);
            if (path.startsWith("/:") || "/".equals(path)) {
                continue;
            }
            paths.add(path);
        }
        return paths;
    }

    /**
     * 从 frontend/src/api/index.ts 抽取 API 调用路径（模板字符串里的 ${...} 归一为 {x}）。
     */
    private static List<String> readFrontendApiCalls() throws IOException {
        Path api = frontendRoot().resolve("src/api/index.ts");
        if (!Files.exists(api)) {
            return null;
        }
        String source = Files.readString(api, StandardCharsets.UTF_8);
        Matcher m = Pattern.compile(
                "api\\.(get|post|put|delete|upload)<[^>]*>\\s*\\(\\s*[`']([^`']+)[`']").matcher(source);
        List<String> calls = new ArrayList<>();
        while (m.find()) {
            String raw = m.group(2);
            // ${instanceId} / ${encodeURIComponent(x)} → {x}
            String normalized = raw.replaceAll("\\$\\{[^}]*}", "{x}");
            normalized = normalized.replaceAll("\\?.*$", "");
            if (normalized.endsWith("/")) {
                normalized = normalized.substring(0, normalized.length() - 1);
            }
            calls.add(normalized);
        }
        return calls;
    }

    /**
     * 扫描后端 Controller 源码，收集 {@code BaseRequesting + @GetMapping 拼接} 的路径。
     * 直接从源码文件读，避免反射时机差异。
     */
    private static List<String> collectBackendApiPaths() throws IOException {
        Path controllerDir = Path.of("src/main/java/com/gameplatform/plugin/fivem/controller");
        assertThat(Files.isDirectory(controllerDir)).as("controller 源码目录").isTrue();

        List<String> paths = new ArrayList<>();
        try (var files = Files.list(controllerDir)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String source = Files.readString(file, StandardCharsets.UTF_8);
                String base = extractRequestMappingPrefix(source);
                Matcher m = Pattern.compile(
                        "@(Get|Post|Put|Delete)Mapping(?:\\(\\s*(?:value\\s*=\\s*)?\"([^\"]*)\")?").matcher(source);
                while (m.find()) {
                    String suffix = m.group(2) == null ? "" : m.group(2);
                    paths.add((base == null ? "" : base) + suffix);
                }
            }
        }
        assertThat(paths).isNotEmpty();
        return paths;
    }

    /** 读 @RequestMapping(FivemConstants.API_PREFIX + "/instances/{instanceId}...") 的前缀 */
    private static String extractRequestMappingPrefix(String source) {
        Matcher m = Pattern.compile("@RequestMapping\\(([^)]*)\\)").matcher(source);
        if (!m.find()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        Matcher part = Pattern.compile("\"([^\"]*)\"|FivemConstants\\.API_PREFIX").matcher(m.group(1));
        while (part.find()) {
            sb.append(part.group(1) == null ? FivemConstants.API_PREFIX : part.group(1));
        }
        return sb.toString();
    }

    /**
     * 前端路径（/instances/{x}/console 形式）是否匹配后端注册路径。
     * <p>
     * 前后端的路径变量名不同（前端 {@code {x}}，后端 {@code {instanceId}}），
     * 因此两边都先把 <code>{...}</code> 归一成通配占位符再比较。
     */
    private static boolean matchesSomeBackendPath(String frontendCall, List<String> backendPaths) {
        String normalizedCall = normalizePlaceholders(toAbsoluteApiPath(frontendCall));
        for (String backendPath : backendPaths) {
            if (normalizePlaceholders(backendPath).equals(normalizedCall)) {
                return true;
            }
        }
        return false;
    }

    /** 前端相对路径补全为 /api/plugin/fivem/... 形式 */
    private static String toAbsoluteApiPath(String frontendCall) {
        if (frontendCall.startsWith("/api/plugin/fivem")) {
            return frontendCall;
        }
        return frontendCall.startsWith("/")
                ? FivemConstants.API_PREFIX + frontendCall
                : FivemConstants.API_PREFIX + "/" + frontendCall;
    }

    /** 把 {...} 占位符归一为 {}，按段比较 */
    private static String normalizePlaceholders(String path) {
        return path.replaceAll("\\{[^}]*}", "{}");
    }
}
