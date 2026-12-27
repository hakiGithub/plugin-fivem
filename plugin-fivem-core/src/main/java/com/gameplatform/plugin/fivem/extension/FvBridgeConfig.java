package com.gameplatform.plugin.fivem.extension;

import com.gameplatform.api.extension.AbstractExtension;
import com.gameplatform.plugin.extension.ExtensionModel;
import com.gameplatform.plugin.extension.Strategy;
import com.gameplatform.plugin.fivem.extension.spec.FvSpecs;

/**
 * GPM Bridge 资源配置资源（契约 §4，二期能力预留）。
 * <p>
 * name 约定 {@code instance-{instanceId}}。一期只读不写、只保存密钥不调用；
 * 存储策略 SHARED 与 7dtd 的 SdtdConnectionConfig 先例一致（小数据量、按 group_name 隔离）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@ExtensionModel(strategy = Strategy.SHARED)
public class FvBridgeConfig extends AbstractExtension<FvSpecs.BridgeConfig> {
}
