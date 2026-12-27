package com.gameplatform.plugin.fivem.service;

/**
 * 能力名常量与降级原因文案（前后端共用的唯一事实源）。
 * <p>
 * <b>为什么要有这一层</b>：FiveM 的服务端公开 HTTP 端点只给"人数"级别信息，
 * 结构化能力（踢人、封禁、identifiers、实时玩家名）必须依赖自建 bridge resource。
 * 一期不装 bridge，因此这些能力<b>必须显式标为 unavailable 并在 UI 上禁用</b>，
 * 绝不能返回假数据或假装成功（票 FV-1 的硬性要求）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class FvCapability {

    private FvCapability() {
    }

    // ===== 能力名 =====

    /** 服务器概览（/dynamic.json + /info.json，免鉴权） */
    public static final String DASHBOARD = "dashboard";
    /** 控制台命令下发（docker 主进程 stdin） */
    public static final String CONSOLE = "console";
    /** 在线人数（/dynamic.json 的 clients） */
    public static final String PLAYER_COUNT = "playerCount";
    /** 在线玩家明细（名字 / identifiers / ping） */
    public static final String PLAYER_LIST = "playerList";
    /** 踢人 */
    public static final String KICK = "kick";
    /** 封禁 / 解封 */
    public static final String BAN = "ban";
    /** 资源列表 */
    public static final String RESOURCE_LIST = "resourceList";
    /** 资源启停（控制台命令） */
    public static final String RESOURCE_CONTROL = "resourceControl";
    /** server.cfg 读写 */
    public static final String SERVER_CFG = "serverCfg";
    /** 日志查看 */
    public static final String LOGS = "logs";

    // ===== 降级原因 =====

    /** bridge resource 未安装时的统一文案 */
    public static final String REASON_NEED_BRIDGE =
            "需安装 GPM Bridge 资源（二期能力）";

    /** bridge resource 未安装时的详细说明，前端 tooltip 展示 */
    public static final String REASON_NEED_BRIDGE_DETAIL =
            "FiveM 的 /players.json 在引入 sv_playersToken 后对未鉴权请求返回脱敏假数据"
                    + "（name=\"Player\"、identifiers=[]），因此玩家标识符与踢人/封禁无法经官方 HTTP 端点获得。"
                    + "这些能力需要 GPM Bridge 资源（自建 Lua resource，经 SetHttpHandler 暴露结构化 REST），"
                    + "属二期交付范围。一期不做任何「假装可用」的实现。";

    /** 控制台通道不可用（非 docker 部署） */
    public static final String REASON_NO_CONSOLE =
            "控制台通道不可用：当前实例不是 docker/compose 部署，无法写入服务器进程 stdin";

    /** 服务器不可达 */
    public static final String REASON_SERVER_DOWN =
            "/info.json 与 /dynamic.json 不可达：服务器可能未运行，或 game 端口未映射";

    /** 游戏 HTTP 端口未连通 */
    public static final String REASON_INFO_UNREACHABLE = "/info.json 不可达（服务器未运行或 game 端口不通）";
}
