package com.gameplatform.plugin.fivem;

/**
 * FiveM 插件常量
 * <p>
 * 端口与路径的事实来源见调研报告 {@code 01-fivem.md}：
 * <ul>
 *   <li>游戏 HTTP 端点（/dynamic.json、/info.json、/players.json）与游戏端口同号，默认 30120 TCP</li>
 *   <li>txAdmin 面板默认 40120 TCP（官方不允许设为 30120）</li>
 *   <li>FXServer RCON 走 <b>30120/UDP</b> 且是 Quake3 风格报文，与宿主 Source RCON 不兼容 —— 本插件不使用它</li>
 * </ul>
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class FivemConstants {

    private FivemConstants() {
    }

    /** 游戏编码（契约 §1） */
    public static final String GAME_CODE = "fivem";

    /** 游戏名称 */
    public static final String GAME_NAME = "FiveM";

    /** 插件版本 */
    public static final String VERSION = "1.0.0";

    /** 插件 ID（与 pom 的 plugin.id / plugin.properties 一致） */
    public static final String PLUGIN_ID = "plugin-fivem";

    /** 插件 API 前缀（主应用 context-path /api 被框架剥离，控制器实际注册为 /api/plugin/fivem/**） */
    public static final String API_PREFIX = "/api/plugin/fivem";

    /** FXServer 游戏 HTTP 端口（同一端口承载 /dynamic.json、/info.json 与各 resource 的 SetHttpHandler） */
    public static final int DEFAULT_GAME_PORT = 30120;

    /** txAdmin 面板端口（本期仅展示，不做自动化登录：无稳定 REST API） */
    public static final int DEFAULT_TXADMIN_PORT = 40120;

    /** 平台端口声明里承载游戏 HTTP 端点的标准键（优先），其次 game */
    public static final String PORT_KEY_GAME = "game";

    /** 隧道远端目标：docker / docker-compose 部署下端口映射绑定在主机回环上 */
    public static final String TUNNEL_REMOTE_HOST = "127.0.0.1";

    /** server.cfg 相对路径（相对实例游戏数据根目录 = 容器内 /config） */
    public static final String SERVER_CFG_PATH = "server.cfg";

    /** /info.json 有速率限制 RateLimiterDefaults{4.0, 10.0}，缓存窗口内不重复请求 */
    public static final int INFO_JSON_CACHE_MS = 5_000;

    /** HTTP 调用超时（毫秒） */
    public static final int HTTP_TIMEOUT_MS = 5_000;

    /** 控制台命令历史上限（每实例） */
    public static final int CONSOLE_HISTORY_LIMIT = 200;

    /** GPM Bridge resource 名称（二期能力的装载目标） */
    public static final String BRIDGE_RESOURCE_NAME = "gpm_bridge";

    /** GPM Bridge 共享密钥在 server.cfg 中使用的变量名（必须 set，绝不用 setr） */
    public static final String BRIDGE_TOKEN_CONVAR = "gpm_bridge_token";
}
