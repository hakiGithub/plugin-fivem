package com.gameplatform.plugin.fivem.service;

import com.gameplatform.plugin.fivem.FivemConstants;
import com.gameplatform.plugin.service.InstanceFileService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * server.cfg 结构化读写服务（经宿主 {@link InstanceFileService} 文件层）。
 * <p>
 * 契约要求（票 FV-1）：{@code set} / {@code setr} / {@code sets} 三种前缀语义不同，必须结构化编辑；
 * 敏感项 {@code sv_licenseKey}、{@code rcon_password}、{@code sv_tebexSecret} <b>只显示前后各 6 字符</b>，
 * 日志里打码。
 * <p>
 * 三个前缀（调研 01-fivem §3 / §4.4）：
 * <ul>
 *   <li>{@code set} 服务端专属 —— 敏感项必须用这个</li>
 *   <li>{@code setr} <b>复制到所有客户端</b> —— 用在这里等于把密钥发给每个玩家（F8 可读）</li>
 *   <li>{@code sets} 复制到服务端脚本运行时</li>
 * </ul>
 * 写回策略：<b>整文件重写但保持原有行序与注释</b>，同名变量若有多行则只改第一处、其余保留原样
 * （FXServer 后写覆盖前写，因此同时把重复项标出来提示用户）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FvServerConfigService {

    /** 敏感项绝不允许使用的前缀 */
    private static final String LEAKY_PREFIX = "setr";

    /** 显式标记为需重启生效的 convar（server.cfg 整体只在启动期被 exec） */
    private static final Set<String> RESTART_REQUIRED = Set.of(
            "sv_licensekey", "sv_maxclients", "sv_endpointprivacypolicy", "sv_master1",
            "rcon_password", "sv_lan", "sv_scriptHookAllowed", "endpoint_add_tcp",
            "endpoint_add_udp", "onesync", "sv_enforcegamebuild", "sv_purelevel",
            "sv_tebexsecret", "sv_hostname", "gamename", "steam_webapikey", "sv_steamapikey");

    /** 默认展示的常用 convar（server.cfg 里没有时也给个空位让用户填） */
    private static final List<String> COMMON_CONVARS = List.of(
            "sv_hostname", "sv_maxclients", "sv_endpointprivacypolicy",
            "sv_licenseKey", "sv_scriptHookAllowed", "onesync");

    private final InstanceFileService instanceFileService;
    private final FvInstanceContext instanceContext;

    /**
     * 读取 server.cfg 原文。
     *
     * @param instanceId 实例 ID
     * @return 原文；文件不存在时返回 null
     */
    public String readRaw(long instanceId) {
        try {
            return instanceFileService.readTextFile(instanceId, FivemConstants.SERVER_CFG_PATH);
        } catch (RuntimeException e) {
            log.warn("[FiveM] 读取 server.cfg 失败: instanceId={}, error={}", instanceId, e.getMessage());
            return null;
        }
    }

    /**
     * 结构化读取 server.cfg：所有赋值项（含脱敏标志）、指令行、敏感项误用 setr 的告警。
     *
     * @param instanceId 实例 ID
     * @return 结构视图
     */
    public SettingsView load(long instanceId) {
        String raw = readRaw(instanceId);
        if (raw == null) {
            return new SettingsView(false, List.of(), List.of(), List.of(), List.of(),
                    "server.cfg 不存在或不可读（预期路径 " + FivemConstants.SERVER_CFG_PATH + "）");
        }
        List<FvServerCfg.Line> lines = FvServerCfg.parseLines(raw);
        Map<String, ConvarView> convars = new LinkedHashMap<>();
        List<String> commands = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<String> duplicates = new ArrayList<>();

        for (FvServerCfg.Line line : lines) {
            if (line.kind() == FvServerCfg.LineKind.ASSIGN) {
                boolean sensitive = line.isSensitive();
                String shownValue = sensitive ? FvServerCfg.mask(line.value()) : line.value();
                if (convars.containsKey(line.name().toLowerCase(Locale.ROOT))) {
                    duplicates.add(line.name());
                } else {
                    convars.put(line.name().toLowerCase(Locale.ROOT),
                            new ConvarView(line.name(), line.prefix(), shownValue, sensitive,
                                    isRestartRequired(line.name()), line.leaksToClient()));
                }
                if (sensitive && line.leaksToClient()) {
                    warnings.add("安全风险：" + line.name() + " 使用了 setr，会把凭据复制到所有客户端（玩家按 F8 可读）。"
                            + "请改为 set。");
                }
            } else if (line.kind() == FvServerCfg.LineKind.COMMAND) {
                commands.add(line.raw().trim());
            }
        }
        if (!duplicates.isEmpty()) {
            warnings.add("存在重复赋值（后写覆盖前写，列表只展示第一处）: " + String.join(", ", duplicates));
        }
        return new SettingsView(true, new ArrayList<>(convars.values()), commands,
                COMMON_CONVARS, warnings, null);
    }

    /**
     * 修改单个 convar 的值并写回 server.cfg。
     * <p>
     * 安全规则：
     * <ul>
     *   <li>敏感项强制前缀为 {@code set}（传 setr 直接拒绝，避免一次网络请求就泄露全部凭据）</li>
     *   <li>值里出现换行/控制字符直接拒绝（server.cfg 一行一条指令，换行等于注入任意指令）</li>
     *   <li>日志里只记录脱敏后的值</li>
     * </ul>
     *
     * @param instanceId 实例 ID
     * @param name       变量名
     * @param value      新值（敏感项需传完整明文）
     * @param prefix     期望前缀（set/setr/sets），为空时沿用原行前缀或默认 set
     * @return 操作结果说明
     */
    public String update(long instanceId, String name, String value, String prefix) {
        validateName(name);
        validateValue(value);
        String effectivePrefix = normalizePrefix(prefix, name);

        String raw = readRaw(instanceId);
        if (raw == null) {
            throw new IllegalStateException("server.cfg 不存在或不可读，无法修改：" + name);
        }

        List<String> out = new ArrayList<>();
        boolean replaced = false;
        for (String lineText : raw.split("\\r?\\n", -1)) {
            FvServerCfg.Line line = FvServerCfg.parseLine(lineText);
            if (!replaced && line.kind() == FvServerCfg.LineKind.ASSIGN
                    && line.name().equalsIgnoreCase(name)) {
                out.add(effectivePrefix + " " + line.name() + " " + quote(value));
                replaced = true;
            } else {
                out.add(lineText);
            }
        }
        if (!replaced) {
            // 不存在则追加到末尾（保持文件末尾换行语义）
            if (!out.isEmpty() && out.get(out.size() - 1).isBlank()) {
                out.add(out.size() - 1, effectivePrefix + " " + name + " " + quote(value));
            } else {
                out.add(effectivePrefix + " " + name + " " + quote(value));
                out.add("");
            }
        }

        String content = String.join("\n", out);
        instanceFileService.writeTextFile(instanceId, FivemConstants.SERVER_CFG_PATH, content);
        String shown = FvServerCfg.isSensitiveName(name) ? FvServerCfg.mask(value) : value;
        log.info("[FiveM] server.cfg 已更新: instanceId={}, {} {} {}",
                instanceId, effectivePrefix, name, shown);
        return effectivePrefix + " " + name + " = " + shown
                + (isRestartRequired(name) ? "（需重启实例生效）" : "");
    }

    /**
     * 保存整段原文（专家模式）。只做最小校验：必须包含敏感项的安全约束。
     *
     * @param instanceId 实例 ID
     * @param content    新的 server.cfg 全文
     */
    public void saveRaw(long instanceId, String content) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("server.cfg 内容不能为空");
        }
        List<String> dangers = checkRawContent(content);
        if (!dangers.isEmpty()) {
            throw new IllegalArgumentException(String.join("；", dangers));
        }
        instanceFileService.writeTextFile(instanceId, FivemConstants.SERVER_CFG_PATH, content);
        log.info("[FiveM] server.cfg 原文已保存: instanceId={}, length={}", instanceId, content.length());
    }

    /**
     * 静态校验 server.cfg 全文中敏感项是否误用 setr。
     *
     * @param content 全文
     * @return 危险项描述；空列表表示通过
     */
    public static List<String> checkRawContent(String content) {
        List<String> dangers = new ArrayList<>();
        for (FvServerCfg.Line line : FvServerCfg.parseLines(content)) {
            if (line.isSensitive() && line.leaksToClient()) {
                dangers.add("安全风险：" + line.name() + " 不允许使用 setr（会把凭据复制到所有客户端），请改用 set");
            }
        }
        return dangers;
    }

    /**
     * 从 server.cfg 提取已知敏感值（供控制台输出打码兜底）。
     *
     * @param instanceId 实例 ID
     * @return 变量名 → 明文值
     */
    public Map<String, String> collectSecrets(long instanceId) {
        String raw = readRaw(instanceId);
        Map<String, String> secrets = new LinkedHashMap<>();
        for (FvServerCfg.Line line : FvServerCfg.parseLines(raw)) {
            if (line.isSensitive()) {
                secrets.put(line.name(), line.value());
            }
        }
        return secrets;
    }

    /** 该 convar 是否需要重启生效（server.cfg 只在启动期 exec） */
    public static boolean isRestartRequired(String name) {
        return name != null && RESTART_REQUIRED.contains(name.trim().toLowerCase(Locale.ROOT));
    }

    private static String normalizePrefix(String prefix, String name) {
        boolean sensitive = FvServerCfg.isSensitiveName(name);
        if (prefix == null || prefix.isBlank()) {
            return "set";
        }
        String normalized = prefix.trim().toLowerCase(Locale.ROOT);
        if (!FvServerCfg.isSetPrefix(normalized)) {
            throw new IllegalArgumentException("前缀只能是 set / setr / sets");
        }
        if (sensitive && LEAKY_PREFIX.equals(normalized)) {
            throw new IllegalArgumentException(
                    name + " 是敏感项，不允许使用 setr（setr 会把值复制到所有客户端），请使用 set");
        }
        return normalized;
    }

    private static void validateName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("变量名不能为空");
        }
        if (!name.matches("[A-Za-z][A-Za-z0-9_\\-]{0,63}")) {
            throw new IllegalArgumentException("变量名非法: " + name);
        }
    }

    private static void validateValue(String value) {
        if (value == null) {
            throw new IllegalArgumentException("变量值不能为空（如需清空请显式传空字符串）");
        }
        if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("变量值不能包含换行（server.cfg 一行一条指令，换行等于注入）");
        }
        for (char c : value.toCharArray()) {
            if (c < 0x20 || c == 0x7F) {
                throw new IllegalArgumentException("变量值不能包含控制字符");
            }
        }
    }

    /** 值加双引号；值内的双引号直接拒绝（避免破坏引号配对） */
    private static String quote(String value) {
        if (value.indexOf('"') >= 0) {
            throw new IllegalArgumentException("变量值不能包含双引号");
        }
        return "\"" + value + "\"";
    }

    /**
     * server.cfg 结构视图。
     *
     * @param exists       文件是否存在
     * @param convars      赋值项（值已脱敏）
     * @param commands     指令行原文
     * @param recommended  推荐补齐的常用 convar
     * @param warnings     安全/一致性告警
     * @param message      不可读时的说明
     */
    public record SettingsView(boolean exists, List<ConvarView> convars, List<String> commands,
                               List<String> recommended, List<String> warnings, String message) {
    }

    /**
     * 单个 convar 视图。
     *
     * @param name            变量名（原始大小写）
     * @param prefix          set / setr / sets
     * @param value           值（敏感项已脱敏）
     * @param sensitive       是否敏感项
     * @param restartRequired 是否需重启生效
     * @param leaksToClient   是否会把值复制到客户端（setr）
     */
    public record ConvarView(String name, String prefix, String value, boolean sensitive,
                             boolean restartRequired, boolean leaksToClient) {
    }
}
