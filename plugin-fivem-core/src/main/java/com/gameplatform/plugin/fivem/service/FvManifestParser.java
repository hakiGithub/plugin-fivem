package com.gameplatform.plugin.fivem.service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * fxmanifest.lua 的最小解析器（纯函数，无 Spring 依赖）。
 * <p>
 * 只取 {@code description} 与 {@code author} 两个字段用于资源列表展示；
 * 其余字段（dependencies、provide、client_script 等）本期不解析 —— 依赖关系由 FXServer 自己在启动时校验。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class FvManifestParser {

    /** description '文本' / description "文本" / description [[文本]] */
    private static final Pattern DESCRIPTION = Pattern.compile(
            "description\\s*\"([^\"\\n]*)\"|description\\s*'([^'\\n]*)'|description\\s*\\[\\[([^\\]]*)\\]]",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern AUTHOR = Pattern.compile(
            "author\\s*\"([^\"\\n]*)\"|author\\s*'([^'\\n]*)'",
            Pattern.CASE_INSENSITIVE);

    /** fxmanifest 里可能出现的 description 最大展示长度 */
    private static final int MAX_LENGTH = 120;

    private FvManifestParser() {
    }

    /**
     * 提取 description。
     *
     * @param manifestLua fxmanifest.lua 全文（可为 null）
     * @return 描述文本；解析不到返回 null
     */
    public static String description(String manifestLua) {
        return firstGroup(DESCRIPTION, manifestLua);
    }

    /**
     * 提取 author。
     *
     * @param manifestLua fxmanifest.lua 全文（可为 null）
     * @return 作者文本；解析不到返回 null
     */
    public static String author(String manifestLua) {
        return firstGroup(AUTHOR, manifestLua);
    }

    private static String firstGroup(Pattern pattern, String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Matcher m = pattern.matcher(text);
        if (!m.find()) {
            return null;
        }
        for (int i = 1; i <= m.groupCount(); i++) {
            String value = m.group(i);
            if (value != null && !value.isBlank()) {
                String trimmed = value.trim();
                return trimmed.length() <= MAX_LENGTH ? trimmed : trimmed.substring(0, MAX_LENGTH) + "...";
            }
        }
        return null;
    }
}
