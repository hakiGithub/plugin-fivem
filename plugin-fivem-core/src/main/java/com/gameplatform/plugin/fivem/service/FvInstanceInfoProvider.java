package com.gameplatform.plugin.fivem.service;

import com.gameplatform.plugin.extension.InstanceDynamicInfo;
import com.gameplatform.plugin.extension.InstanceInfoProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 实例动态信息提供者（ADR-0017）：在线人数来自 FXServer 的 {@code /dynamic.json}。
 * <p>
 * 通道依据（调研 01-fivem §2.2 / §3）：{@code /dynamic.json} 免鉴权、源码未加限流，
 * 返回 {@code {hostname, gametype, mapname, clients, iv, sv_maxclients}}，{@code clients} 即在线人数。
 * 这是 FiveM 上<b>唯一</b>能零侵入拿到的可信动态数据 ——
 * {@code /players.json} 默认脱敏，不能用来数真实玩家。
 * <p>
 * 并发与缓存由主应用负责（TTL 默认 15s），这里只做单实例查询；
 * 查询失败返回 null，主应用降级为库中存量值。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FvInstanceInfoProvider implements InstanceInfoProvider {

    private final FvInfoClient infoClient;

    @Override
    public InstanceDynamicInfo getInstanceInfo(long instanceId) {
        try {
            FvInfoParser.DynamicInfo dynamic = infoClient.fetchDynamic(instanceId);
            if (dynamic == null || dynamic.clients() == null) {
                return null;
            }
            Map<String, Object> extras = new LinkedHashMap<>();
            extras.put("hostname", dynamic.hostname());
            extras.put("gametype", dynamic.gametype());
            extras.put("mapname", dynamic.mapname());
            extras.put("dataSource", "dynamic.json");
            // extras 仅透传给前端，主应用不解释（ADR-0017）
            return new InstanceDynamicInfo(dynamic.clients(), dynamic.maxClients(), extras);
        } catch (RuntimeException e) {
            log.debug("[FiveM] 动态信息查询失败: instanceId={}, error={}", instanceId, e.getMessage());
            return null;
        }
    }
}
