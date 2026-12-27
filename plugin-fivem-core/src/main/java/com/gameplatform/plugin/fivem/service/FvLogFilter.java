package com.gameplatform.plugin.fivem.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 日志行过滤：关键词过滤 + 敏感值打码（纯函数，无 Spring 依赖）。
 * <p>
 * FiveM 的 server.cfg 明文存放 {@code sv_licenseKey} / {@code rcon_password}，
 * 控制台启动输出常把它们回显出来；日志页对外展示前必须过一遍脱敏。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class FvLogFilter {

    private FvLogFilter() {
    }

    /**
     * 过滤并脱敏日志行。
     *
     * @param lines   原始行
     * @param keyword 关键词（空则不筛）
     * @param secrets 已知敏感值（变量名 → 明文），用于整行替换
     * @return 处理后的行（保持原顺序）
     */
    public static List<String> filter(List<String> lines, String keyword, List<String> secrets) {
        List<String> result = new ArrayList<>();
        if (lines == null) {
            return result;
        }
        String needle = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        for (String line : lines) {
            if (line == null) {
                continue;
            }
            String masked = maskSecrets(line, secrets);
            if (needle.isEmpty() || masked.toLowerCase(Locale.ROOT).contains(needle)) {
                result.add(masked);
            }
        }
        return result;
    }

    /**
     * 把行内出现的所有敏感明文替换为掩码。
     *
     * @param line    原始行
     * @param secrets 敏感明文列表（短于 6 字符的忽略，避免误伤普通文本）
     * @return 脱敏后的行
     */
    public static String maskSecrets(String line, List<String> secrets) {
        if (line == null || line.isEmpty() || secrets == null || secrets.isEmpty()) {
            return line == null ? "" : line;
        }
        String result = line;
        for (String secret : secrets) {
            if (secret == null || secret.length() < 6) {
                continue;
            }
            if (result.contains(secret)) {
                result = result.replace(secret, FvServerCfg.mask(secret));
            }
        }
        return result;
    }

    /**
     * 仅保留末尾 N 行（实例日志接口按 tail 语义返回）。
     *
     * @param lines 全量行
     * @param tail  末尾行数
     * @return 末尾 N 行
     */
    public static List<String> tail(List<String> lines, int tail) {
        if (lines == null) {
            return List.of();
        }
        if (tail <= 0 || lines.size() <= tail) {
            return new ArrayList<>(lines);
        }
        return new ArrayList<>(lines.subList(lines.size() - tail, lines.size()));
    }
}
