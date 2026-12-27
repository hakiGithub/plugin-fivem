package com.gameplatform.plugin.fivem.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * server.cfg 解析与敏感项脱敏测试。
 * <p>
 * 契约要求（票 FV-1 UT 清单）：server.cfg 敏感项脱敏 —— 只显示前后各 6 字符。
 * 这三项是 FiveM 服务器上最容易泄露的凭据（调研 01-fivem §4.4）：
 * {@code sv_licenseKey}、{@code rcon_password}、{@code sv_tebexSecret}。
 *
 * @author GamePlatform
 */
@DisplayName("server.cfg 解析与敏感项脱敏")
class FvServerCfgTest {

    /** 典型 server.cfg 片段（含三种前缀、重复项、注释与指令行） */
    private static final String SAMPLE_CFG = String.join("\n",
            "# FiveM server.cfg",
            "endpoint_add_tcp \"0.0.0.0:30120\"",
            "endpoint_add_udp \"0.0.0.0:30120\"",
            "",
            "sv_maxclients 32",
            "set sv_hostname \"GPM 测试服\"",
            "set sv_licenseKey \"cfxk_AbCdEfGhIjKlMnOpQrStUvWxYz_123456\"",
            "set rcon_password \"SuperSecretRcon!\"",
            "setr sv_tebexSecret \"tebex_secret_value_2026\"",
            "sets my_script_var 42",
            "ensure chat",
            "ensure gpm_bridge",
            // 重复赋值：后写覆盖前写
            "set sv_hostname \"覆盖后的名字\"",
            "");

    @Nested
    @DisplayName("行分类")
    class LineKinds {

        @Test
        @DisplayName("三种前缀 set / setr / sets 都能被识别")
        void recognizesAllSetPrefixes() {
            assertThat(FvServerCfg.parseLine("set a 1").prefix()).isEqualTo("set");
            assertThat(FvServerCfg.parseLine("setr b 2").prefix()).isEqualTo("setr");
            assertThat(FvServerCfg.parseLine("sets c 3").prefix()).isEqualTo("sets");
            assertThat(FvServerCfg.parseLine("SET D 4").prefix()).isEqualTo("set");
        }

        @Test
        @DisplayName("赋值行的 name/value 被正确拆出，引号被去掉")
        void parsesAssign() {
            FvServerCfg.Line line = FvServerCfg.parseLine("set sv_hostname \"My Server\"");

            assertThat(line.kind()).isEqualTo(FvServerCfg.LineKind.ASSIGN);
            assertThat(line.name()).isEqualTo("sv_hostname");
            assertThat(line.value()).isEqualTo("My Server");
        }

        @Test
        @DisplayName("单引号与无引号值同样支持")
        void parsesQuotedAndBareValues() {
            assertThat(FvServerCfg.parseLine("set a 'x y'").value()).isEqualTo("x y");
            assertThat(FvServerCfg.parseLine("set a xyz").value()).isEqualTo("xyz");
        }

        @Test
        @DisplayName("注释行/空行归为 BLANK，指令行归为 COMMAND 且不误判为赋值")
        void classifiesBlankAndCommand() {
            assertThat(FvServerCfg.parseLine("# 注释").kind()).isEqualTo(FvServerCfg.LineKind.BLANK);
            assertThat(FvServerCfg.parseLine("   ").kind()).isEqualTo(FvServerCfg.LineKind.BLANK);
            assertThat(FvServerCfg.parseLine("// 注释").kind()).isEqualTo(FvServerCfg.LineKind.BLANK);

            FvServerCfg.Line ensure = FvServerCfg.parseLine("ensure chat");
            assertThat(ensure.kind()).isEqualTo(FvServerCfg.LineKind.COMMAND);
            assertThat(ensure.name()).isNull();
        }

