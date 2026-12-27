package com.gameplatform.plugin.fivem.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * FXServer 控制台命令的校验、参数脱敏与输出清洗（纯函数，无 Spring 依赖）。
 * <p>
 * <b>为什么必须校验</b>：控制台通道经 {@code docker exec -i ... cat > /proc/1/fd/0} 写主进程 stdin，
 * 一条命令即等同 {@code system.console} 最高权限（FXServer 的 RCON 处理器也是把命令
 * 塞到 {@code system.console} 主体下执行）。命令里出现换行就能一次下发多条，
 * 因此换行/控制字符一律拒绝；写 server.cfg 的敏感项在日志与历史里打码。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class FvConsoleGuard {

    private FvConsoleGuard() {
    }

    /** 单条命令最大长度 */
    public static final int MAX_COMMAND_LENGTH = 1024;

    /** 命令名白名单：只允许字母数字下划线连字符（FXServer 命令不含其它字符） */
    private static final Pattern COMMAND_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_\\-]*");

    /** 含控制字符（含换行、制表、退格等）即拒绝 */
    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\x00-\\x1F\\x7F]");

    /** 首词即敏感写操作的命令：restart/start 之外的 rcon_password 之类走 set 前缀，由参数级脱敏处理 */
    private static final Set<String> DANGEROUS_COMMANDS = Set.of(
            "quit",          // 关服
            "rcon_password", // 直写 RCON 口令
            "add_principal"  // 留永久后门（add_principal identifier.license:xxx group.admin）
    );

    /** 需要在历史/日志中打码的参数变量名 */
    private static final Set<String> SENSITIVE_ARG_NAMES = Set.of(
            "sv_licensekey", "rcon_password", "sv_tebexsecret",
            "txadmin-luacomtoken", "steam_webapikey", "sv_steamapikey", "gpm_bridge_token"
    );

    /**
     * 校验命令是否可安全下发到控制台。
     *
     * @param command 原始命令
     * @return 校验通过的规范化命令（已 trim，保留内部单行）
     * @throws IllegalArgumentException 空命令、超长、含控制字符、命令名非法
     */
    public static String validate(String command) {
        if (command == null || command.isBlank()) {
            throw new IllegalArgumentException("命令不能为空");
        }
        if (command.length() > MAX_COMMAND_LENGTH) {
            throw new IllegalArgumentException("命令过长（上限 " + MAX_COMMAND_LENGTH + " 字符）");
        }
        if (CONTROL_CHARS.matcher(command).find()) {
            // 换行可一次下发多条命令，直接等同提权
            throw new IllegalArgumentException("命令不能包含换行或控制字符");
        }
        String normalized = command.trim();
        String name = commandName(normalized);
        if (name == null || !COMMAND_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("命令格式非法，应以字母开头的命令名开始: " + abbreviate(normalized));
        }
        return normalized;
    }

    /** 取命令首词（小写） */
    public static String commandName(String command) {
        if (command == null) {
            return null;
        }
        String trimmed = command.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        int space = indexOfWhitespace(trimmed, 0);
        String head = space < 0 ? trimmed : trimmed.substring(0, space);
        return head.toLowerCase(Locale.ROOT);
    }

    /** 是否需要二次确认的高危命令（关服、改 RCON 口令、授权） */
    public static boolean isDangerous(String command) {
        String name = commandName(command);
        return name != null && DANGEROUS_COMMANDS.contains(name);
    }

    /**
     * 对命令做审计脱敏：{@code set sv_licenseKey "cfxk_..."} → {@code set sv_licenseKey "cfxk_a*****"}
     * 其余命令原样返回，保证控制台历史与操作日志里不出现凭据明文。
     *
     * @param command 已校验的命令
     * @return 可安全落日志的命令
     */
    public static String maskForAudit(String command) {
        if (command == null || command.isBlank()) {
            return "";
        }
        String normalized = command.trim();
        String[] parts = normalized.split("\\s+", 3);
        if (parts.length < 2) {
            return normalized;
        }
        // set / setr / sets NAME VALUE
        if (isSetPrefix(parts[0]) && SENSITIVE_ARG_NAMES.contains(parts[1].toLowerCase(Locale.ROOT))) {
            String value = parts.length == 3 ? FvServerCfg.unquote(parts[2]) : "";
            String masked = "\"" + FvServerCfg.mask(value) + "\"";
            return parts[0] + " " + parts[1] + " " + masked;
        }
        // rcon_password VALUE
        if (SENSITIVE_ARG_NAMES.contains(parts[0].toLowerCase(Locale.ROOT))) {
            String value = parts.length >= 2 ? FvServerCfg.unquote(parts[1]) : "";
            return parts[0] + " " + FvServerCfg.mask(value);
        }
        return normalized;
    }

    /**
     * 从控制台输出中剔除敏感变量的真实值（兜底：某些命令会把 convar 值回显出来）。
     *
     * @param output  原始输出
     * @param secrets 已知敏感值（可为空）
     * @return 打码后的输出
     */
    public static String scrubSecrets(String output, Map<String, String> secrets) {
        if (output == null || output.isEmpty()) {
            return "";
        }
        String result = output;
        if (secrets != null) {
            for (Map.Entry<String, String> entry : secrets.entrySet()) {
                String secret = entry.getValue();
                if (secret == null || secret.length() < 6) {
                    continue;
                }
                result = result.replace(secret, FvServerCfg.mask(secret));
            }
        }
        return result;
    }

    /** 输出清洗：去 CR、去 ANSI 颜色序列（容器 TTY 下 FXServer 会带颜色码） */
    public static String cleanOutput(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String noAnsi = raw.replaceAll("\\u001B\\[[;\\d?]*[ -/]*[@-~]", "");
        noAnsi = noAnsi.replaceAll("\\u001B\\][^\\u0007]*\\u0007", "");
        return noAnsi.replace("\r\n", "\n").replace("\r", "\n");
    }

    /** 拆分输出为行（去掉尾部空行） */
    public static List<String> toLines(String output) {
        List<String> lines = new ArrayList<>();
        if (output == null || output.isEmpty()) {
            return lines;
        }
        for (String line : cleanOutput(output).split("\n", -1)) {
            lines.add(line);
        }
        while (!lines.isEmpty() && lines.get(lines.size() - 1).isBlank()) {
            lines.remove(lines.size() - 1);
        }
        return lines;
    }

    private static boolean isSetPrefix(String token) {
        return FvServerCfg.isSetPrefix(token);
    }

    private static int indexOfWhitespace(String text, int from) {
        for (int i = from; i < text.length(); i++) {
            if (Character.isWhitespace(text.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    private static String abbreviate(String text) {
        return text.length() <= 40 ? text : text.substring(0, 40) + "...";
    }
}
