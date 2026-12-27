package com.gameplatform.plugin.fivem.deploy;

import com.gameplatform.plugin.fivem.FivemConstants;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * FiveM 部署配置（docker-compose 编排模板）。
 * <p>
 * 事实依据（调研 01-fivem §1.1 / §2.5 / §6.1 R9）：
 * <ul>
 *   <li>镜像 {@code spritsail/fivem}：/config 挂 server-data（含 server.cfg、resources/），
 *       /txData 挂 txAdmin 数据（admins.json、playersDB.json、logs/）</li>
 *   <li>环境变量约定 {@code LICENSE_KEY} / {@code RCON_PASSWORD} / {@code ENABLE_TXADMIN}</li>
 *   <li><b>必须 {@code tty: true}</b>：镜像强制伪 TTY，否则容器启动即崩。
 *       同时它是控制台通道的前提 —— 本插件的命令通过 {@code docker exec -i sh -lc 'cat > /proc/1/fd/0'}
 *       写<b>主进程</b> stdin 下发，没有 TTY 就没有稳定可写的 stdin</li>
 *   <li>端口：30120 的 <b>TCP 和 UDP 都要映射</b>（TCP 是游戏 HTTP 端点与客户端资源下载，UDP 是游戏协议本身），
 *       40120 是 txAdmin 面板</li>
 * </ul>
 * <p>
 * 注意：RCON 端口 30120/UDP 仅供用户可选开启（{@code RCON_PASSWORD} 为空即关闭）。
 * 本插件<b>不使用</b> RCON —— FXServer RCON 是 Quake3 风格 UDP 报文，与宿主 Source RCON 不兼容，
 * 且在公网 UDP 上传递明文密码、无账号、无审计。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class FivemDeployConfig {

    private FivemDeployConfig() {
    }

    /** 部署类型 code（与 DeployAdapter.DeployType 一致） */
    public static final String DEPLOY_TYPE = "docker-compose";

    private static final String COMPOSE_TEMPLATE = String.join("\n",
            "services:",
            "  fivem:",
            "    image: ${IMAGE_REPO:-spritsail/fivem}:${IMAGE_TAG:-latest}",
            "    container_name: ${CONTAINER_NAME:-fivem-server}",
            "    restart: unless-stopped",
            // ★ 决定性一行：spritsail/fivem 强制伪 TTY，缺失则启动即崩
            "    tty: true",
            "    stdin_open: true",
            "    ports:",
            "      - \"${GAME_PORT:-30120}:30120/tcp\"",
            "      - \"${GAME_PORT:-30120}:30120/udp\"",
            "      - \"${TXADMIN_PORT:-40120}:40120/tcp\"",
            "    environment:",
            "      LICENSE_KEY: ${LICENSE_KEY}",
            "      RCON_PASSWORD: ${RCON_PASSWORD}",
            "      ENABLE_TXADMIN: ${ENABLE_TXADMIN:-true}",
            "      NO_DEFAULT_CONFIG: ${NO_DEFAULT_CONFIG:-false}",
            "    volumes:",
            "      - ${CONFIG_VOLUME:-fivem-data}:/config",
            "      - ${TXDATA_VOLUME:-fivem-txdata}:/txData",
            "      - /etc/localtime:/etc/localtime:ro",
            "");

    /**
     * 构建 docker-compose 部署配置节。
     * <p>
     * 键名与主应用游戏元数据 {@code deployConfig} 的同名节完全同构（整节替换语义），
     * 因此除模板与环境变量外，还要声明：
     * <ul>
     *   <li>{@code workingDir} 写进 configInfo.containerWorkDir，即 InstanceFileService 的根目录
     *       （spritsail/fivem 的 server-data 在容器内 /config）</li>
     *   <li>{@code serviceName} 供 InstanceFileService 经 compose ps 解析容器</li>
     * </ul>
     *
     * @return 部署配置 Map（不可变结构由调用方使用，值可读）
     */
    public static Map<String, Object> build() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("composeTemplate", COMPOSE_TEMPLATE);

        // 容器内 /config 即 server-data（server.cfg、resources/），文件层根目录
        config.put("workingDir", "/config");
        config.put("serviceName", "fivem");
        config.put("imageRepo", "spritsail/fivem");
        config.put("imageTag", "latest");
        config.put("shortname", "fivem");

        config.put("variables", buildVariables());
        config.put("namedVolumes", List.of("fivem-data", "fivem-txdata"));
        return config;
    }

    /**
     * 部署向导变量声明：{@code name} 即 .env 键名，模板里的 {@code ${NAME}} 由此填充。
     */
    private static List<Map<String, Object>> buildVariables() {
        return List.of(
                variable("CONTAINER_NAME", "容器名称", "fivem-server", true,
                        "Docker 容器名称"),
                variable("IMAGE_REPO", "镜像仓库", "spritsail/fivem", true,
                        "FiveM 服务端镜像仓库"),
                variable("IMAGE_TAG", "镜像标签", "latest", true,
                        "镜像标签；spritsail/fivem 没有 latest-recommended，只能取 latest 或具体 build 号"),
                // 必填：无 license key 时 FXServer 报 "no license key was specified" 直接退出
                variable("LICENSE_KEY", "Cfx.re License Key", "", false,
                        "必填。在 portal.cfx.re 申请，格式 cfxk_xxx_xxxxxx"),
                variable("RCON_PASSWORD", "RCON 口令", "", false,
                        "可选且不建议开启：FXServer RCON 是 UDP 明文口令，本插件不依赖它"),
                variable("ENABLE_TXADMIN", "启用 txAdmin", "true", true,
                        "true 时由 txAdmin 托管服务器（官方推荐路径）；本插件只做只读展示，不做自动化登录"),
                variable("NO_DEFAULT_CONFIG", "不生成默认配置", "false", true,
                        "true 时首次启动不写默认 server.cfg"),
                variable("GAME_PORT", "游戏端口", String.valueOf(FivemConstants.DEFAULT_GAME_PORT), true,
                        "30120 的 TCP 与 UDP 同时映射到此端口"),
                variable("TXADMIN_PORT", "txAdmin 端口", String.valueOf(FivemConstants.DEFAULT_TXADMIN_PORT),
                        true, "txAdmin 面板端口，不能等于游戏端口"),
                variable("CONFIG_VOLUME", "数据卷（server-data）", "fivem-data", true,
                        "挂载到容器 /config，存放 server.cfg 与 resources/"),
                variable("TXDATA_VOLUME", "数据卷（txData）", "fivem-txdata", true,
                        "挂载到容器 /txData，存放 txAdmin 的 admins.json、playersDB.json、logs/")
        );
    }

    private static Map<String, Object> variable(String name, String label, String defaultValue,
                                                boolean hidden, String description) {
        Map<String, Object> var = new LinkedHashMap<>();
        var.put("name", name);
        var.put("label", label);
        var.put("type", "string");
        var.put("defaultValue", defaultValue);
        // LICENSE_KEY 必须由用户填写；其余均有默认值
        var.put("required", "LICENSE_KEY".equals(name));
        var.put("description", description);
        var.put("hidden", hidden);
        return var;
    }
}
