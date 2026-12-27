package com.gameplatform.plugin.fivem.service;

import com.gameplatform.plugin.service.InstanceQueryService;
import com.gameplatform.plugin.service.SshTunnelService;
import com.gameplatform.vo.InstanceVO;
import com.gameplatform.vo.HostVO;
import com.gameplatform.plugin.fivem.FivemConstants;
import com.gameplatform.plugin.service.HostQueryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 实例上下文解析：主机 / 容器 / 端口 / 游戏数据根目录。
 * <p>
 * 所有需要"实例 → 远端位置"的服务都从这里取，避免各服务各自推导出不一致的结果。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FvInstanceContext {

    private final InstanceQueryService instanceQueryService;
    private final HostQueryService hostQueryService;

    /**
     * 解析实例上下文。
     *
     * @param instanceId 实例 ID
     * @return 上下文
     * @throws IllegalArgumentException 实例不存在
     */
    public Context resolve(long instanceId) {
        InstanceVO vo = instanceQueryService.getInstanceById(instanceId);
        if (vo == null) {
            throw new IllegalArgumentException("实例不存在: " + instanceId);
        }
        HostVO host = vo.getHostId() == null ? null : hostQueryService.getHostById(vo.getHostId());
        String hostIp = host != null && host.getIp() != null && !host.getIp().isBlank()
                ? host.getIp()
                : vo.getHostIp();
        String containerId = runtimeString(vo, "containerId");
        String workDir = configString(vo, "containerWorkDir");
        if (workDir == null || workDir.isBlank()) {
            workDir = "/config";
        }
        int gamePort = resolveGamePort(vo);
        return new Context(instanceId, vo.getHostId(), hostIp, containerId, workDir,
                gamePort, vo.getDeployType(), vo.getRunStatus(), vo.getInstanceName());
    }

    /** 游戏 HTTP 端口：portConfig.game 优先，其次 FXServer 默认 30120 */
    private int resolveGamePort(InstanceVO vo) {
        Object port = vo.getPortConfig() == null ? null : vo.getPortConfig().get(FivemConstants.PORT_KEY_GAME);
        if (port instanceof Number n && n.intValue() > 0) {
            return n.intValue();
        }
        if (port instanceof String s && !s.isBlank()) {
            try {
                int parsed = Integer.parseInt(s.trim());
                if (parsed > 0) {
                    return parsed;
                }
            } catch (NumberFormatException ignored) {
                // 落到默认值
            }
        }
        return FivemConstants.DEFAULT_GAME_PORT;
    }

    private static String runtimeString(InstanceVO vo, String key) {
        Object value = vo.getRuntimeMetadata() == null ? null : vo.getRuntimeMetadata().get(key);
        return value == null ? null : String.valueOf(value);
    }

    private static String configString(InstanceVO vo, String key) {
        Object value = vo.getConfigInfo() == null ? null : vo.getConfigInfo().get(key);
        return value == null ? null : String.valueOf(value);
    }

    /**
     * 实例上下文快照。
     *
     * @param instanceId  实例 ID
     * @param hostId      主机 ID
     * @param hostIp      主机 IP（bridge 直连用，可能为 null）
     * @param containerId 容器 ID（docker 类部署才有）
     * @param workDir     容器内游戏数据根目录（= server-data，含 server.cfg 与 resources/）
     * @param gamePort    游戏 HTTP 端口
     * @param deployType  部署类型
     * @param runStatus   运行状态码
     * @param instanceName 实例名
     */
    public record Context(long instanceId, Long hostId, String hostIp, String containerId,
                          String workDir, int gamePort, String deployType, Integer runStatus,
                          String instanceName) {

        /** 是否 docker 类部署（控制台 stdin 通道可用） */
        public boolean isDocker() {
            return containerId != null && !containerId.isBlank();
        }

        /** 游戏 HTTP base url（bridge 直连与文档展示用） */
        public String gameHttpBaseUrl() {
            String ip = hostIp == null || hostIp.isBlank() ? "127.0.0.1" : hostIp;
            return "http://" + ip + ":" + gamePort;
        }
    }
}
