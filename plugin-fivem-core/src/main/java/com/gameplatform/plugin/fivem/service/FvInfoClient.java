package com.gameplatform.plugin.fivem.service;

import com.gameplatform.plugin.fivem.FivemConstants;
import com.gameplatform.plugin.service.InstanceQueryService;
import com.gameplatform.plugin.service.SshTunnelService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * FXServer 公开 HTTP 端点只读客户端（一期主力数据面）。
 * <p>
 * 通道选择依据（调研 01-fivem §2.2 / §2.6）：
 * <ul>
 *   <li>{@code /dynamic.json} 免鉴权、无源码限流 → 在线人数，{@link com.gameplatform.plugin.extension.InstanceInfoProvider} 就用它</li>
 *   <li>{@code /info.json} 免鉴权但有限流（4.0 req/s burst 10）→ 服务器名、版本、已启动资源列表，做 5s 缓存</li>
 *   <li><b>不用 {@code /players.json}</b>：{@code sv_playersToken} 引入后，无 token 时返回脱敏假数据
 *       （{@code name:"Player"}、{@code identifiers:[]}），踢人/封禁所需的 identifiers 拿不到</li>
 * </ul>
 * 走宿主 {@link SshTunnelService} 隧道（与 7dtd 一致）：端口绑定在主机回环上，
 * 且 {@code sv_requestParanoia} 会拦截带 {@code Upgrade-Insecure-Requests} 头的浏览器请求，
 * 由后端发请求可彻底规避。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FvInfoClient implements DisposableBean {

    private static final Duration HTTP_TIMEOUT = Duration.ofMillis(FivemConstants.HTTP_TIMEOUT_MS);

    private final FvInstanceContext instanceContext;
    private final InstanceQueryService instanceQueryService;
    private final SshTunnelService sshTunnelService;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(HTTP_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    /** 隧道句柄缓存：key = hostId:port（宿主机隧道为共享能力，重复 open 会叠加引用计数） */
    private final Map<String, SshTunnelService.TunnelHandle> tunnels = new ConcurrentHashMap<>();

    /** /info.json 缓存：key = instanceId，value = [epochMillis, 解析结果]（规避限流） */
    private final Map<Long, CachedInfo> infoCache = new ConcurrentHashMap<>();

    /**
     * 读取 /dynamic.json。
     *
     * @return 解析结果；服务器不可达或返回非 JSON 对象时返回 null（调用方降级）
     */
    public FvInfoParser.DynamicInfo fetchDynamic(long instanceId) {
        String body = get(instanceId, "/dynamic.json");
        FvInfoParser.DynamicInfo info = FvInfoParser.parseDynamic(body);
        if (info == null) {
            log.debug("dynamic.json 解析失败或不可达: instanceId={}, body={}", instanceId, abbreviate(body));
        }
        return info;
    }

    /**
     * 读取 /info.json（带 5s 缓存；/info.json 有速率限制，绝不能每次页面刷新都打）。
     *
     * @return 解析结果；不可达时返回 null
     */
    public FvInfoParser.InfoJson fetchInfo(long instanceId) {
        CachedInfo cached = infoCache.get(instanceId);
        long now = System.currentTimeMillis();
        if (cached != null && now - cached.at() < FivemConstants.INFO_JSON_CACHE_MS) {
            return cached.value();
        }
        FvInfoParser.InfoJson info = FvInfoParser.parseInfo(get(instanceId, "/info.json"));
        if (info != null) {
            infoCache.put(instanceId, new CachedInfo(now, info));
        }
        return info;
    }

    /**
     * 轻量连通性探测：只打 /dynamic.json。
     *
     * @return 可达且返回合法 JSON 对象时为 true
     */
    public boolean probe(long instanceId) {
        return fetchDynamic(instanceId) != null;
    }

    /** 清空缓存（实例配置变更/更新后调用） */
    public void invalidate(long instanceId) {
        infoCache.remove(instanceId);
    }

    /**
     * 实例的游戏 HTTP 端口：优先取实例 portConfig.game，其次 FXServer 默认 30120。
     */
    public int resolveGamePort(long instanceId) {
        return instanceContext.resolve(instanceId).gamePort();
    }

    private String get(long instanceId, String path) {
        FvInstanceContext.Context ctx = instanceContext.resolve(instanceId);
        if (ctx.hostId() == null) {
            throw new IllegalArgumentException("实例缺少主机信息，无法建立隧道");
        }
        int port = ctx.gamePort();
        SshTunnelService.TunnelHandle handle = tunnelFor(ctx.hostId(), port);
        String url = "http://127.0.0.1:" + handle.localPort() + path;
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(HTTP_TIMEOUT)
                    // 不带 Upgrade-Insecure-Requests，规避 sv_requestParanoia 的浏览器拦截
                    .header("Accept", "application/json")
                    .header("User-Agent", "GamePlatform-FiveM-Plugin")
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.debug("FXServer HTTP 非 2xx: {} -> {}", path, response.statusCode());
                return null;
            }
            return response.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            log.debug("FXServer HTTP 调用失败 ({}): {}", path, e.getMessage());
            return null;
        }
    }

    private SshTunnelService.TunnelHandle tunnelFor(Long hostId, int port) {
        String key = hostId + ":" + port;
        return tunnels.computeIfAbsent(key, k -> {
            log.info("建立 FiveM HTTP 隧道: hostId={}, remotePort={}", hostId, port);
            return sshTunnelService.openByHost(hostId, FivemConstants.TUNNEL_REMOTE_HOST, port);
        });
    }

    private static String abbreviate(String body) {
        if (body == null) {
            return "null";
        }
        return body.length() <= 80 ? body : body.substring(0, 80) + "...";
    }

    @Override
    public void destroy() {
        tunnels.values().forEach(sshTunnelService::close);
        tunnels.clear();
        infoCache.clear();
    }

    private record CachedInfo(long at, FvInfoParser.InfoJson value) {
    }
}
