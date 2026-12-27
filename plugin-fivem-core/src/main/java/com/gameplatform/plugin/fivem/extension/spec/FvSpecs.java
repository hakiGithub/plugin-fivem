package com.gameplatform.plugin.fivem.extension.spec;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * FiveM 扩展资源 Spec 集合
 * <p>
 * 业务数据以静态嵌套类集中声明，经 Jackson 序列化进扩展资源的 spec 列（契约 §4）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class FvSpecs {

    private FvSpecs() {
    }

    /**
     * GPM Bridge 资源配置（二期能力预留）。
     * <p>
     * bridge 是自建 Lua resource，经 {@code SetHttpHandler} 在游戏端口暴露结构化 REST
     * （命令执行、踢人、封禁、在线玩家 identifiers、日志尾部）。一期不安装、不调用，
     * 本资源仅承载共享密钥，供二期直连使用。
     * <p>
     * 安全约定（调研 01-fivem §2.4 安全红线）：
     * <ul>
     *   <li>密钥必须以 {@code set gpm_bridge_token "xxx"} 写入 server.cfg，
     *       <b>绝不能用 setr</b>（setr 会复制到所有客户端，玩家按 F8 即可读到）</li>
     *   <li>桥接端点暴露在公网游戏端口且无 TLS，密钥即等同控制台权限</li>
     *   <li>本资源的密钥字段明文落库但 API 不回传（契约 §4 先例）</li>
     * </ul>
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class BridgeConfig {
        private Long instanceId;
        /** 共享密钥（API 不回传，仅回传 hasToken） */
        private String sharedSecret;
        /**
         * bridge 访问地址覆盖项；为空时按实例主机 IP + 游戏端口推导。
         * 形如 http://1.2.3.4:30120
         */
        private String bridgeBaseUrl;
        /** 是否启用 bridge 通道（二期能力，一期恒为 false） */
        private Boolean enabled;
        /** 写入 server.cfg 的变量名，默认 gpm_bridge_token */
        private String convarName;
        private Long updatedAt;
    }
}
