package com.gameplatform.plugin.fivem;

import com.gameplatform.plugin.extension.DeployConfigDeclaration;
import com.gameplatform.plugin.extension.GameEnhancementExtension;
import com.gameplatform.plugin.extension.PluginMenuDeclaration;
import com.gameplatform.plugin.fivem.deploy.FivemDeployConfig;
import lombok.extern.slf4j.Slf4j;
import org.pf4j.Extension;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * FiveM 游戏增强扩展点实现
 * <p>
 * 菜单清单（契约 §2.3）必须与 frontend/src/router/index.ts 路由 <b>逐字</b> 对齐，
 * 否则主应用点击菜单进入子应用后路由不命中 → 白屏。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Extension
public class FivemExtension implements GameEnhancementExtension {

    @Override
    public String getGameCode() {
        return FivemConstants.GAME_CODE;
    }

    @Override
    public String getGameName() {
        return FivemConstants.GAME_NAME;
    }

    @Override
    public String getVersion() {
        return FivemConstants.VERSION;
    }

    @Override
    public String getDescription() {
        return "FiveM（GTA V 私服）游戏服务器增强插件："
                + "基于 FXServer 公开 HTTP 端点（/dynamic.json、/info.json）的只读仪表盘 + "
                + "docker stdin 控制台 + server.cfg 结构化编辑 + 资源启停；"
                + "踢人/封禁等结构化管理能力需安装 GPM Bridge 资源（二期），当前显式降级";
    }

    /**
     * 菜单清单（契约 §2.3）：6 项，path/title/icon/order 逐字对齐。
     */
    @Override
    public List<PluginMenuDeclaration> getMenus() {
        return List.of(
                PluginMenuDeclaration.builder()
                        .title("概览").path("/dashboard").icon("Odometer").order(1).build(),
                PluginMenuDeclaration.builder()
                        .title("控制台").path("/console").icon("Monitor").order(10).build(),
                PluginMenuDeclaration.builder()
                        .title("玩家管理").path("/players").icon("User").order(20).build(),
                PluginMenuDeclaration.builder()
                        .title("资源管理").path("/resources").icon("Box").order(30).build(),
                PluginMenuDeclaration.builder()
                        .title("服务器配置").path("/settings").icon("Setting").order(40).build(),
                PluginMenuDeclaration.builder()
                        .title("日志").path("/logs").icon("Document").order(50).build()
        );
    }

    @Override
    public Map<String, Object> getManifest() {
        Map<String, Object> manifest = new HashMap<>();
        manifest.put("gameCode", getGameCode());
        manifest.put("gameName", getGameName());
        manifest.put("version", getVersion());
        manifest.put("description", getDescription());

        Map<String, String> apiEndpoints = new HashMap<>();
        apiEndpoints.put("info", FivemConstants.API_PREFIX + "/info");
        apiEndpoints.put("capabilities", FivemConstants.API_PREFIX + "/capabilities");
        apiEndpoints.put("dashboard", FivemConstants.API_PREFIX + "/instances/{id}/dashboard");
        apiEndpoints.put("console", FivemConstants.API_PREFIX + "/instances/{id}/console");
        apiEndpoints.put("consoleHistory", FivemConstants.API_PREFIX + "/instances/{id}/console/history");
        apiEndpoints.put("players", FivemConstants.API_PREFIX + "/instances/{id}/players");
        apiEndpoints.put("resources", FivemConstants.API_PREFIX + "/instances/{id}/resources");
        apiEndpoints.put("resourcesToggle", FivemConstants.API_PREFIX + "/instances/{id}/resources/toggle");
        apiEndpoints.put("settings", FivemConstants.API_PREFIX + "/instances/{id}/settings");
        apiEndpoints.put("logs", FivemConstants.API_PREFIX + "/instances/{id}/logs");
        apiEndpoints.put("bridgeStatus", FivemConstants.API_PREFIX + "/instances/{id}/bridge/status");
        apiEndpoints.put("bridgeExec", FivemConstants.API_PREFIX + "/instances/{id}/bridge/exec");
        manifest.put("apiEndpoints", apiEndpoints);

        return manifest;
    }

    @Override
    public String getIcon() {
        return "assets/icon.png";
    }

    @Override
    public String getFrontendEntry() {
        return "index.html";
    }

    /**
     * 部署声明（契约 §8）：只声明 docker-compose，编排模板由插件提供、主应用整节替换。
     */
    @Override
    public List<DeployConfigDeclaration> getDeployConfigs() {
        return List.of(new DeployConfigDeclaration("docker-compose", FivemDeployConfig.build()));
    }
}
