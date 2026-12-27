package com.gameplatform.plugin.fivem.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * FXServer 公开 HTTP 端点响应解析（纯函数，无 Spring 依赖，便于 UT）。
 * <p>
 * 事实依据（调研 01-fivem §2.2，来源 {@code InfoHttpHandler.cpp}）：
 * <ul>
 *   <li>{@code /dynamic.json} → {@code {hostname, gametype, mapname, clients, iv, sv_maxclients}}，
 *       无需鉴权，<b>源码未加限流</b>；{@code clients} 即在线人数</li>
 *   <li>{@code /info.json} → {@code {server, enhancedHostSupport, resources:[已启动资源名], vars:{...},
 *       version}}，<b>有速率限制</b> RateLimiterDefaults{4.0, 10.0}</li>
 *   <li>两者都受 {@code sv_requestParanoia ≥ 2} 影响：会阻止带 {@code Upgrade-Insecure-Requests}
 *       头的浏览器类请求（返回 {@code "Nope."}）——因此必须由后端发请求，绝不能让浏览器直连</li>
 * </ul>
 * 设计原则：<b>字段缺失或类型漂移时尽力取值，绝不抛异常</b>（Enhanced 版与 Legacy 版字段存在差异）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class FvInfoParser {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private FvInfoParser() {
    }

    /**
     * /dynamic.json 的解析结果。
     *
     * @param hostname      服务器名
     * @param gametype      游戏模式（通常为 "FXServer"）
     * @param mapname       地图名
     * @param clients       在线人数（不可知为 null）
     * @param maxClients    人数上限（不可知为 null）
     * @param iv            FXServer 内部标识
     */
    public record DynamicInfo(String hostname, String gametype, String mapname,
                              Integer clients, Integer maxClients, String iv) {
    }

    /**
     * /info.json 的解析结果。
     *
     * @param server             服务端标识（如 "FXServer/1234"）
     * @param version            FXServer 版本
     * @param enhancedHostSupport 是否 Enhanced 端（可能缺失：老版本无此字段）
     * @param resources          已启动资源名列表（<b>只含已启动</b>，未启动的需 refresh 后才会出现）
     * @param vars               ConVar_ServerInfo 标记的变量（可能含 sv_maxclients、sv_licenseKey 等敏感项）
     */
    public record InfoJson(String server, String version, Boolean enhancedHostSupport,
                           List<String> resources, Map<String, String> vars) {
    }

    /**
     * 解析 /dynamic.json。
     *
     * @param body 响应文本
     * @return 解析结果；body 为空或不是 JSON 对象时返回 null
     */
    public static DynamicInfo parseDynamic(String body) {
        JsonNode root = readObject(body);
        if (root == null) {
            return null;
        }
        return new DynamicInfo(
                text(root, "hostname"),
                text(root, "gametype"),
                text(root, "mapname"),
                integer(root, "clients"),
                integer(root, "sv_maxclients"),
                text(root, "iv"));
    }

    /**
     * 解析 /info.json。
     *
     * @param body 响应文本
     * @return 解析结果；body 为空或不是 JSON 对象时返回 null
     */
    public static InfoJson parseInfo(String body) {
        JsonNode root = readObject(body);
        if (root == null) {
            return null;
        }
        List<String> resources = new ArrayList<>();
        JsonNode resNode = root.get("resources");
        if (resNode != null && resNode.isArray()) {
            for (JsonNode item : resNode) {
                if (item != null && !item.isNull()) {
                    String name = item.asText("");
                    if (!name.isBlank()) {
                        resources.add(name);
                    }
                }
            }
        }
        Map<String, String> vars = new LinkedHashMap<>();
        JsonNode varsNode = root.get("vars");
        if (varsNode != null && varsNode.isObject()) {
            varsNode.fields().forEachRemaining(e -> {
                JsonNode v = e.getValue();
                vars.put(e.getKey(), v == null || v.isNull() ? "" : v.asText());
            });
        }
        Boolean enhanced = root.hasNonNull("enhancedHostSupport")
                ? root.get("enhancedHostSupport").asBoolean() : null;
        return new InfoJson(text(root, "server"), text(root, "version"), enhanced, resources, vars);
    }

    /**
     * 响应体是否像合法的 JSON 对象。
     * 用于识别 {@code sv_requestParanoia} 拦截返回的 {@code "Nope."}（不是 JSON 对象）。
     */
    public static boolean looksLikeJsonObject(String body) {
        return readObject(body) != null;
    }

    private static JsonNode readObject(String body) {
        if (body == null) {
            return null;
        }
        String trimmed = body.trim();
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) {
            return null;
        }
        try {
            JsonNode node = MAPPER.readTree(trimmed);
            return node != null && node.isObject() ? node : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static String text(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        String value = node.isValueNode() ? node.asText() : node.toString();
        return value;
    }

    private static Integer integer(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isNumber()) {
            return node.asInt();
        }
        if (node.isTextual()) {
            try {
                return Integer.parseInt(node.asText().trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
