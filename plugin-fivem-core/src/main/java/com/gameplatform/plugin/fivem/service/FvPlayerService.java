package com.gameplatform.plugin.fivem.service;

import com.gameplatform.plugin.extension.ExtensionClient;
import com.gameplatform.plugin.fivem.FivemConstants;
import com.gameplatform.plugin.fivem.extension.FvBridgeConfig;
import com.gameplatform.plugin.fivem.extension.spec.FvSpecs;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 玩家结构化能力服务 —— <b>一期只做降级判定，二期接入 GPM Bridge resource</b>。
 *
 * <h3>一期的确定性事实（为什么这些能力不可用）</h3>
 * <ol>
 *   <li><b>在线人数</b>：来自 {@code /dynamic.json} 的 {@code clients}，免鉴权，一期<b>可用</b>。</li>
 *   <li><b>玩家明细</b>：官方 {@code /players.json} 自 {@code sv_playersToken} 引入后，
 *       未鉴权请求返回脱敏假数据（每人在线一条 {@code name:"Player", identifiers:[], ping:0, id:0}），
 *       既不能当真实名单，也拿不到 {@code license:} 等标识符。→ 一期<b>不可用</b>。</li>
 *   <li><b>踢人</b>：原生控制台命令 {@code clientkick} 由 {@code rconlog} 资源提供；不走 bridge
 *       就只能依赖 {@code rconlog} 是否装载 + 玩家 id（而 id 来自脱敏的 /players.json 不可信）。
 *       为保证"按钮不代表能真的踢到正确的人"，一期<b>一律降级</b>。</li>
 *   <li><b>封禁</b>：FXServer <b>原生没有 ban 命令</b>，封禁只存在于 txAdmin 的 playersDB.json
 *       （无稳定 REST API）或游戏框架（ESX 无 bans 表 / QBCore 有 bans 表）。一期<b>不可用</b>。</li>
 * </ol>
 *
 * <h3>二期接口占位（本类已声明的签名，二期只换实现不换契约）</h3>
 * <ul>
 *   <li>{@link #fetchBridgePlayers(long)} → {@code List<BridgePlayer>}（GET {base}/gpm_bridge/players）</li>
 *   <li>{@link #kick(long, String, String)} → {@code (POST {base}/gpm_bridge/kick {src, reason})}</li>
 *   <li>{@link #ban(long, String, long, String)} → {@code (POST {base}/gpm_bridge/ban {identifier, minutes, reason})}</li>
 * </ul>
 * 上述三个方法一期统一抛 {@link CapabilityUnavailableException}，
 * Controller 把它翻译成 {@code Result.fail(501xx, 需安装 GPM Bridge 资源（二期能力）)}。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FvPlayerService {

    private final ExtensionClient extensionClient;
    private final FvInstanceContext instanceContext;
    private final FvInfoClient infoClient;

    /**
     * 查询实例的能力矩阵。
     *
     * @param instanceId 实例 ID
     * @return 能力名 → 描述（available / reason / detail）
     */
    public Map<String, Map<String, Object>> capabilities(long instanceId) {
        FvInstanceContext.Context ctx = instanceContext.resolve(instanceId);
        boolean consoleOk = ctx.isDocker() && ctx.hostId() != null;
        boolean httpOk;
        try {
            httpOk = infoClient.fetchDynamic(instanceId) != null;
        } catch (RuntimeException e) {
            httpOk = false;
        }
        boolean bridgeReady = isBridgeConfigured(instanceId);

        Map<String, Map<String, Object>> caps = new LinkedHashMap<>();
        caps.put(FvCapability.DASHBOARD, ok());
        caps.put(FvCapability.CONSOLE, consoleOk ? ok() : unavailable(FvCapability.REASON_NO_CONSOLE,
                "只支持 docker / docker-compose 部署：命令需写入容器主进程 stdin"));
        caps.put(FvCapability.PLAYER_COUNT, httpOk
                ? ok()
                : unavailable(FvCapability.REASON_SERVER_DOWN, "在线人数来自 /dynamic.json 的 clients 字段"));
        caps.put(FvCapability.PLAYER_LIST, bridgeReady
                ? ok()
                : unavailable(FvCapability.REASON_NEED_BRIDGE, FvCapability.REASON_NEED_BRIDGE_DETAIL));
        caps.put(FvCapability.KICK, bridgeReady
                ? ok()
                : unavailable(FvCapability.REASON_NEED_BRIDGE, FvCapability.REASON_NEED_BRIDGE_DETAIL));
        caps.put(FvCapability.BAN, bridgeReady
                ? ok()
                : unavailable(FvCapability.REASON_NEED_BRIDGE, FvCapability.REASON_NEED_BRIDGE_DETAIL));
        caps.put(FvCapability.RESOURCE_LIST, httpOk
                ? ok()
                : unavailable(FvCapability.REASON_INFO_UNREACHABLE, "已启动资源列表来自 /info.json 的 resources[]"));
        caps.put(FvCapability.RESOURCE_CONTROL, consoleOk
                ? ok()
                : unavailable(FvCapability.REASON_NO_CONSOLE, "资源启停靠控制台命令 start/stop/restart/ensure"));
        caps.put(FvCapability.SERVER_CFG, ok());
        caps.put(FvCapability.LOGS, ok());
        return caps;
    }

    /**
     * 在线玩家视图（一期）。
     * <p>
     * 只返回"人数"这一可信信息与<b>显式的降级说明</b>；{@code players} 恒为空列表 ——
     * 绝不把 {@code /players.json} 的脱敏假数据当名单返回。
     *
     * @param instanceId 实例 ID
     * @return 含 degraded=true 的说明性结果
     */
    public PlayerListView listPlayers(long instanceId) {
        Integer count = null;
        Integer maxCount = null;
        String hostname = null;
        String error = null;
        try {
            FvInfoParser.DynamicInfo dynamic = infoClient.fetchDynamic(instanceId);
            if (dynamic != null) {
                count = dynamic.clients();
                maxCount = dynamic.maxClients();
                hostname = dynamic.hostname();
            } else {
                error = FvCapability.REASON_SERVER_DOWN;
            }
        } catch (RuntimeException e) {
            error = e.getMessage();
        }
        boolean bridgeReady = isBridgeConfigured(instanceId);
        return new PlayerListView(
                count,
                maxCount,
                hostname,
                List.of(),
                !bridgeReady,
                bridgeReady ? null : FvCapability.REASON_NEED_BRIDGE,
                bridgeReady ? null : FvCapability.REASON_NEED_BRIDGE_DETAIL,
                error,
                "count-only",
                bridgeReady);
    }

    /**
     * 读取 bridge 通道的在线玩家（<b>二期实现</b>）。
     * <p>
     * 二期契约：{@code GET {bridgeBaseUrl}/gpm_bridge/players}，
     * 头部 {@code X-GPM-Token: <sharedSecret>}，
     * 响应 {@code [{src:number, name:string, ping:number, identifiers:string[]}]}。
     *
     * @param instanceId 实例 ID
     * @return 玩家列表
     * @throws CapabilityUnavailableException 一期恒抛
     */
    public List<BridgePlayer> fetchBridgePlayers(long instanceId) {
        throw unavailable(instanceId, FvCapability.PLAYER_LIST);
    }

    /**
     * 踢人（<b>二期实现</b>）。
     *
     * @param instanceId 实例 ID
     * @param playerRef  玩家引用（bridge 的 src 或 license 标识符）
     * @param reason     原因
     * @throws CapabilityUnavailableException 一期恒抛
     */
    public void kick(long instanceId, String playerRef, String reason) {
        throw unavailable(instanceId, FvCapability.KICK);
    }

    /**
     * 封禁（<b>二期实现</b>）。
     *
     * @param instanceId  实例 ID
     * @param identifier  玩家标识符（license:...）
     * @param minutes     时长（分钟，0 = 永久）
     * @param reason      原因
     * @throws CapabilityUnavailableException 一期恒抛
     */
    public void ban(long instanceId, String identifier, long minutes, String reason) {
        throw unavailable(instanceId, FvCapability.BAN);
    }

    /**
     * bridge 配置是否已就绪（密钥已保存 + 已启用）。一期恒为 false（没有开关把它打开）。
     *
     * @param instanceId 实例 ID
     * @return 就绪返回 true
     */
    public boolean isBridgeConfigured(long instanceId) {
        try {
            Optional<FvBridgeConfig> config = extensionClient.get(FvBridgeConfig.class, configName(instanceId));
            return config.map(FvBridgeConfig::getSpec)
                    .map(FvSpecs.BridgeConfig::getEnabled)
                    .map(Boolean::booleanValue)
                    .orElse(false)
                    && config.map(FvBridgeConfig::getSpec)
                    .map(FvSpecs.BridgeConfig::getSharedSecret)
                    .filter(s -> !s.isBlank())
                    .isPresent();
        } catch (RuntimeException e) {
            log.debug("[FiveM] 读取 bridge 配置失败: instanceId={}, error={}", instanceId, e.getMessage());
            return false;
        }
    }

    /**
     * bridge 状态（设置页展示用）。
     *
     * @param instanceId 实例 ID
     * @return 状态视图（<b>不回传密钥</b>）
     */
    public BridgeStatus bridgeStatus(long instanceId) {
        FvInstanceContext.Context ctx = instanceContext.resolve(instanceId);
        FvSpecs.BridgeConfig spec = extensionClient.get(FvBridgeConfig.class, configName(instanceId))
                .map(FvBridgeConfig::getSpec)
                .orElse(null);
        boolean hasToken = spec != null && spec.getSharedSecret() != null && !spec.getSharedSecret().isBlank();
        String baseUrl = spec != null && spec.getBridgeBaseUrl() != null && !spec.getBridgeBaseUrl().isBlank()
                ? spec.getBridgeBaseUrl()
                : ctx.gameHttpBaseUrl();
        return new BridgeStatus(
                ctx.instanceId(),
                FivemConstants.BRIDGE_RESOURCE_NAME,
                spec != null && Boolean.TRUE.equals(spec.getEnabled()),
                hasToken,
                baseUrl,
                FivemConstants.BRIDGE_TOKEN_CONVAR,
                FvCapability.REASON_NEED_BRIDGE,
                FvCapability.REASON_NEED_BRIDGE_DETAIL);
    }

    /**
     * 保存 bridge 配置（<b>二期能力，一期只允许保存密钥，不允许启用</b>）。
     * <p>
     * 一期 {@code enabled} 恒被强制为 false：bridge resource 尚未交付，提前启用只会让前端
     * 出现必然失败的按钮。密钥保存后仍需用户在 server.cfg 里显式加
     * {@code set gpm_bridge_token "..."}（<b>绝不能用 setr</b>）。
     *
     * @param instanceId  实例 ID
     * @param sharedSecret 共享密钥（空表示保持原值）
     * @param baseUrl      bridge 地址覆盖（可空）
     * @param convarName   写入 server.cfg 的变量名（可空，默认 gpm_bridge_token）
     * @return 保存后的状态（不回传密钥）
     */
    public BridgeStatus saveBridgeConfig(long instanceId, String sharedSecret, String baseUrl,
                                         String convarName) {
        String name = configName(instanceId);
        FvBridgeConfig existing = extensionClient.get(FvBridgeConfig.class, name).orElse(null);
        FvSpecs.BridgeConfig spec = existing != null && existing.getSpec() != null
                ? existing.getSpec() : FvSpecs.BridgeConfig.builder().instanceId(instanceId).build();
        if (sharedSecret != null && !sharedSecret.isBlank()) {
            if (sharedSecret.length() < 16) {
                throw new IllegalArgumentException("bridge 共享密钥至少 16 位（暴露在公网游戏端口，弱密钥等同开放控制台）");
            }
            spec.setSharedSecret(sharedSecret.trim());
        }
        if (baseUrl != null) {
            spec.setBridgeBaseUrl(baseUrl.trim());
        }
        spec.setConvarName(convarName == null || convarName.isBlank()
                ? FivemConstants.BRIDGE_TOKEN_CONVAR : convarName.trim());
        // 一期强制关闭：bridge resource 未交付
        spec.setEnabled(false);
        spec.setInstanceId(instanceId);
        spec.setUpdatedAt(System.currentTimeMillis());

        if (existing != null) {
            existing.setSpec(spec);
            extensionClient.update(existing);
        } else {
            FvBridgeConfig config = new FvBridgeConfig();
            config.setName(name);
            config.setStatus("ACTIVE");
            config.setSpec(spec);
            extensionClient.create(config);
        }
        log.info("[FiveM] bridge 配置已保存（一期不启用）: instanceId={}, hasToken={}",
                instanceId, spec.getSharedSecret() != null && !spec.getSharedSecret().isBlank());
        return bridgeStatus(instanceId);
    }

    /** 配置资源 name 约定（契约 §4：{instanceId}-{业务ID} 的变体，与 7dtd 先例一致） */
    public static String configName(long instanceId) {
        return "instance-" + instanceId;
    }

    private CapabilityUnavailableException unavailable(long instanceId, String capability) {
        boolean bridgeReady = isBridgeConfigured(instanceId);
        String reason = bridgeReady
                ? "能力 " + capability + " 尚未实现（bridge 通道为二期交付）"
                : FvCapability.REASON_NEED_BRIDGE;
        return new CapabilityUnavailableException(capability, reason);
    }

    private static Map<String, Object> ok() {
        Map<String, Object> cap = new LinkedHashMap<>();
        cap.put("available", true);
        cap.put("reason", null);
        cap.put("detail", null);
        return cap;
    }

    private static Map<String, Object> unavailable(String reason, String detail) {
        Map<String, Object> cap = new LinkedHashMap<>();
        cap.put("available", false);
        cap.put("reason", reason);
        cap.put("detail", detail);
        return cap;
    }

    /**
     * 在线玩家视图。
     *
     * @param onlineCount  在线人数（/dynamic.json 的 clients，不可知为 null）
     * @param maxCount     人数上限
     * @param hostname     服务器名
     * @param players      玩家明细（一期恒为空 —— 不做假数据）
     * @param degraded     是否处于降级状态
     * @param degradedReason 降级原因（UI 横幅文案）
     * @param degradedDetail 降级详情（UI tooltip）
     * @param error        数据端点不可达时的错误说明
     * @param source       数据来源标识
     * @param bridgeReady  bridge 通道是否就绪
     */
    public record PlayerListView(Integer onlineCount, Integer maxCount, String hostname,
                                 List<BridgePlayer> players, boolean degraded,
                                 String degradedReason, String degradedDetail, String error,
                                 String source, boolean bridgeReady) {
    }

    /**
     * bridge 玩家条目（二期契约形状，一期只用于类型占位）。
     *
     * @param src         服务器内玩家 id（GetPlayers() 的字符串索引）
     * @param name        玩家名
     * @param ping        延迟
     * @param identifiers 标识符列表（license: / discord: / steam: / fivem: ...）
     */
    public record BridgePlayer(String src, String name, Integer ping, List<String> identifiers) {
    }

    /**
     * bridge 状态视图（密钥不回传）。
     *
     * @param instanceId   实例 ID
     * @param resourceName bridge 资源名
     * @param enabled      是否启用（一期恒 false）
     * @param hasToken     是否已保存密钥
     * @param baseUrl      bridge 访问地址
     * @param convarName   写入 server.cfg 的变量名
     * @param reason       未就绪原因
     * @param detail       未就绪详情
     */
    public record BridgeStatus(long instanceId, String resourceName, boolean enabled, boolean hasToken,
                               String baseUrl, String convarName, String reason, String detail) {
    }

    /**
     * 能力不可用异常：Controller 统一翻译成"降级"响应（HTTP 200 + Result.fail(50101, 原因)），
     * 前端据此禁用按钮并展示原因，而不是当成功处理。
     */
    public static class CapabilityUnavailableException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        /** 业务错误码：能力未就绪（需 bridge 资源） */
        public static final int CODE = 50101;

        private final String capability;

        public CapabilityUnavailableException(String capability, String reason) {
            super(reason);
            this.capability = capability;
        }

        public String getCapability() {
            return capability == null ? null : capability.toLowerCase(Locale.ROOT);
        }
    }
}
