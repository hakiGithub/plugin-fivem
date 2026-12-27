package com.gameplatform.plugin.fivem.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * FvInfoParser 单元测试：FXServer /dynamic.json 与 /info.json 解析。
 * <p>
 * 契约要求（票 FV-1 UT 清单）：dynamic.json / info.json 解析。
 * 核心不变量：<b>字段缺失或类型漂移时尽力取值，绝不抛异常</b>
 * （五端 Enhanced 与 Legacy 版字段有差异，接口不能因为对方少一个字段就 500）。
 *
 * @author GamePlatform
 */
@DisplayName("FXServer HTTP 端点解析")
class FvInfoParserTest {

    @Nested
    @DisplayName("/dynamic.json")
    class ParseDynamic {

        @Test
        @DisplayName("解析真实响应：clients 即在线人数，sv_maxclients 即上限")
        void parsesRealResponse() {
            // 取自调研 01-fivem §2.2：{hostname, gametype, mapname, clients, iv, sv_maxclients}
            String body = """
                    {"hostname":"gpm test server","gametype":"FXServer","mapname":"popmap15b",
                     "clients":7,"iv":"1234567","sv_maxclients":32}
                    """;

            FvInfoParser.DynamicInfo info = FvInfoParser.parseDynamic(body);

            assertThat(info).isNotNull();
            assertThat(info.hostname()).isEqualTo("gpm test server");
            assertThat(info.gametype()).isEqualTo("FXServer");
            assertThat(info.mapname()).isEqualTo("popmap15b");
            assertThat(info.clients()).isEqualTo(7);
            assertThat(info.maxClients()).isEqualTo(32);
            assertThat(info.iv()).isEqualTo("1234567");
        }

        @Test
        @DisplayName("空服务器：clients 为 0 是合法值，不能被当成不可知")
        void parsesZeroClients() {
            FvInfoParser.DynamicInfo info =
                    FvInfoParser.parseDynamic("{\"hostname\":\"idle\",\"clients\":0,\"sv_maxclients\":64}");

            assertThat(info).isNotNull();
            assertThat(info.clients()).isZero();
            assertThat(info.maxClients()).isEqualTo(64);
        }

        @Test
        @DisplayName("字段缺失时其余字段照常解析，缺失项为 null")
        void toleratesMissingFields() {
            FvInfoParser.DynamicInfo info = FvInfoParser.parseDynamic("{\"clients\":3}");

            assertThat(info).isNotNull();
            assertThat(info.clients()).isEqualTo(3);
            assertThat(info.hostname()).isNull();
            assertThat(info.maxClients()).isNull();
            assertThat(info.iv()).isNull();
        }

        @Test
        @DisplayName("clients 以字符串给出时仍能取到数字（类型漂移容错）")
        void toleratesStringNumber() {
            FvInfoParser.DynamicInfo info = FvInfoParser.parseDynamic("{\"clients\":\"12\"}");

            assertThat(info).isNotNull();
            assertThat(info.clients()).isEqualTo(12);
        }

        @Test
        @DisplayName("clients 无法解析为数字时返回 null 而不是抛异常")
        void toleratesGarbageNumber() {
            FvInfoParser.DynamicInfo info = FvInfoParser.parseDynamic("{\"clients\":\"n/a\",\"hostname\":\"x\"}");

            assertThat(info).isNotNull();
            assertThat(info.clients()).isNull();
            assertThat(info.hostname()).isEqualTo("x");
        }

        @Test
        @DisplayName("sv_requestParanoia 拦截返回的 \"Nope.\" 不是 JSON 对象 → 返回 null 触发降级")
        void returnsNullForNopeBody() {
            assertThat(FvInfoParser.parseDynamic("\"Nope.\"")).isNull();
            assertThat(FvInfoParser.looksLikeJsonObject("\"Nope.\"")).isFalse();
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   ", "not json", "[1,2,3]", "<html>502</html>"})
        @DisplayName("空/非对象响应返回 null，绝不抛异常")
        void returnsNullForNonObject(String body) {
            assertThat(FvInfoParser.parseDynamic(body)).isNull();
        }
    }

    @Nested
    @DisplayName("/info.json")
    class ParseInfo {

        @Test
        @DisplayName("解析真实响应：resources 为已启动资源名数组，vars 为 ConVar 变量")
        void parsesRealResponse() {
            // 取自调研 01-fivem §2.2：{server, enhancedHostSupport, resources, vars, enforceSteamAuth, version}
            String body = """
                    {"server":"FXServer/2345","enhancedHostSupport":false,
                     "resources":["hardcap","mapmanager","chat","spawnmanager","sessionmanager","gpm_bridge"],
                     "vars":{"sv_maxClients":"32","sv_projectName":"GPM","sv_licenseKey":"cfxk_abc"},
                     "enforceSteamAuth":false,"version":16802}
                    """;

            FvInfoParser.InfoJson info = FvInfoParser.parseInfo(body);

            assertThat(info).isNotNull();
            assertThat(info.server()).isEqualTo("FXServer/2345");
            assertThat(info.version()).isEqualTo("16802");
            assertThat(info.enhancedHostSupport()).isFalse();
            assertThat(info.resources())
                    .containsExactly("hardcap", "mapmanager", "chat", "spawnmanager", "sessionmanager", "gpm_bridge");
            assertThat(info.vars()).containsEntry("sv_maxClients", "32")
                    .containsEntry("sv_projectName", "GPM");
        }

        @Test
        @DisplayName("resources 缺失时返回空列表而不是 null（调用方无需判空）")
        void returnsEmptyListWhenResourcesMissing() {
            FvInfoParser.InfoJson info = FvInfoParser.parseInfo("{\"server\":\"FXServer/1\"}");

            assertThat(info).isNotNull();
            assertThat(info.resources()).isEmpty();
            assertThat(info.vars()).isEmpty();
            assertThat(info.enhancedHostSupport()).isNull();
        }

        @Test
        @DisplayName("resources 里混入 null 与空串时被跳过")
        void skipsBlankResources() {
            FvInfoParser.InfoJson info = FvInfoParser.parseInfo(
                    "{\"resources\":[\"chat\",null,\"\",\"  \",\"ox_lib\"]}");

            assertThat(info).isNotNull();
            assertThat(info.resources()).containsExactly("chat", "ox_lib");
        }

        @Test
        @DisplayName("resources 不是数组时降级为空列表（版本漂移容错）")
        void toleratesNonArrayResources() {
            FvInfoParser.InfoJson info = FvInfoParser.parseInfo("{\"resources\":\"chat\"}");

            assertThat(info).isNotNull();
            assertThat(info.resources()).isEmpty();
        }

        @Test
        @DisplayName("version 为数字时转成字符串，避免前端类型抖动")
        void normalizesNumericVersion() {
            FvInfoParser.InfoJson info = FvInfoParser.parseInfo("{\"version\":16802}");

            assertThat(info).isNotNull();
            assertThat(info.version()).isEqualTo("16802");
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"\"Nope.\"", "{\"broken\":"})
        @DisplayName("非法响应返回 null，绝不抛异常")
        void returnsNullForInvalidBody(String body) {
            assertThat(FvInfoParser.parseInfo(body)).isNull();
        }
    }
}