        @Test
        @DisplayName("完整文件解析保留行数（行序与注释不丢）")
        void parsesWholeFile() {
            List<FvServerCfg.Line> lines = FvServerCfg.parseLines(SAMPLE_CFG);

            assertThat(lines).hasSize(14);
            assertThat(lines.get(0).kind()).isEqualTo(FvServerCfg.LineKind.BLANK);
            assertThat(lines.get(1).kind()).isEqualTo(FvServerCfg.LineKind.COMMAND);
        }
    }

    @Nested
    @DisplayName("敏感项识别")
    class Sensitivity {

        @ParameterizedTest
        @ValueSource(strings = {"sv_licenseKey", "SV_LICENSEKEY", "rcon_password", "sv_tebexSecret",
                "txAdmin-luaComToken", "gpm_bridge_token"})
        @DisplayName("契约点名的敏感项全部识别（大小写不敏感）")
        void recognizesSensitiveNames(String name) {
            assertThat(FvServerCfg.isSensitiveName(name)).isTrue();
        }

        @ParameterizedTest
        @ValueSource(strings = {"sv_hostname", "sv_maxclients", "onesync", "gameserver_name"})
        @DisplayName("普通 convar 不算敏感")
        void ignoresPlainNames(String name) {
            assertThat(FvServerCfg.isSensitiveName(name)).isFalse();
        }

        @Test
        @DisplayName("误用 setr 的敏感项被标记为「会泄露到客户端」")
        void flagsSetrLeak() {
            List<FvServerCfg.Line> lines = FvServerCfg.parseLines(SAMPLE_CFG);

            FvServerCfg.Line tebex = lines.stream()
                    .filter(l -> "sv_tebexSecret".equals(l.name()))
                    .findFirst().orElseThrow();
            assertThat(tebex.isSensitive()).isTrue();
            assertThat(tebex.leaksToClient()).isTrue();

            FvServerCfg.Line license = lines.stream()
                    .filter(l -> "sv_licenseKey".equals(l.name()))
                    .findFirst().orElseThrow();
            assertThat(license.leaksToClient()).isFalse();
        }
    }

    @Nested
    @DisplayName("脱敏（前后各 6 字符）")
    class Masking {

        @Test
        @DisplayName("长值只保留前后各 6 字符，中间打码")
        void masksLongValue() {
            String masked = FvServerCfg.mask("cfxk_AbCdEfGhIjKlMnOpQrStUvWxYz_123456");

            assertThat(masked).startsWith("cfxk_A");
            assertThat(masked).endsWith("123456");
            assertThat(masked).contains("*");
            // 中间的中段绝不能出现在结果里
            assertThat(masked).doesNotContain("GhIjKlMn");
            assertThat(masked.substring(0, 6)).isEqualTo("cfxk_A");
            assertThat(masked.substring(masked.length() - 6)).isEqualTo("123456");
        }

        @Test
        @DisplayName("短值（≤12 字符）整体打码，避免前后缀拼出完整原值")
        void masksShortValueEntirely() {
            assertThat(FvServerCfg.mask("abcdefghijkl")).isEqualTo("************");
            assertThat(FvServerCfg.mask("abc")).isEqualTo("***");
            assertThat(FvServerCfg.mask("")).isEmpty();
            assertThat(FvServerCfg.mask(null)).isEmpty();
        }

        @Test
        @DisplayName("13 字符刚好越过阈值，保留前后 6 字符")
        void masksJustAboveThreshold() {
            String masked = FvServerCfg.mask("abcdefghijklm");

            assertThat(masked).startsWith("abcdef");
            assertThat(masked).endsWith("hijklm");
            assertThat(masked).contains("*");
        }

        @Test
        @DisplayName("maskIfSensitive 只对敏感名生效")
        void masksOnlySensitiveNames() {
            // SuperSecretRcon! 共 16 字符 → 前 6 = "SuperS"，后 6 = "tRcon!"，中间打码
            assertThat(FvServerCfg.maskIfSensitive("rcon_password", "SuperSecretRcon!"))
                    .isEqualTo("SuperS****tRcon!");
            assertThat(FvServerCfg.maskIfSensitive("sv_hostname", "My Server"))
                    .isEqualTo("My Server");
        }
    }
}
