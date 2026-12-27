package com.gameplatform.plugin.fivem.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * server.cfg 词法/语义工具：行分类、敏感项识别与脱敏（纯函数，无 Spring 依赖）。
 * <p>
 * 事实依据（调研 01-fivem §3「读 / 编辑 server.cfg」、§4.4）：
 * <ul>
 *   <li>三种前缀语义不同：{@code set} 服务端专属；{@code setr} <b>会复制到所有客户端</b>
 *       （玩家按 F8 就能读到）；{@code sets} 复制到服务端脚本运行时</li>
 *   <li>敏感项 {@code sv_licenseKey}、{@code rcon_password}、{@code sv_tebexSecret}
 *       必须走 {@code set}，绝不能走 {@code setr}</li>
 *   <li>同一份 server.cfg 里常见重复行（后写覆盖前写），编辑时必须整体感知</li>
 * </ul>
 * 本类只做无状态判断，真正的读写由 {@link FvServerConfigService} 负责。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class FvServerCfg {

    private FvServerCfg() {
    }

    /** 脱敏保留的前后缀长度（契约要求：前后各 6 字符） */
    public static final int MASK_KEEP = 6;

    /** 敏感变量名（小写比对） */
    public static final Set<String> SENSITIVE_NAMES = Set.of(
            "sv_licenseKey".toLowerCase(Locale.ROOT),
            "rcon_password".toLowerCase(Locale.ROOT),
            "sv_tebexSecret".toLowerCase(Locale.ROOT),
            // 同类敏感项：txAdmin 内部 Lua 通信令牌（调研 §4.4 同类清单）
            "txadmin-luacomtoken".toLowerCase(Locale.ROOT),
            // 已废弃但仍可能存在于老配置里的 Steam WebAPI Key
            "steam_webapikey".toLowerCase(Locale.ROOT),
            "sv_steamapikey".toLowerCase(Locale.ROOT),
            // GPM Bridge 共享密钥（本插件自建，必须同样脱敏）
            "gpm_bridge_token".toLowerCase(Locale.ROOT)
    );

    /** 允许的赋值前缀 */
    public static final Set<String> SET_PREFIXES = Set.of("set", "setr", "sets");

    /** 行类型 */
    public enum LineKind {
        /** 空行或纯注释 */
        BLANK,
        /** 赋值行：set/setr/sets NAME VALUE */
        ASSIGN,
        /** 普通控制台指令行：ensure xxx / add_ace ... / exec xxx */
        COMMAND
    }

    /**
     * 解析后的一行 server.cfg。
     *
     * @param raw    原始文本（不含换行符）
     * @param kind   行类型
     * @param prefix 赋值前缀（set/setr/sets），非赋值行为 null
     * @param name   变量名，非赋值行为 null
     * @param value  变量值（已去引号），非赋值行为 null
     */
    public record Line(String raw, LineKind kind, String prefix, String name, String value) {

        public boolean isSensitive() {
            return kind == LineKind.ASSIGN && isSensitiveName(name);
        }

        /**
         * 该行是否会把值复制到客户端（setr），对敏感项即数据泄露。
         */
        public boolean leaksToClient() {
            return kind == LineKind.ASSIGN && "setr".equalsIgnoreCase(prefix);
        }
    }

    /** 变量名是否敏感（大小写不敏感，undefined/null 返回 false） */
    public static boolean isSensitiveName(String name) {
        return name != null && SENSITIVE_NAMES.contains(name.trim().toLowerCase(Locale.ROOT));
    }

    /** 是否为允许的赋值前缀（大小写不敏感） */
    public static boolean isSetPrefix(String token) {
        return token != null && SET_PREFIXES.contains(token.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * 按行解析 server.cfg 文本。<b>永不抛异常</b>，解析不了的行一律归为 COMMAND。
     */
    public static List<Line> parseLines(String content) {
        List<Line> lines = new ArrayList<>();
        if (content == null || content.isEmpty()) {
            return lines;
        }
        for (String raw : content.split("\\r?\\n", -1)) {
            lines.add(parseLine(raw));
        }
        return lines;
    }

    /** 解析单行 */
    public static Line parseLine(String raw) {
        if (raw == null) {
            return new Line("", LineKind.BLANK, null, null, null);
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("//")) {
            return new Line(raw, LineKind.BLANK, null, null, null);
        }
        String[] parts = trimmed.split("\\s+", 3);
        if (parts.length >= 2 && isSetPrefix(parts[0])) {
            String value = parts.length == 3 ? unquote(parts[2]) : "";
            return new Line(raw, LineKind.ASSIGN,
                    parts[0].toLowerCase(Locale.ROOT), parts[1], value);
        }
        return new Line(raw, LineKind.COMMAND, null, null, null);
    }

    /** 去掉值两侧的成对引号 */
    public static String unquote(String value) {
        if (value == null || value.length() < 2) {
            return value == null ? "" : value.trim();
        }
        String v = value.trim();
        if (v.length() >= 2
                && ((v.startsWith("\"") && v.endsWith("\""))
                || (v.startsWith("'") && v.endsWith("'")))) {
            return v.substring(1, v.length() - 1);
        }
        return v;
    }

    /**
     * 敏感值脱敏：保留前后各 6 字符，中间用 {@code *} 替代。
     * <ul>
     *   <li>空/短值（长度 ≤ 12）整体替换为等长掩码，避免前后缀拼出完整原值</li>
     *   <li>null / 空串返回空串，不泄露长度以外信息</li>
     * </ul>
     *
     * @param value 原始值
     * @return 脱敏后的展示值
     */
    public static String mask(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        if (value.length() <= MASK_KEEP * 2) {
            return "*".repeat(value.length());
        }
        return value.substring(0, MASK_KEEP)
                + "*".repeat(Math.min(value.length() - MASK_KEEP * 2, 8))
                + value.substring(value.length() - MASK_KEEP);
    }

    /**
     * 按变量名判断是否需要打码，敏感项返回脱敏值，其余原样返回。
     * 用于所有对外输出与日志的兜底。
     */
    public static String maskIfSensitive(String name, String value) {
        return isSensitiveName(name) ? mask(value) : value;
    }
}
